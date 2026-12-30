# Local performance and resilience · 28 December 2026

Baseline 4591290 on draft PR #2. Synthetic data on a single host with two CPU equivalents, 8 GiB memory and 683 MiB initial free disk. No external providers. The original intermittent COMMERCE_503 remains unresolved. The intentional Redis fault below is a separate incident.

## Authenticated wishlist

One Chromium session in Citizen mode issued three bursts per width without request retries. Width is the number of concurrent browser fetches. Browser connection limits can queue requests before the server sees them. Each run issued 75 requests. All 150 responses were HTTP 200 with the expected item array. Observed error rate and Marketplace 503 rate were both 0%. Each run had 75 successful actor lookups and no lookup failure logs.

| Width | Requests per run | Browser p50 / p95 / max before (ms) | Browser p50 / p95 / max after (ms) | Actor lookup p95 before / after (ms) |
|---:|---:|---:|---:|---:|
| 1 | 3 | 212 / 607 / 607 | 190 / 249 / 249 | 345 / 218 |
| 4 | 12 | 598 / 990 / 990 | 394 / 830 / 830 | 306 / 230 |
| 8 | 24 | 879 / 1843 / 1942 | 782 / 1518 / 1575 | 276 / 214 |
| 12 | 36 | 1268 / 2429 / 2716 | 1309 / 2578 / 2786 | 279 / 327 |

Before and after refer to the Redis timeout change. No speedup is inferred. Percentiles use nearest rank, including cold samples. Commerce debug timing covers the synchronous Identity actor call through response decoding. Isolate the log interval for each run, exclude the separate Redis probes and take the 3, 12, 24 and 36 successive elapsedMicros samples in burst order. Browser timing includes local Vite, Gateway, network queuing and JSON decoding. The two measures cannot isolate the source of tail latency. CPU throttling increased by 34 cgroup periods in the second run. Memory was about 3.27 GiB at the start and end. No OOM kills were recorded.

The proposed NFR-04 target of 500 ms internal p95 at 50 simulated users remains unverified. One session at 12 outstanding requests cannot establish that target. Next, compare concurrent independent sessions on a provisioned host with correlated gateway, HTTP pool, Identity and SQL timings. Preserve request IDs and avoid logging bearer tokens or user data.

## Failure drills

- **Redis.** A six-second server-side command pause held an authenticated read for 6277 ms before returning 200. The five-second diagnostic budget is local. We set connect and command timeouts to two seconds. The first corrected probe returned 503 after 2120 ms. The final probe returned 503 after 2111 ms with SESSION_UNAVAILABLE, matching correlation header and JSON ID, no protected data and no-store caching. The same browser session returned 200 in 217 ms at 6.48 seconds from pause start. No fallback identity or request retry was introduced. This tests a stall, not session loss after failover.
- **RabbitMQ.** The first grant retried once and confirmed 6.47 seconds after restart began. The test then stopped because its SQL helper excluded Notifications. After adding the local schema to the allowlist we independently checked both grants. Each had one notice and one grant projection. A fresh second drill observed a pending retry after 0.85 seconds. From the start of recovery, the broker restart command completed in 1.73 seconds, the outbox was confirmed in 6.11 seconds and both consumers were observed by 7.02 seconds. Re-sending only the new grant with its original ID left one effect per consumer. These are polling observations, not precise delivery timestamps. No retry exhaustion was induced.
- **Recovery.** All ten applications ready, six publishers with no pending or exhausted records, three empty business queues and 17 exact bindings. Reconciliation for 28 December matched eight submissions, two attributed closures, four assignments, 13 escalations, 20 grants, zero captures and zero redemptions. Counts include earlier synthetic records. Zero captures does not exercise payment recovery.

## Historical Rewards audit

No historical event was resubmitted or modified. Each stored payload passed its SHA-256 check and matched the corresponding owner outbox bytes. Every original event ID had an ACCEPTED inbox row, exactly one matching ledger source and the correct citizen wallet. The table uses digest prefixes only.

| Digest prefixes | Recorded exception | Attempts in listed order | Award per event |
|---|---|---|---|
| 160723b61933, 917411dd2916, a904f2dc1d9e, cc8ed5e0d77c | UnrecognizedPropertyException | 5, 5, 5, 5 | Civic 50 XP and 10 points |
| 6f413140812d, 91aea4033b9a | NullPointerException | 5, 4 | Carbon 10 XP and zero points |

The four Civic payloads include workerId, consistent with the [documented compatibility fix](ADMINISTRATION.md). The [Rewards setup record](REWARDS.md) attributes the Carbon failures to direct proxied-field access. The rejection table retains exception classes without stack traces. Its presence alone is not evidence of an outstanding award. Before and after fingerprints of digest-ordered records matched at 369e4352ba42b2a5a89573b6171a88227624b614732ccb7c52808de51e16ffac. Preserve these restricted records under the approved retention process.

## Repeat only on the isolated development stack

Use cached Java 21 dependencies and the browser variables from [stabilization](STABILIZATION.md). Enable DEBUG only for org.ecotrack.commerce.Access during measurement. Provide the local Redis credential through REDISCLI_AUTH. The Redis drill pauses all commands for six seconds. The broker drill stops and restarts the local Rabbit application, creates a disposable account and requeues only its new grant. Never run either during unrelated activity. If the harness is forcibly terminated while RabbitMQ is stopped, use the existing container's rabbitmqctl start_app and check readiness.

```sh
./mvnw -o -pl services/commerce-service -Dtest=ActorFailureTest package
./mvnw -o -pl services/api-gateway -Dtest=SessionUnavailableTest package
python3 -B scripts/readiness.py
python3 -B scripts/audit-rejections.py
python3 -Bu scripts/check-performance.py load
python3 -Bu scripts/check-performance.py pause-local-redis
python3 -Bu scripts/check-broker-recovery.py --interrupt-local-broker
python3 -B scripts/readiness.py
python3 -B scripts/reconcile-analytics.py
python3 -B scripts/audit-rejections.py
```

One Commerce and two Gateway tests passed. The Gateway tests cover wrapped Redis failures, redaction, status, correlation and propagation of unrelated errors. Live drills used the existing local infrastructure. No full acceptance suite was repeated.

See the [authenticated Marketplace follow-up](MARKETPLACE_PERFORMANCE.md) for paired timings and the 50-session probe.
