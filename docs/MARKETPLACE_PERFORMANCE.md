# Authenticated Marketplace performance · 2026-12-28

Compared e19bd87 with 9436430 locally. The six-user browser comparison improved p95 by 89.4% and successful throughput by 9.0×. The historical intermittent HTTP 503 did not recur. Its cause remains unknown.

## Identical browser workload

Run `python3 -Bu scripts/profile-market.py --paired --restriction` interactively from the repository with the local Chromium, Playwright, development mailbox and test administrator environment used by the Identity checks. Use synthetic data only. The script creates persistent test accounts. Take counter snapshots at the prompts. Between phases restart only Identity with the candidate and the same JVM limits. This invalidates local sessions. The script signs in the same six accounts again in separate contexts and checks distinct account IDs. Other services stayed warm, so run order may influence results.

Each phase used OAuth login through Vite on localhost port 5173, three warm-up waves, then ten synchronized waves with one request per user. Rotate wishlist, cart and products with limit 5 for 20 reads each. No retries. Browser duration includes JSON parsing, with a 12 second fetch timeout. Require HTTP 200 and an items array. Percentiles use nearest rank. Throughput divides valid responses by elapsed wave time including barriers.

| Browser | Reads | p50 ms | p95 ms | Successful reads/s | Errors |
|---|---:|---:|---:|---:|---:|
| Baseline | 60 | 1148.0 | 1567.7 | 4.62 | 0% |
| Candidate | 60 | 119.4 | 166.6 | 41.69 | 0% |

## Where time went

| Measurement | Baseline | Candidate |
|---|---:|---:|
| Browser fetchStart to requestStart p95 ms | 12.9 | 8.2 |
| Positive browser connection durations | 58/60 | 59/60 |
| Gateway Commerce route mean ms | 1070.75 | 72.48 |
| Commerce p50 / p95 ms | 1049.74 / 1428.46 | 61.33 / 89.14 |
| Identity internal actor p50 / p95 ms | 976.23 / 1373.82 | 31.15 / 53.63 |
| Identity loopback introspection count / mean ms | 60 / 887.74 | 0 / — |
| Identity / Commerce mean pool acquisition ms | 1.30 / 3.58 | 0.32 / 0.42 |
| Identity SELECT count / rows examined / cumulative ms | 256 / 128 / 140.95 | 258 / 130 / 86.61 |
| Commerce SELECT count / rows examined / cumulative ms | 112 / 1556 / 253.24 | 112 / 1556 / 102.89 |
| Identity / Commerce / Gateway CPU seconds | 17.57 / 1.71 / 1.42 | 0.86 / 0.73 / 0.87 |
| Cgroup throttled periods | 128 | 19 |

The baseline actor request spent most of its time waiting for the issuer's own HTTP introspection endpoint, including machine client authentication. Hashing cost was not isolated. Under AD-006 Identity now checks the live access grant, token activity, registered client and authorized scopes in process. Remote services still call Identity. No permission caching, changes to ownership checks, transactions or session limits. This relies on the existing single-process issuer store. Multiple issuer replicas require shared authoritative state.

Browser pre-request time includes connection setup and possible queuing. Four baseline samples found no pending pool requests. Both ten-slot pools had zero timeouts and zero new connections during measurement. Cumulative SELECT lock time stayed below 1 ms per schema per paired window. No evidence justified changing pool sizes, SQL or proxy settings.

## 50-session candidate probe

A setup pilot closed the implicit browser context with its page. Explicit contexts retained independent cookie jars after closing renderers. Run `python3 -Bu scripts/profile-market.py --target` on Linux with cgroup v2. Register and authenticate in pairs, verify 50 distinct accounts, then use Playwright API requests directly to localhost Gateway port 8080 for three waves of 50, rotating the same paths. This saves renderer memory. It is a separate short probe with no baseline comparison.

- All 150 reads succeeded, zero 503s, 54.61 successful reads/s. Client p50 was 851.84 ms and p95 was 994.05 ms.
- Commerce p50 was 139.34 ms and p95 was 240.08 ms. Identity actor p95 was 126.06 ms. Gateway route mean was 168.78 ms. Identity and Commerce mean pool waits were 0.94 and 0.62 ms with no timeouts. There were 37 throttled periods and no OOM kills.
- The sampled internal handlers fell below the proposed NFR-04 threshold of 500 ms. Client p95 exceeded it. Overall acceptance remains open. The route mean cannot establish Gateway p95. Instrument client dispatch, connection waits and Gateway ingress with correlated timestamps on a separate load generator before tuning further.

## Evidence and limits

Shared two-CPU, 8 GiB environment, about 650 MiB disk free. Java 21 with tiered compilation capped at level 1 and two active processors. Heap caps were 210 MiB for Identity and 180 MiB each for Commerce and Gateway. Temporary loopback Actuator measurements used spring.cloud.gateway.requests for routeId commerce and Hikari acquisition, creation and timeout counters. Tomcat access logs measured handler paths with %D in microseconds. MySQL performance_schema statement digest deltas were grouped by service schema. CPU came from process stat counters and throttling from cpu.stat. Snapshot windows of approximately 22 seconds each included background polling and idle time. Nested times overlap. These short runs do not establish sustained capacity.

Three LocalIntrospectorTest cases passed using offline Maven. scripts/check-identity-oauth.py passed PKCE S256, lifetime, refresh rotation, family revocation and machine scope isolation. After the paired run an administrator restricted one synthetic user. Its next wishlist request returned 401 while another session returned 200. Temporary instrumentation was removed and scripts/readiness.py passed. No external provider calls were required.
