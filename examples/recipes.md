# Ten practical uses

Run these against a disposable database (`SELECT 15`) using the CLI. Values are examples; there is no external Redis dependency.

| Use case | Commands | Application responsibility |
|---|---|---|
| Response caching | `SET cache:products '{"items":[1,2]}' EX 60`, `GET cache:products` | Cache misses fetch the source and fill the key |
| Session management | `SET session:random-id user:42 EX 1800` | Use cryptographically random IDs |
| Login sessions | `GET session:random-id`, `DEL session:random-id` | Password verification and cookies belong to the application |
| Rate limiting | `MULTI`, `INCR rate:42:minute`, `EXPIRE rate:42:minute 60`, `EXEC` | This is a sliding inactivity window; fixed windows use a time-bucketed key |
| Shopping cart | `HSET cart:42 sku:keyboard 1 sku:book 2` | Validate inventory and checkout in the source database |
| Notifications | `SUBSCRIBE notifications`, another connection: `PUBLISH notifications hello` | At most once delivery; no replay |
| Leaderboard | `ZADD leaderboard 2500 Aditya 1800 Alex`, `ZRANGE leaderboard 0 -1 WITHSCORES` | Ranges are ascending; display reversed in application |
| Temporary OTP | `SET otp:42 '<hashed-token>' EX 120` | Rate limit attempts; compare and delete using WATCH/MULTI |
| Visitor count | `INCR visits:2026-12-10` | Use per-day keys and TTLs for retention |
| Cache aside | GET; on miss query source; SET EX; DEL on source writes | Prevent stampedes with a process-level future per key and add TTL jitter |

For safe compare-and-delete: WATCH the key, GET the value, MULTI, DEL, EXEC; retry only when EXEC returns a null array. Commands with unknown network execution status must not be blindly retried.
