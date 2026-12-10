# Local verification record

Verified on Windows 11 with portable Temurin JDK 21.0.13.1 and Maven 3.9.12, 10 December 2026.

`./scripts/mvn.ps1 -o -B clean verify` completed successfully after downloading the clean/test/build plugins and dependencies. Test results:

| Suite | Tests | Failures / errors |
|---|---:|---:|
| Original KeyValueStore starter | 8 | 0 / 0 |
| Core engine | 24 | 0 / 0 |
| RESP codec | 5 | 0 / 0 |
| Journal persistence | 4 | 0 / 0 |
| TCP server and SDK integration | 7 | 0 / 0 |
| Administration HTTP API | 1 | 0 / 0 |
| CLI quoting parser | 1 | 0 / 0 |
| **Total** | **50** | **0 / 0** |

Also verified JavaScript syntax with `node --check` and Python helper syntax with `py_compile`.

Browser flow observed against the actual local server: connected overview with live metrics; demo dataset creation; key explorer showing all five data types; string edit preserving its TTL; terminal GET displaying the edited value. The final single-node process runs TCP at 127.0.0.1:6380 and the dashboard at 127.0.0.1:8080. Running a clean build on Windows requires stopping the server first because the JVM holds its JAR open.

TCP benchmarks ran with durability enabled and disabled, and a shortened JMH smoke run completed. Raw results and interpretation are in [benchmarks.md](benchmarks.md).

Not executed locally: Docker image/Compose, GitHub Actions on hosted runners, reference comparison against an actual Redis instance, TLS, remote deployment, prolonged load/chaos or power-loss tests. Docker/CI definitions and the reference script are included; their existence is not a claim that those external checks passed. Distributed replication/sharding/failover is not part of this release.
