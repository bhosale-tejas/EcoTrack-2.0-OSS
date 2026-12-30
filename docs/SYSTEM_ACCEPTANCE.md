# Consolidated system acceptance · 27 December 2026

Historical development run before the source preview.

Scope covers the twelve approved modules in the [SRS](REQUIREMENTS.md). The [traceability register](TRACEABILITY.md) lists each acceptance criterion, implementation and representative route.

## Decision

**Conditional local acceptance only.** The original 27 December run recorded 32 local, 29 simulated and seven partial requirements. After the [28 December stabilization checks](STABILIZATION.md), 38 have focused local evidence and 30 depend on simulation. All seven prior gaps have targeted evidence. External acceptance, continuous readiness and reliable performance under load remain open. The Marketplace 503 did not recur and its original cause is unresolved.

The rest of the baseline report preserves the initial failures, original run counts and recovery history. The requirement table below incorporates the focused reruns.

## Test boundary

The local run used the existing synthetic stack and retained its data. Java 21, offline Maven, Node 24, Chromium, loopback MySQL, Redis and RabbitMQ were used. The gateway and nine services returned UP on management ports 9080–9089. Carbon used HTTP 18085. Each database's successful versioned Flyway filenames matched the repository. Identity had four, Civic three, Commerce three, EcoMate three, Carbon two, Rewards three, Community two, Notifications three and Analytics one. This checks installation history, not clean provisioning, disaster restore or a production upgrade. Additional isolated test migrations ran through Maven.

## Reproduction

Run from the repository root with synthetic credentials outside Git and the dependency caches described in the linked module guides. Never point these suites at production. They create accounts, adjust fixture timestamps, change policy revisions, send mock events and exercise simulated money.

```sh
./mvnw -o test
(cd frontend && npm run build && npm test -- --maxWorkers=2)
node scripts/check-design.mjs
python3 -u scripts/check-identity.py
python3 -u scripts/check-identity-oauth.py
python3 -u scripts/check-civic.py
python3 -u scripts/check-market.py
python3 -u scripts/check-orders.py
python3 -u scripts/check-ecomate.py
python3 -u scripts/check-carbon.py
python3 -u scripts/check-rewards.py
python3 -u scripts/check-community.py
CHECK_NOTIFICATION_UI=1 python3 -u scripts/check-notifications.py
OWNER_HISTORY=1 ADMIN_UI=1 python3 -u scripts/check-admin.py
python3 scripts/reconcile-analytics.py
```

Use the existing MAIL_DIR, TEST_ADMIN_EMAIL and TEST_ADMIN_PASSWORD for browser sessions. OAuth needs BFF_SECRET and SERVICE_SECRET, Orders and Marketplace use MOCK_WEBHOOK_KEY, and Rewards uses CP9 and CIVIC_BROKER_PASSWORD. Enable the local producer and consumer relays before starting. Run suites sequentially when reproducing on constrained hosts. Wait for the broker to drain before comparing reports. Reconciliation covers a synthetic UTC day including existing records. Cross-service comparisons use separate reads and event IDs without cross-database joins.

## Production exclusions

- Identity and Civic require hardened secret management, TLS, MFA, evidence scanning and jurisdiction-specific review. Field devices and municipal systems were not exercised.
- Commerce uses synthetic INR captures, commissions, refunds and settlement. Razorpay Test Mode, live payouts, taxes and legal invoice requirements are unresolved.
- EcoMate and moderation use deterministic mocks. Inference, embeddings, vector retrieval, evaluation thresholds and retention require approval and independent validation.
- Carbon uses synthetic factors and estimates. Validate methodology, regional sources and factor versions. No credits were certified. Rewards require approved funding, fraud controls and fulfillment.
- Email and Web Push use a local mailbox and synthetic provider acceptance. Real delivery and real push subscriptions remain untested. Provider acceptance does not prove receipt or reading.
- Review analytics cohort privacy, pseudonyms, backfill, export purge, retention and audit protection. Production load, failover, penetration testing and recovery objectives remain open.

