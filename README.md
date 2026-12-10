# redis-in-java — JRedis

**A Redis-inspired database engine built from scratch in Java 21.** Binary-safe RESP2 over TCP, five data types, transactions, Pub/Sub, expiration, six eviction policies, durable recovery, a Java SDK, and a live administration dashboard.

JRedis runs its own storage engine. There is no Redis server underneath it. This is a résumé-ready **single-node engineering prototype**, with tested behavior and documented trade-offs, rather than a claim of production Redis performance or full compatibility.

## Run locally on Windows

Portable JDK 21 and Maven are already downloaded into this workspace’s ignored `.tools` directory. No system PATH changes are needed.

```powershell
./scripts/mvn.ps1 clean verify
./scripts/run.ps1 server
```

Open **http://127.0.0.1:8080** for Database Studio. TCP listens at **127.0.0.1:6380**. In another terminal:

```powershell
./scripts/run.ps1 cli
```

```text
127.0.0.1:6380> SET name "Aditya Raj"
OK
127.0.0.1:6380> GET name
"Aditya Raj"
127.0.0.1:6380> SET session:42 active EX 60
OK
127.0.0.1:6380> ZADD leaderboard 2500 Aditya 1800 Alex
(integer) 2
127.0.0.1:6380> MULTI
OK
```

Commands entered after MULTI respond `QUEUED`; finish the queue with EXEC. Type EXIT to leave the CLI. One-shot commands also work: `./scripts/run.ps1 cli PING`. For streaming subscriptions, use `redis-cli -p 6380 SUBSCRIBE events`.

On a fresh Windows checkout, first run `./scripts/bootstrap.ps1`; it downloads portable tools from the official Adoptium and Apache sources and verifies their checksums. With a system JDK 21+ and Maven 3.9+ on any supported OS:

```sh
mvn -B clean verify
java -jar jredis-server/target/jredis-server-1.0.0.jar
java -jar jredis-cli/target/jredis-cli-1.0.0.jar PING
redis-cli -h 127.0.0.1 -p 6380
```

Stop with Ctrl+C. Data recovers from `data/` on the next start. Only one server may open a data directory at a time.

## What is implemented

| Area | Working implementation |
|---|---|
| Storage | 16 logical databases; binary-safe keys and values; strings, lists, hashes, sets, sorted sets |
| Protocol | Bounded RESP2 codec; fragmented TCP reads; pipelines; all RESP2 response types |
| Commands | Redis-style command families, arity/type checks, signed 64-bit overflow checks; [compatibility matrix](docs/commands.md) |
| Concurrency | Virtual reader/writer threads; serialized atomic command execution; per-client state |
| Transactions | MULTI/EXEC/DISCARD; WATCH/UNWATCH; dirty-queue aborts; per-command runtime errors |
| Expiration | Lazy + active expiry, injectable clock, priority queue, stale-event protection |
| Eviction | No eviction, exact-scan LRU, LFU, random, expiring-key TTL, FIFO; exact payload quota |
| Persistence | Versioned CRC32C state journal; fsync before acknowledgement; snapshots; compaction; truncated-tail recovery |
| Messaging | Channels and byte-glob patterns; bounded output; connection cleanup |
| Security | Optional hashed secrets; administrator/reader roles; request, connection, rate and queue limits |
| SDK | Synchronous binary commands, convenience methods, async executor support, pipelines, bounded pool, timeouts |
| CLI | Quoted arguments, interactive and one-shot commands, session history, `:complete` command lookup |
| Dashboard | Live engine metrics, throughput chart, logical databases, key search/inspection, string editing, terminal, checkpoints |
| Delivery | Seven Maven modules, executable JARs, JUnit tests, JMH + TCP workloads, Docker, Windows/Linux CI |

The dashboard is a self-contained JDK HTTP service with HTML/CSS/JavaScript, so running it does not require Node, Spring or an external service. Metrics come from the live engine. Click **Load demo dataset** to create real sessions, carts, profiles, sets and leaderboard keys.

## Java SDK

Add `com.jredis:jredis-client:1.0.0` to a Maven project after `mvn install`, or use it within this reactor.

```java
try (JRedisClient client = new JRedisClient("127.0.0.1", 6380)) {
    client.set("name", "Aditya");
    System.out.println(client.get("name"));
    client.expire("name", 60);
    long count = client.increment("visits");
}
```

`command(List<byte[]>)` is binary-safe. `command(String...)` encodes UTF-8. `pipeline(...)` returns every reply, including error objects, to preserve connection alignment. `commandAsync(executor, ...)` lets the caller manage concurrency. Commands are never automatically retried after an uncertain network failure. A client serializes its own request/reply pairs; use `ClientPool` for simultaneous operations across connections. Authentication and SELECT are connection-local; configure borrowed connections deliberately and reset state before returning them to a shared pool.

## Configuration

Set environment variables before starting the server.

