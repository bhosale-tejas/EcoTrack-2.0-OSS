# Local system stabilization · 28 December 2026

The published acceptance baseline is dee3c30. This addendum records focused retests on synthetic data. [Original findings and current requirement evidence](SYSTEM_ACCEPTANCE.md) remain distinct. No external provider was enabled.

## Readiness and recovery

Use the full local stack described in the module guides with separate owner credentials. Start MySQL, Redis and RabbitMQ first. Set IAM_RELAY_ENABLED, CIVIC_RELAY_ENABLED, COMMERCE_RELAY_ENABLED, CARBON_RELAY_ENABLED, REWARD_RELAY_ENABLED, COMMUNITY_RELAY_ENABLED, NOTIFICATION_RELAY_ENABLED and ANALYTICS_RELAY_ENABLED to true **on the respective services**. Start the six publishers before relying on consumers. Wait for all three consumers and all bindings before accepting writes. RabbitMQ cannot recover messages published before the first durable binding from a queue that did not exist.

1. Use /actuator/health/liveness for process liveness. The readiness group on management ports 9080–9089 now checks Redis on Gateway and messaging on applicable owners. Disabled messaging in a standalone non-test profile intentionally fails integrated readiness. Test profiles do not require live providers.
2. Publishers declare their durable topic exchange when idle and refresh the broker check every 15 seconds. Recent success is required within 30 seconds. An unsent event at five attempts or older than 90 seconds fails readiness. Consumers require recent successful drain. All three Rewards bindings are required. After a failure allow at least one successful polling cycle. A busy queue can make the system temporarily unready.
3. Run `python3 scripts/readiness.py` on the local Docker host for a stricter quiet-stack gate. This read-only check uses existing local container administration privileges. It verifies six durable topic exchanges, three durable empty business queues, 17 exact bindings and all six outboxes. Probe queues are excluded. Run before admitting work and again after writers stop. The snapshots cannot prove continuous delivery. Never use the script's local database privileges in an application.
4. If blocked, inspect the indicated owner only. Query `SELECT HEX(id),event_type,attempts,retry_at,created_at FROM outbox WHERE sent_at IS NULL ORDER BY created_at`. Inspect broker access, route and recipient evidence before any replay. The normal publisher retries only below five attempts. For exhaustion, preserve the row, confirm downstream state, obtain operator authorization and redrive only the affected ID through its owner with unchanged payload and identity. No automatic retry reset or bulk purge was added. Verify a confirm, the corresponding inbox and one business effect. Six historical Rewards rejection records remain for review.
5. Analytics invalidates the drain timestamp on backlog or intake failure. Missing, stale, future and rejected input blocks fresh export generation. Run `python3 scripts/reconcile-analytics.py` after the gate. It rechecks producer row counts, latest creation times and checkpoint count before accepting a comparison, refuses pending outboxes or stale intake, and retries at most twice after the first mismatch. This assumes retained append-only event histories and is not a distributed transaction. Use a stable UTC day with REPORT_DAY. Unpublished upstream writes cannot be inferred from an empty queue alone.

## Focused verification

Use the project caches, local synthetic secrets and browser setup from the acceptance report. These commands are checks on development fixtures. They change local data. The optional replay sends one just-created grant again through the original publisher.

```sh
./mvnw -o -pl services/identity-service -Dtest=ApplicationTest package
./mvnw -o -pl services/commerce-service,services/admin-analytics-service -Dtest=ApplicationTest,AnalyticsTest test
./mvnw -o -pl services/commerce-service -Dtest=ActorFailureTest test
python3 -B scripts/test-stability.py
bash scripts/check-redis-readiness.sh
python3 scripts/readiness.py
CHECK_NATURAL_EXPIRY=1 python3 -u scripts/check-identity-oauth.py
CHECK_CLOSURE_AWARD=1 python3 -u scripts/check-civic.py
python3 -u scripts/check-community.py
CHECK_NOTIFICATION_UI=1 REPLAY_GRANT=1 python3 -u scripts/check-notifications.py
REPORT_DAY=2026-12-27 OWNER_HISTORY=1 python3 -u scripts/check-admin.py
python3 -u scripts/check-wishlist.py
python3 scripts/reconcile-analytics.py
REPORT_DAY=2026-12-27 python3 scripts/reconcile-analytics.py
```

- Identity accepted the original bearer token before its normal ten-minute expiry and returned 401 afterward without client refresh. Rotation, reuse revocation and machine isolation passed. This check used the existing Identity process before rebuilding its readiness indicator to avoid invalidating the grant by restarting. The rebuilt process passed the final gate with all ten applications ready, 17 bindings present, three drained business queues and zero pending or exhausted events across six outboxes.
- Maven ran three Identity tests, 12 focused Commerce and Analytics tests plus one controlled actor-lookup failure test. Three Python regression tests cover missing bindings, exchanges, extra subscriptions, queue checks, exhausted/recovered fixtures and unstable snapshots. A separate Gateway on ports 18080 and 19080 pointing at an unavailable Redis port stayed live and returned HTTP 503 for readiness. The normal gateway supported authenticated browser sessions.
- Civic passed 24 operations. A reasonless reassignment was denied and the accepted change had the expected actor, time and reason. Before confirmation, both the closure outbox count and the reward ledger count were zero. Replaying confirmation still produced one award. Historical override records were not rewritten.
- Community passed 28 schema checks. A new writer inserted a tagged post between page reads. The existing cursor retained the older post exactly once and a fresh first page included the insert. The test schedules registration 30 seconds ahead and waits until the actual start and publication deadlines. This increases headroom without altering server eligibility. Extreme latency can still invalidate the fixture.
- Notifications passed 14 JSON contracts and browser checks. The existing job test initially missed accepted deliveries because it searched only 100 records. Both channels were accepted in MySQL. The updated test follows pages and waits before unsubscribe. It republishes a synthetic grant with its original ID, verifies one notice and checks inbox access after Chromium denies notification permission. External delivery remains simulated.
- Administration denied 26 scoped operations to an operations-only administrator. The first probe with omitted primitive fields returned 400. Supplying the required primitive fields lets authorization run. These are negative checks alongside earlier authorized paths. The same-day export fixture had zero captures. The dated rerun used 27 December with seven synthetic captures totaling INR 414.44 and passed 31 JSON operations, including export privacy. Both UTC days reconciled separately. December 28 legitimately had zero captures.
- Marketplace still has an unresolved intermittent availability issue. The original wishlist response contained COMMERCE_503. Source inspection identifies the Commerce actor lookup as the relevant unavailable path. The retained logs lack the cause for that correlation ID. A mocked Identity server error reproduced the mapping, denied access, avoided retries and excluded upstream details. New warnings record correlation ID, duration and exception class only. Authenticated batches of one, four and eight reads all succeeded with maximum latencies of 215, 983 and 1609 ms respectively. These measurements cannot distinguish an original timeout, upstream failure or other client exception. Preserve the timeouts and collect correlated upstream evidence under representative controlled load.