## Findings and remediation priorities

Severity reflects release impact. Local simulations are intentional scope limits. No confirmed critical defect surfaced in this sample.

1. **High operational risk · event delivery.** All ten HTTP health endpoints were UP while notification.inbound held 101 messages. The latest notification inbox entry was three days old. The initial Carbon test also failed its sent-event assertion and two eligibility events were pending. Starting local Notifications and Carbon with NOTIFICATION_RELAY_ENABLED=true and CARBON_RELAY_ENABLED=true recovered consumption and publication. Community was also restarted with COMMUNITY_RELAY_ENABLED=true before its test. No application code or persistent configuration was edited. Require a deployment-specific preflight for producer and consumer settings, queue bindings, receipt age and oldest unsent item. Alert on lag and unresolved rejections. HTTP health alone is insufficient.
2. **Medium · service availability.** The first Marketplace run returned HTTP 503 instead of 200 for wishlist during concurrent suites on a two-CPU host. The correlation ID was 290f2aae-c397-4d73-b84d-b5ced750880e. Contention is plausible. Root cause remains unconfirmed. Capture per-hop latency, timeouts and pool pressure under repeatable load before signing off.
3. **Medium · test reliability.** The first Community test received 409 at campaign registration after the organizer rejection. The fixture provides six seconds before registration closes. The API checks the server clock. A timing race is plausible but was not independently timed. Use a controlled clock or a larger verified registration interval in future tests.
4. **Medium · release assurance.** Keep financial simulations, external delivery and synthetic environmental estimates visibly separated from real effects. Commission a security and privacy review before allowing real data. Require retention enforcement, least-privilege credentials and restricted audit access. Review the six pre-existing Rewards rejection records separately. Their existence does not establish six new failures.

## Evidence interpretation

The suite used token-protected browser requests and rendered flows. The gateway and owner APIs enforced role checks. Validation failures, unauthorized access, conflicts, idempotent retries, expired location handling, late payments, replay and SSE reconnection were sampled. Unit and integration results have different scopes. A test that simulates an outage does not measure recovery from a real provider or infrastructure failure.

## Results and disposition

The offline Maven reactor passed 59 tests across all ten projects with zero failures, errors or skips. The frontend build and 24 tests in seven files passed. The design checker and independent parser covered 196 OpenAPI operations and 18 architecture/database diagrams. The 68 unique IDs match the SRS and traceability register in order. This is structural coverage. The browser suites do not exercise every route or every error response.

All twelve Python suites above finished successfully on their final attempts. Three required reruns. Carbon passed 11 operations after enabling its relay. Community passed 28 schema checks with unchanged timing in isolation. Marketplace passed 36 combined Marketplace and order operations in isolation. Neither isolated pass establishes reliability under load. Recovery checks included OAuth rotation and family revocation, simulated callback failures, queue catch-up and stream resumption.

- Citizen and Worker · Identity and OAuth passed. Civic passed 24 operations including mobile complaint submission, field geolocation, concurrent assignment, disputes and verification. All 30 new transition rows contained actor and timestamp. No repeated escalation stage, multiple active assignment per complaint or capacity violation was found.
- Seller and buyer · Product isolation, low stock, offers, cart persistence, last-unit contention, multi-vendor delivery, invoice snapshots, verified reviews, returns and simulated settlement passed. SQL found no negative or overcommitted stock, refund mismatch, capture overrun or nonzero settled seller balance.
- Community and sustainability · EcoMate passed 13 operations with mock classification and retrieval. Rewards passed 14 operations including concurrent redemption. No wallet-to-ledger mismatch or self-verified participation was found.
- Administrator · Notifications passed 14 JSON contracts and rendered inbox and dashboard checks. Administration passed 31 JSON operations plus directory, report and download screens. Export checks covered matching filter totals, changed fingerprints, privacy, unrelated requesters and denied scopes.

### Integrated event evidence

