# Résumé and interview demonstration

Suggested project title: **JRedis — Java In-Memory Database Engine**.

Use claims you can explain from the code:

- Built a Java 21 Redis-inspired database with a binary-safe RESP2 TCP server, five data types, atomic transactions, WATCH-based concurrency checks, Pub/Sub and logical database isolation.
- Implemented active/lazy TTL expiration, configurable eviction and payload quotas, checksummed persistence with snapshot compaction and recovery, and a Java SDK with pipelines and bounded connection pooling.
- Added a live administration dashboard, automated protocol/storage/network/recovery tests, reproducible JMH and TCP benchmarks, Docker packaging and Windows/Linux CI configuration.

You may cite the measured local durable workload as **~1.8k ops/s over 5,000 requests / four clients with per-commit fsync**, with the exact workload linked. Do not claim Redis-level speed, production readiness, distributed replication, NIO transport, a million-key benchmark, or Docker/reference checks that have not run locally.

## Five-minute demo

1. Build with `./scripts/mvn.ps1 verify`; show the passing tests.
2. Start `./scripts/run.ps1 server` and open `http://127.0.0.1:8080`.
3. Load the demo dataset. Inspect the profile hash, shopping cart list, skills set and ordered leaderboard.
4. Edit `demo:session:aditya`, set a TTL, and retrieve it through the terminal. Explain that the UI uses the same core engine as TCP.
5. In two CLIs, demonstrate WATCH → concurrent write → MULTI/EXEC returning a null transaction.
6. Use `redis-cli -p 6380 SUBSCRIBE events` and another client to PUBLISH events hello. Explain at-most-once delivery.
7. Save a key, stop the process, restart and GET it. Show the journal checksum/corruption tests.
8. Show `docs/architecture.md` and discuss the honest bottleneck: full-state undo and journaling. Propose a deterministic delta log and ordered indexes as the next optimization.

## Files worth explaining

Start with Key, Resp.Reader, Engine.execute/run, Engine.executeTransaction, StateCodec, Journal.recover/checkpoint, TcpServer.serve and JRedisClient.pipeline. For each, identify the invariant, the failure path and the test proving the behavior. Understanding these matters more than a long feature list.
