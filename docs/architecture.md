# Architecture and correctness

JRedis is a working single-node prototype. The database, protocol codec, client SDK and persistence format are implemented here; the actual Redis server is never used for storage.

```mermaid
flowchart LR
  CLI[jredis-cli / redis-cli] --> TCP[TCP connections\nvirtual reader + writer threads]
  SDK[Java SDK / bounded pool] --> TCP
  TCP --> RESP[Bounded binary RESP2 decoder]
  RESP --> Registry[Command registry\narity + role checks]
  Browser[Local Database Studio] --> HTTP[Loopback HTTP API]
  HTTP --> Registry
  Registry --> Engine[Serialized command execution]
  Engine --> DB[16 logical databases\nimmutable binary keys + typed entries]
  Engine --> TTL[Lazy expiration + priority queue\n25 ms background sweep]
  Engine --> Quota[Payload quota + eviction policy]
  Engine --> Journal[Checksummed full-state journal]
  Journal --> Snapshot[Atomic snapshot + compaction]
  Engine --> PubSub[Channels + patterns\nbounded per-client output]
```

## Request lifecycle

```mermaid
sequenceDiagram
  participant C as Client
  participant R as Reader virtual thread
  participant E as Engine lock
  participant J as Journal
  participant W as Writer virtual thread
  C->>R: fragmented / pipelined RESP bytes
  R->>R: decode, authenticate, rate limit
  R->>E: validate and execute
  E->>E: capture undo image; mutate; enforce payload limit
  E->>J: append state frame; force file by default
  J-->>E: durable commit
  E-->>R: response
  R->>W: enqueue serialized response
  W-->>C: write outside database lock
```

## Modules and interfaces

```mermaid
classDiagram
  class Database {
    <<interface>>
    execute(Session, request) Object
    snapshot() byte[]
    restore(byte[]) void
  }
  class Engine
  class Command {
    name
    minimum
    maximum
    write
    handler
  }
  class Session {
    database
    readOnly
    queued
    watched
    channels
    patterns
  }
  class Journal {
    recover() byte[]
    append(byte[]) void
    checkpoint(byte[]) void
  }
  class TcpServer
  class AdminServer
  Database <|.. Engine
  Engine o-- Command
  Engine --> Session
  TcpServer --> Engine
  TcpServer --> Journal
  AdminServer --> TcpServer
```

`Database` separates transport from execution. `Command.Handler` is a functional interface and commands are registered by family, avoiding one enormous switch. `Engine.Committer` injects durability. `Clock` is injected for deterministic TTL tests. `Key` defensively copies input and output arrays, preserving HashMap equality and hash invariants even when a caller changes its buffers.

## Concurrency and transactions

All engine methods touching shared storage run under the same Java monitor. This favors a clear correctness argument over parallel execution throughput. The monitor also provides Java Memory Model visibility. ConcurrentHashMap alone would not make compound operations, quota enforcement or EXEC atomic.

Socket reads and writes run on separate Java 21 virtual threads, outside the monitor. Output is bounded by 256 frames and 4 MiB per connection. Exceeding either limit closes the connection. Each client has an isolated database index, authentication status, transaction queue and subscriptions. Maximum transaction queue: 1,024 commands and 4 MiB of argument payload. Connection count and request rate are bounded.

MULTI queues commands; EXEC holds the engine monitor for the whole queue, with no client command interleaving. Runtime errors occupy their own response slots and subsequent commands still execute. There is no SQL-style rollback for ordinary command errors. Invalid command names or arities while queuing mark the transaction dirty; EXEC aborts. WATCH tracks versions only for actively watched keys, including expiration and eviction changes. Disconnect and UNWATCH release metadata. One journal frame represents a complete EXEC; persistence failure restores its initial state and blocks future writes until restart.

## Storage and complexity