For the run starting at 16:19:30 UTC, separate queries read each owner's outbox. All 79 new records were marked sent. For seven subscribed kinds, 62 of 62 event IDs appeared in both the notification inbox and at least one notification. These comprised 43 grants, two restrictions, eight complaints, four assignments, three order confirmations, one redemption and one participation. No duplicate event-recipient pair was present. This checks local processing, not exhaustive recipient fan-out or external receipt.

Matching Rewards inbox event IDs, ledger source keys and wallet owners against the original citizen IDs confirmed two verified closures at 50 XP and 10 points each, one participation at 25 XP and 5 points, and four Carbon events at 10 XP and zero points each. All seven were accepted. Notifications and Analytics had zero rejection records. Rewards remained at six historical records. RabbitMQ reported zero queued and unacknowledged messages on reward.verified, notification.inbound and analytics.inbound. Six separate local probe queues retained 718 messages in total. No queues were purged.

A first analytics comparison overlapped account creation and failed for grants. The next direct reads matched at 74 grants. After the final suites stopped writing, the full reconciliation passed for 27 December UTC. Source records matched 39 submissions across five cells, ten verified closures across ten workers and INR 414.44 in gross mock captures. Producer outboxes matched 20 assignment events, 16 escalations, two redemptions and 81 grants. These are daily totals, distinct from this run's new events. The earlier browser snapshot showed INR 214.44 before the last Marketplace purchase. Require a stable cutoff or producer watermark for reproducible live reconciliation.

## Requirement evidence

Local means a focused check exercised the criterion. Partial identifies a narrower check or missing proof. Simulated identifies a dependency replaced with a mock or synthetic data. A row records evidence for the stated criterion only. No row establishes production acceptance. The source column names the check script or related Maven suite. SQL refers to independent read-only checks.

