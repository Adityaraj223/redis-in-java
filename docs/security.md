# Security and operations

TCP defaults to `127.0.0.1:6380`. The dashboard binds exclusively to `127.0.0.1`, default port 8080, and validates Host and Origin to limit DNS rebinding and cross-origin command submission. No permissive CORS headers are emitted. API commands require an octet-stream RESP body and have the same request limit as TCP. CSP disallows external scripts and framing. The dashboard keeps its password only in tab memory.

Authentication is optional for local development. Configure `JREDIS_PASSWORD_SHA256` to require a high-entropy password. The server stores only the SHA-256 digest, compares it in constant time and never logs AUTH arguments. SHA-256 is not a password-stretching KDF: use a randomly generated secret, not a human dictionary password. Plain TCP and local HTTP do not encrypt traffic. TLS must be supplied by a trusted proxy or private network before remote use.

`AUTH password` and `AUTH default password` grant database read/write and persistence access. An optional `JREDIS_READER_PASSWORD_SHA256` enables `AUTH reader password`, allowing reads, database selection, WATCH, transactions containing only authorized operations, and subscriptions. Writes, PUBLISH and SAVE are denied. Configure the administrator digest first. This is two-role authorization, not Redis ACL syntax or per-key permissions.

Example PowerShell digest creation without placing a plaintext secret in source files:

```powershell
$secret = Read-Host 'Database secret' -MaskInput
$env:JREDIS_PASSWORD_SHA256 = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($secret))).ToLowerInvariant()
Remove-Variable secret
./scripts/run.ps1 server
```

Connections close after five failed AUTH attempts. Rate limits are per connection (fixed one-second window); neither mechanism prevents distributed guessing or rapid reconnects. Connection limits, idle timeouts, request limits, bounded output and bounded transactions reduce resource exhaustion. There is no public-service-grade abuse protection, encrypted credential transport, configurable ACL DSL, or durable audit trail. Only lifecycle/checkpoint errors are logged, without command payloads or credentials.

Docker publishes the TCP port only on host loopback and runs as a non-root user. The admin listener is disabled in Docker because container loopback is not host loopback. Use the native Java process for the dashboard. Named volumes retain data across container recreation. Do not use `docker compose down -v` unless you intend to delete stored data.

## Recovery and troubleshooting

- Address already in use: stop the existing server or change `JREDIS_PORT` / `JREDIS_ADMIN_PORT`.
- Data directory already in use: another server owns LOCK; choose another directory. Do not remove an active lock file.
- Checksum mismatch: preserve the affected files for investigation; restore a known-good backup into a separate directory. JRedis refuses corrupted complete records.
- OOM error: the payload quota rejected the write atomically. Choose an eviction policy, reduce data, or increase the quota and JVM budget.
- MISCONF: a journal write failed. Reads remain available, writes are blocked. Repair disk/permissions and restart; commands with unknown acknowledgement status must be verified before retrying.
- Slow writes: full-state undo, full-state journaling, and default fsync cost grow with database size. Benchmark with the same durability mode as your intended use.
- Missing expired key after restart is expected: deadlines do not reset.
- Build without network after bootstrap: `./scripts/mvn.ps1 -o verify` uses `.tools/m2`.

Back up a completed snapshot while the service is stopped, or use SAVE and copy the snapshot with application-level coordination. Snapshot and journal have no encryption; protect the data directory with filesystem permissions.