| Variable | Default | Purpose |
|---|---|---|
| `JREDIS_BIND` | `127.0.0.1` | TCP bind address |
| `JREDIS_PORT` | `6380` | TCP port |
| `JREDIS_ADMIN_PORT` | `8080` | Loopback dashboard; `-1` disables it |
| `JREDIS_DATA` | `data` | Snapshot, journal and exclusive lock directory |
| `JREDIS_PERSISTENCE` | `true` | Enable recovery, journaling and periodic checkpoints |
| `JREDIS_FSYNC` | `always` | `always` forces each commit; `os` relies on OS flushing |
| `JREDIS_MAX_PAYLOAD_BYTES` | `67108864` | Key + value payload limit; `0` means unlimited |
| `JREDIS_EVICTION` | `NOEVICTION` | `NOEVICTION`, `LRU`, `LFU`, `RANDOM`, `TTL`, `FIFO` |
| `JREDIS_MAX_CLIENTS` | `256` | Concurrent TCP connection cap |
| `JREDIS_MAX_REQUEST_BYTES` | `1048576` | Maximum RESP request size |
| `JREDIS_IDLE_SECONDS` | `300` | Socket read timeout |
| `JREDIS_RATE_LIMIT` | `10000` | Commands per second per connection |
| `JREDIS_PASSWORD_SHA256` | empty | Administrator secret digest; AUTH required when set |
| `JREDIS_READER_PASSWORD_SHA256` | empty | Optional read-only role secret digest |

```powershell
$env:JREDIS_EVICTION = 'LRU'
$env:JREDIS_MAX_PAYLOAD_BYTES = '16777216'
./scripts/run.ps1 server
```

The payload limit is not the JVM heap limit. Undo images, journals, queues, collection objects and buffers need additional memory. Read the [security and operations guide](docs/security.md) before configuring remote TCP access.

## Build, test and benchmark

```powershell
./scripts/mvn.ps1 verify
./scripts/run.ps1 benchmark 6380 5000 4
```

JUnit covers the original starter, every implemented command family, protocol framing and random binary payloads, expiration, all eviction policies, transaction/watch semantics, atomic increments, journal recovery/corruption, authentication/roles, real sockets, SDK pipelines/async, and the admin API. The CI workflow runs Windows/Linux Maven checks and a Docker build/health check.

See [benchmark method and recorded results](docs/benchmarks.md). One local Windows run with persistence and fsync enabled measured **1,832 ops/s**, mean **2.171 ms**, p95 **6.777 ms**, p99 **10.070 ms** across 5,000 operations and four clients. These are short local prototype measurements, not comparisons with Redis or production guarantees.

## Vercel dashboard

For a Vercel-hosted dashboard, see [Vercel deployment](docs/vercel.md). The repository includes `vercel.json`, a static build and authenticated Node.js API gateway. The Java database runs separately on a persistent HTTPS-accessible backend; Vercel does not host the database process. Configure `JREDIS_BACKEND_URL` and `JREDIS_DASHBOARD_PASSWORD_SHA256` before connecting.

## Docker

```sh
docker compose up --build -d --wait
docker compose exec jredis java -jar cli.jar PING
docker compose logs -f jredis
docker compose down
```

The image runs without root, retains data in a named volume, exposes TCP on host loopback, and disables the container-local dashboard. Docker was not available on the development machine; the files are provided and a CI job exercises them. To compare against Redis as a test reference, see [compatibility testing](docs/commands.md#reference-testing).

## Project map

```text
jredis-protocol/      Bounded RESP2 codec and binary framing tests
jredis-core/          Typed engine, handlers, TTL, eviction, transactions, Pub/Sub
jredis-persistence/   Checksummed journal, snapshots and crash-tail recovery
jredis-server/        TCP, auth, limits, admin API and dashboard assets
jredis-client/        Independent Java SDK and connection pool
jredis-cli/           Interactive/one-shot command client
jredis-benchmarks/    TCP workload and JMH collection comparison
scripts/             Portable setup, build/run helpers and compatibility checks
examples/            Ten application recipes
docs/                Architecture, protocol, commands, learning, security, results
```

The completed original HashMap exercise remains in `jredis-core` as `com.jredis.KeyValueStore` and `com.jredis.Main`; its eight tests are included in the reactor. It is independent of the advanced engine.

## Engineering boundaries

Full-state undo and journaling impose O(database size) work on writes. List left operations are O(n); sorted-set rank/range sort on demand; SCAN sorts and uses a mutation-unstable offset; eviction scans candidates. Network transport uses blocking streams on virtual threads, not NIO selectors. This design makes failure handling visible and testable, and leaves concrete optimization work to discuss in interviews.

Distributed replication/sharding/failover, custom collection implementations, Redis RDB/AOF compatibility, TLS, a React/Spring admin deployment and a PostgreSQL demo remain outside this single-node release. There are no fake cluster statistics or empty feature modules. See [architecture and durability details](docs/architecture.md), [learning and interview guide](docs/learning.md), [application recipes](examples/recipes.md), and [résumé/demo guide](docs/resume.md).

MIT licensed. Built with Java 21, Maven, JUnit 5 and JMH.
