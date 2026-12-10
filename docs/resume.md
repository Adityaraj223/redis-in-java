# Project overview and demo

**JRedis — Java In-Memory Database Engine**

The implementation covers:

- A Java 21 database with a binary-safe RESP2 TCP server, five data types, atomic transactions, WATCH-based concurrency checks, Pub/Sub and logical database isolation.
- Active/lazy TTL expiration, configurable eviction and payload quotas, checksummed persistence with snapshot compaction and recovery, and a Java SDK with pipelines and bounded connection pooling.
- A live administration dashboard, automated protocol/storage/network/recovery tests, reproducible JMH and TCP benchmarks, Docker packaging and Windows/Linux CI configuration.

The measured local durable workload reached **~1.8k ops/s over 5,000 requests with four clients and per-commit fsync**. See [benchmark results](benchmarks.md) for the workload and hardware context. Distributed replication, NIO transport and million-key workloads are outside the current implementation; Docker and Redis-reference checks have not been verified locally.

## Five-minute demo

1. Build with `./scripts/mvn.ps1 verify`; show the passing tests.
2. Start `./scripts/run.ps1 server` and open `http://127.0.0.1:8080`.
3. Load the demo dataset. Inspect the profile hash, shopping cart list, skills set and ordered leaderboard.
4. Edit `demo:session:aditya`, set a TTL, and retrieve it through the terminal. Explain that the UI uses the same core engine as TCP.
5. In two CLIs, demonstrate WATCH → concurrent write → MULTI/EXEC returning a null transaction.
6. Use `redis-cli -p 6380 SUBSCRIBE events` and another client to PUBLISH events hello. Explain at-most-once delivery.
7. Save a key, stop the process, restart and GET it. Show the journal checksum/corruption tests.
8. Review `docs/architecture.md`: writes currently serialize full-state undo and journal images. A deterministic delta log and ordered indexes are potential optimizations.

## Code walkthrough

The main execution path runs through Key, Resp.Reader, Engine.execute/run, Engine.executeTransaction, StateCodec, Journal.recover/checkpoint, TcpServer.serve and JRedisClient.pipeline. Corresponding tests cover storage invariants, failure handling and protocol behavior.
