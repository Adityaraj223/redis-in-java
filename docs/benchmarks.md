# Reproducible measurements

Measured locally on 10 December 2026 using Windows 11 amd64, Temurin OpenJDK 21.0.13.1, 32 logical CPUs, no explicit JVM flags. Raw outputs are checked into [benchmark-results](benchmark-results/). Machine load, storage write-cache guarantees and CPU frequency were not controlled. These are short engineering smoke benchmarks, not statistically rigorous capacity claims.

## TCP workload

Each process warms up with 1,000 SET/GET pairs, then measures 5,000 synchronous round trips using four virtual-thread workers with independent TCP connections. The keyspace is 1,000 keys, values `payload-0123456789`, with 80% GET / 20% SET, no pipelining. Latencies measure the entire client call, including queueing and server processing; total elapsed time includes worker connection startup. Server uses a 64 MiB payload quota and NOEVICTION.

| Mode | Throughput | Mean | p50 | p95 | p99 |
|---|---:|---:|---:|---:|---:|
| Journal + per-commit fsync | 1,832.0 ops/s | 2.171 ms | 1.832 ms | 6.777 ms | 10.070 ms |
| Persistence disabled | 11,495.6 ops/s | 0.335 ms | 0.300 ms | 0.815 ms | 1.117 ms |

The durable server also had a handful of demo keys and an idle dashboard polling status. The memory-only server had no dashboard. The runs were sequential rather than randomized. These differences and small sample sizes mean the table illustrates the cost of this prototype's durability path without establishing a general speedup ratio. No Redis throughput comparison was performed.

Reproduce durable mode on the default running server:

```powershell
./scripts/run.ps1 benchmark 6380 5000 4
```

For memory-only mode, open another terminal:

```powershell
$env:JREDIS_PORT = '6381'
$env:JREDIS_ADMIN_PORT = '-1'
$env:JREDIS_PERSISTENCE = 'false'
./scripts/run.ps1 server
```

```powershell
./scripts/run.ps1 benchmark 6381 5000 4
```

Benchmark keys use `benchmark:` and remain until explicitly deleted or the memory-only process exits. Use a disposable instance for measurements. Authenticated deployments require adapting the benchmark client to AUTH before its workload.

## JMH collection benchmarks

`MapBenchmark` isolates HashMap and ConcurrentHashMap lookups at 1,000, 10,000 and 100,000 keys. State is thread-local; neither benchmark measures synchronization contention, the database lock, RESP, persistence, or network I/O. Use the full configured warm-up/forks for useful comparisons:

```sh
java -cp jredis-benchmarks/target/jredis-benchmarks-1.0.0.jar org.openjdk.jmh.Main MapBenchmark -rf json -rff map-results.json
```

A shortened smoke run was executed with `-wi 1 -i 2 -w 1s -r 1s -f 1 -p keys=1000`; [raw JMH JSON](benchmark-results/jmh-smoke.json) records actual samples and JVM metadata. With only two measurement iterations the confidence interval is not meaningful; do not present it as a reliable performance ranking.

## What to measure next

Run longer randomized workloads, repeat trials, report hardware/storage and JVM flags, capture JFR/GC logs, monitor process CPU and heap, and vary client concurrency. Add 10k/100k/1m-key fixtures where memory permits. Compare equivalent persistence modes against a real Redis process. Profile full-state serialization before attempting claims about high performance: mutation work is O(database size), so throughput will degrade as the dataset grows. A command-delta journal, indexed eviction and ordered sorted-set structure are concrete future improvements.