| Requirement | Evidence | Scope | Observation |
|---|---|---|---|
| FR-01-01 | Identity | Local | Duplicate normalization, verification and blocked login |
| FR-01-02 | Identity + OAuth | Local | Natural access expiry returned 401, refresh rotation and reuse revocation passed |
| FR-01-03 | Identity | Local | Assigned role switch and denial of unauthorized seller access |
| FR-01-04 | Identity | Local | Worker invitation reason, single use and wrong-role denial |
| FR-01-05 | Identity | Local | Seller rejection, ownership and one-time grant |
| FR-01-06 | Identity | Local | Profile, address and live restriction checks |
| FR-02-01 | Civic | Local | Submission, validation and idempotency |
| FR-02-02 | Civic | Local | Private complaint access and evidence ownership |
| FR-02-03 | Civic + SQL | Local | History after cancellation and actor/time coverage for new transitions |
| FR-02-04 | Civic + SQL | Local | SLA and stage uniqueness |
| FR-03-01 | Civic | Local | Specialization, geography and freshness |
| FR-03-02 | Civic | Local | Stable rank on repeated input |
| FR-03-03 | Civic + SQL | Local | Racing assignments, capacity and active slots |
| FR-03-04 | Civic | Local | Queue, retry and reassignment |
| FR-04-01 | Civic | Local | Offline and expired position checks |
| FR-04-02 | Civic | Local | Task ownership and evidence requirements |
| FR-04-03 | Civic + SQL | Local | Submission produced no award. Replayed confirmation produced one ledger entry |
| FR-04-04 | Civic | Local | Flag, human decision and reopening |
| FR-04-05 | Civic | Local | Disputed work and verified-only performance |
| FR-05-01 | Market | Local | Seller ownership and validation |
| FR-05-02 | Market | Local | Archived item rejected in cart. Separate checkout revalidation in Orders |
| FR-05-03 | Market + Orders | Local | Cart and wishlist across login, price and stock revalidation |
| FR-05-04 | Market | Local | Verified line, moderation, refund and eligibility removal |
| FR-05-05 | Market | Local | Seller-specific sales, stock and mobile views |
| FR-06-01 | Orders | Simulated | Server quote and vendor splits |
| FR-06-02 | Orders | Simulated | Two buyers for one unit |
| FR-06-03 | Orders | Simulated | Simulated signatures and mismatched amount and currency. Razorpay Test Mode blocked |
| FR-06-04 | Orders | Simulated | Mock webhook replay and late refund path |
| FR-06-05 | Orders | Simulated | Seller-specific access and fulfillment |
| FR-06-06 | Orders + SQL | Simulated | Refund limit, duplicate key and captured amounts |
| FR-06-07 | Orders | Simulated | Invoices unchanged after catalog price edit |
| FR-07-01 | EcoMate | Simulated | Conversation ownership, context and language |
| FR-07-02 | EcoMate | Simulated | Ambiguity, hostile output and synthetic multi-item classifier |
| FR-07-03 | EcoMate | Simulated | Grounding, safety and version filtering with curated fixtures |
| FR-07-04 | EcoMate | Simulated | Provider capability, bounded failure and fallback with mocks |
| FR-07-05 | EcoMate | Simulated | Quota before provider invocation |
| FR-07-06 | EcoMate | Simulated | Permission checks, revisions, evaluations and UI |
| FR-08-01 | Carbon | Simulated | Quantity and unit guards |
| FR-08-02 | Carbon | Simulated | Six categories and known synthetic result |
| FR-08-03 | Carbon | Simulated | Historical snapshot after revision |
| FR-08-04 | Carbon | Simulated | Simulation isolation |
| FR-08-05 | Carbon + SQL | Simulated | Eligibility replay and XP-only accounting |
| FR-09-01 | Rewards + SQL | Simulated | Wallet and ledger totals, XP separated |
| FR-09-02 | Rewards | Simulated | Duplicate and reclosed complaint fixtures |
| FR-09-03 | Rewards | Simulated | Leaderboard privacy and achievements |
| FR-09-04 | Rewards | Simulated | One-time reveal and server selection |
| FR-09-05 | Rewards | Simulated | Competing redemptions and inventory |
| FR-09-06 | Rewards | Simulated | Funding guard, fraud hold and reversal |
| FR-10-01 | Community | Local | Post ownership, media and moderation controls |
| FR-10-02 | Community | Local | Duplicate reaction denied. Cursor preserved original order across another session’s insert |
| FR-10-03 | Community | Local | Regional visibility with synthetic geography |
| FR-10-04 | Community | Local | Private group denial and membership removal |
| FR-10-05 | Community + SQL | Simulated | Unverified balance, competing verifications and single award |
| FR-10-06 | Community | Local | Draft visibility, publishing and revisions |
| FR-10-07 | Community | Simulated | Mock flags, human decision and appeal |
| FR-11-01 | Notifications + SQL | Local | Replayed original RabbitMQ grant produced one recipient notification |
| FR-11-02 | Notifications | Local | Recipient read and delete isolation |
| FR-11-03 | Notifications | Simulated | Chromium denied permission and the inbox remained accessible. External push still unverified |
| FR-11-04 | Notifications | Simulated | Mandatory bypass, opt-out and quiet hours |
| FR-11-05 | Notifications | Simulated | Controlled-clock transient retry and exhaustion. No external outage test |
| FR-11-06 | Notifications | Local | Scoped broadcasts, replay and audience isolation |
| FR-12-01 | Admin | Local | Operations-only account denied finance, directory and configuration |
| FR-12-02 | Civic + SQL | Local | Reasonless reassignment denied. Accepted override had actor, reason and timestamp |
| FR-12-03 | Admin + SQL | Local | Hotspots, trends and worker totals |
| FR-12-04 | Orders + Admin | Simulated | Finance access, simulated settlement and ledger |
| FR-12-05 | Admin | Local | 26 restricted owner operations denied to an operations-only admin |
| FR-12-06 | Admin | Local | Numeric policy revisions, invalid values, reason, actor and prior/new state |
| FR-12-07 | Admin + SQL | Local | CSV, scope, privacy, changed snapshots and source totals |