| Structure / operation | Implementation | Cost before durability/undo overhead |
|---|---|---|
| Keys / strings | HashMap, immutable byte wrapper | Expected O(1) lookup plus byte hashing/copying |
| Lists | ArrayList | O(n) left push/pop, O(1) index and right push, O(k) range output |
| Hashes | HashMap | Expected O(1) field operation |
| Sets | HashSet | Expected O(1) membership; algebra O(total members) |
| Sorted sets | HashMap + sort on ordered reads | Expected O(1) update, O(n log n) rank/range |
| Expiration | PriorityQueue with entry identity and timestamp | O(log n) scheduling/removal |
| SCAN | Sorted key list with offset cursor | O(n log n) per call; mutation-unstable educational cursor |
| Eviction | Exact scans of metadata | O(n) candidate selection, repeated until under quota |
| Persistence / undo | Full-state binary frames | O(total stored payload + entries) per write |

This version does not claim Redis-level performance: full-state undo and journaling deliberately impose O(database size) work on mutations. LRU/LFU/FIFO choose exact victims using stored access/frequency/creation metadata, rather than an O(1) linked index. LFU counters saturate and do not decay. TTL eviction only considers expiring keys. Random uses a random score per candidate. The quota counts exact stored key and value payload, not object headers, references, auxiliary queues, command buffers, undo images or total JVM heap. INFO exposes heap separately. Keep the JVM/container budget substantially larger than the payload limit.

Expiration is both lazy (lookup) and active (background sweeper). The queue compares entry identity and its current timestamp, so an old event cannot delete a replacement. Stale queue entries trigger bounded rebuilding. Restored deadlines remain absolute epoch milliseconds; recovery drops already expired records.

## Persistence contract

Files: `data/snapshot.jrs`, `data/journal.jrl`, and an exclusive writer `LOCK`. Each journal record has a 12-byte header: 32-bit magic `JRL1`, 32-bit payload length, and CRC32C of the payload, followed by a complete binary state image. Integers are big endian. Maximum frame is 256 MiB.

State images begin with `JRD1`, format version 1, and database count 16. Each database stores its record count. Each record contains length-prefixed key bytes, one-byte type, absolute expiration, access/frequency/insertion metadata, then a type-specific value with explicit counts and byte lengths. There is no Java object deserialization.

Default `always` forces the journal file before acknowledging writes. `os` writes without per-command force: data in the OS cache can be lost on power failure. Both modes depend on storage hardware and filesystem guarantees. A partial trailing record is truncated to the previous complete record during recovery. Invalid headers and checksum mismatches fail startup instead of silently skipping corruption.

Every 60 seconds, SAVE, or BGREWRITEAOF (synchronous here), a checkpoint writes and forces a temporary snapshot, atomically replaces the snapshot, then truncates and forces the journal while holding the engine lock. Unsupported atomic file replacement fails checkpointing and retains the journal. Directory metadata is not explicitly fsynced; this is not a power-loss-proof storage engine. Normal process restarts and truncated-tail recovery are tested; host power-loss guarantees are not. Expiration sweeps need not journal deletions because persisted deadlines are absolute.

## Pub/Sub

Subscriptions live in memory and disappear on disconnect/restart. Channel and glob pattern messages are pushed through the same bounded output queues as replies. Delivery is at most once, with no history, acknowledgement or retry. PUBLISH returns matched subscription deliveries, including a channel and a matching pattern on the same connection. Slow subscribers are disconnected; their messages may be lost. No stream command is accepted inside MULTI.

## Known boundaries

The transport is blocking stream I/O on virtual threads, not a Selector/NIO event loop. RESP parsing handles fragmented frames through bounded stream reads; it is not a reusable nonblocking incremental parser. The optional dashboard uses core JDK HttpServer and dependency-free HTML/CSS/JavaScript to keep local setup small; it is not a React/Spring Boot deployment. Dashboard key display is UTF-8 and cannot losslessly edit arbitrary binary keys. Use the SDK/RESP interface for binary data. No replication, sharding, consensus, automatic failover, TLS termination, custom educational collection implementations, or PostgreSQL/Spring demo is included. Those are separate roadmap projects rather than empty modules or simulated features.
