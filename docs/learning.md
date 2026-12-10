# Java implementation notes

The original exercise is solved in `jredis-core/src/main/java/com/jredis/KeyValueStore.java`. One object owns one `HashMap<String,String>`. SET uses `put`, GET uses `get`, DEL uses `remove` and reports whether a value existed, and EXISTS uses `containsKey`. Creating a map inside every method would lose state between calls. The map lives on the JVM heap; returning from a method only removes its stack frame, not the live object.

## Java concepts in the code

| Concept | Where and why |
|---|---|
| Variables, primitive types, expressions | Counts and timestamps use long; flags use boolean; arithmetic and comparisons implement limits |
| Conditions, loops, methods | Command handlers validate arguments, iterate collections, and return protocol values |
| Arrays and strings | RESP bulk payloads are byte arrays; String is used only for command names/text interfaces |
| Classes, objects, constructors | Engine, Session and JRedisClient encapsulate state; constructors require dependencies |
| private/public | Entry internals stay in the core package; Database exposes the supported transport boundary |
| static/final | Static helpers have no per-object state; final key bytes/reference fields prevent accidental reassignment |
| Packages/imports | Maven modules separate protocol, storage, durability, transport and SDK |
| Generics | Map<Key,Entry> catches wrong key/value types during compilation |
| Encapsulation | Key clones arrays; outside callers cannot mutate a hashed key |
| Interfaces and polymorphism | Database describes behavior; Engine implements it; Clock can be real or deterministic |
| Composition | TcpServer owns an Engine and optional Journal; it does not inherit storage behavior |
| Inheritance | MutableClock in tests extends abstract Clock and overrides its time source |
| Records/enums | Command/Config are immutable data records; eviction and value types are enums |
| Lambdas/functional interfaces | Handlers and Committer inject behavior; virtual-thread tasks are Runnable/Callable lambdas |
| Streams | Metadata collection and binary command argument mapping; imperative loops remain for mutations |
| Exceptions | DbException becomes RESP error; IOException triggers recovery/connection failure behavior |
| Annotations | @Override validates overrides; JUnit @Test/@ParameterizedTest drive checks; JMH annotations configure measurements |
| try-with-resources | Clients, sockets, journals and file channels are closed on success and failure |
| synchronized/JMM | One engine monitor makes multi-step changes atomic and publishes them to other threads |
| ExecutorService/virtual threads | Separate readers/writers serve blocking sockets without a platform thread per operation |
| CompletableFuture | SDK async calls use a caller-provided executor and preserve failure propagation |
| ConcurrentHashMap | Tracks active sockets, whose lifecycle changes outside the engine lock |
| BlockingQueue | Bounded output and connection pooling provide coordination and resource limits |
| AtomicInteger/AtomicBoolean | Queue byte counts and shutdown state cross reader/writer threads safely |
| volatile | Pool shutdown is visible across borrowers; visibility alone does not make compound operations atomic |
| PriorityQueue | Deadlines are ordered by time; queue events must also validate entry identity |
| Binary serialization | StateCodec explicitly encodes lengths/types rather than Java deserialization |
| GC/heap | Typed objects, copied payloads, undo images and queues contribute more memory than stored bytes |

Optional, reflection, ReentrantLock, ReadWriteLock, custom linked lists, skip lists, Bloom filters and NIO selectors are not forced into the implementation just to check keywords. They are alternatives to study when the workload justifies them. Mockito is unnecessary for the current tests because an injected Clock/Committer and real local sockets give direct evidence of behavior.

## Why the synchronization model matters

Pseudocode for a mutation:

```text
lock the engine
validate the command and role
capture an undo image
apply the typed operation
enforce the payload budget, evicting if configured
append and optionally force the durable frame
if the command or durable write fails, restore the undo image
unlock the engine
send the response outside the lock
```

An integer increment is read → parse → checked arithmetic → write. ConcurrentHashMap makes individual calls safe but cannot make this sequence atomic by itself. A single monitor also makes EXEC isolation straightforward. The cost is that long scans, full-state encoding and disk forcing delay other commands. Virtual threads improve connection scalability, not parallel execution inside that lock.

Database ACID terms: atomicity means operations are not partially visible; consistency means invariants such as types and overflow rules hold; isolation means EXEC commands run without interleaving; durability depends on the configured file synchronization mode and storage guarantees. Redis-inspired transactions do not undo earlier successful commands when a later command has a runtime error. WATCH is optimistic: observe a version and abort if it changed before execution. Holding a lock throughout a transaction is pessimistic exclusion during execution.

## Exercises after reading the solution

1. Replace list ArrayList with a deque or linked structure. Predict which commands improve and which worsen before measuring.
2. Replace sorted-set sorting with a member map plus ordered score/member index. Keep both indexes consistent when a score changes.
3. Design an O(1) LRU index, then explain how snapshot restore and rollback rebuild its metadata.
4. Replace full-state journaling with deterministic mutation records. Store absolute expiration deadlines and make EXEC a single recoverable record.
5. Design a nonblocking decoder returning complete/incomplete/error without consuming partial frames, then integrate bounded writes with Selector.
6. Add a replication experiment with offsets, initial state transfer, reconnect and failure tests. Do not claim automatic failover without a consensus/partition model.

For each exercise, write pseudocode and invariants, implement it, add meaningful failure tests, then measure the relevant workload. See the architecture document for the current costs you can improve.

## Interview prompts

- Why must a hash key's bytes be immutable? Explain collisions, equality and resize behavior.
- How can one TCP request arrive in multiple reads, and multiple requests in one read?
- What happens when two clients INCR the same key? Why is the current result linearizable?
- Why does a stale expiry event need both entry identity and the expected timestamp?
- Which bytes does the payload quota exclude? How would you measure object memory with JOL/JFR?
- What does fsync acknowledge, and what failures can still lose a newly replaced directory entry?
- Why must an SDK avoid retrying INCR after a read timeout?
- What happens if a subscriber cannot consume messages? Contrast at-most-once with durable log delivery.
- Why can transaction runtime errors leave earlier writes applied? How does WATCH change the workflow?
- Where will this implementation bottleneck as the dataset grows, and what would you profile first?
- In replication, what do a network partition and lost acknowledgements mean for consistency? Explain eventual consistency, quorum, split brain and why leader election needs a precise failure model.

Horizontal scaling adds nodes and routing/replication complexity; vertical scaling adds resources to one node. Consistent hashing reduces key movement during membership changes but does not solve migration correctness. CAP concerns behavior during partitions, not a blanket choice of any two database properties. A single-node prototype has a clear single point of failure; no hidden consensus layer exists here.
