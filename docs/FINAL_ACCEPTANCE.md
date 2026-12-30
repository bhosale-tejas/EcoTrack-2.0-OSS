# Final consolidated verification · 30 December 2026

**Historical evidence only.** These results predate the source-only preview and its fixture changes. The run used Java 21, Node 24, Chromium and synthetic Docker data on Linux. See the [preview notes](RELEASE_NOTES.md) for changes and verification limits.

## Fresh verification

| Check | Result and limits |
|---|---|
| `./mvnw -o -T2 verify` | 104 passed, zero failures, errors or skips across the media library and ten applications. After the login change only SecurityFlowTest was rerun. Both methods passed. |
| Frontend `npm test` and `npm run build` | 32 tests in ten files passed. Build succeeded. |
| `node scripts/check-design.mjs` | 199 operations mapped, traceability, local links and foreign key ownership passed. |
| `python3 scripts/check-api-boundary.py` | Chromium sent one unauthenticated request per method and path with a valid CSRF token. All 193 session operations returned 401. Five public operations and the unsigned empty payment webhook returned 400. These results establish perimeter behavior only. |
| `python3 scripts/readiness.py` | Gateway and nine services ready on 9080–9089, six publishers, three drained queues and 17 exact bindings. MySQL 8.4, Redis and RabbitMQ were real local instances. |
| Distributed control | Two CSRF requests on the primary Gateway returned 200. A second loopback Gateway sharing Redis with a two-request limit returned 429 with Retry-After 60. A disallowed Origin returned 403. |
| `python3 scripts/check-identity-oauth.py` | Real loopback S256, access lifetime, rotated refresh, family revocation on replay and machine scope isolation passed. Natural expiration waiting was disabled. |
| `python3 scripts/check-wishlist.py` | All 13 authenticated reads returned valid lists at concurrency 1, 4 and 8. Maximum times were 672, 834 and 2516 ms. No 503 in this sample. Latency remains a concern. |
| `python3 scripts/check-carbon-catalogue.py` | Seven OpenAPI samples passed. No fresh source archive validation. |
| `python3 scripts/check-media.py`, `check-hardening.py`, `check-notification-worker.py` | Signed object round trip, missing object, PDF preview, MFA schemas, readiness failure reporting, encrypted synthetic backup and Chromium simulated push passed. Object server, scanner, dump source and push were simulated. |
| `python3 scripts/test-stability.py`, `node --test scripts/windows/stack.test.mjs` | Three stability and six launcher tests passed. The Linux run reused the launcher environment mapping with local mock providers. Native PowerShell, Windows ACLs, Docker Desktop provisioning, restart and teardown remain unverified. |

## Defects and reruns

* **High, corrected locally in 5fa9ed4.** Chromium refused the cross-origin callback after the successful Identity form POST. The browser console identified form-action. The previous HTTP-client suite passed despite the browser failure. Allow only self and the validated BFF origin for form redirects. Keep frame, base, CSRF and PKCE restrictions. The focused header assertion, browser OAuth and wishlist tests passed after restart.
* **Environment.** Carbon could not bind occupied 8085. Used server port 18085 and the corresponding Gateway override. The conflicting listener was left alone. Loaded Authlib from the existing validation cache.
* **Harness.** An initial non-browser client lost the secure session cookie on HTTP loopback and encountered CSRF denials. A document served directly from the CSRF endpoint also blocked fetch under the API CSP. The committed probe uses the real frontend document and browser cookies. No policy was disabled.
* **MFA fixture.** Closing the pending enrollment browser before verification caused 403 on the initial Civic, Marketplace and Orders operator step-ups. Re-enrolled and verified within one session, respected the six-attempt window and spaced later administrator actions across TOTP steps.

* **Portal test drift.** The old smoke test waited for a retired Citizen preview. The corrected check used localhost and verified the sign-in gate on Citizen, Worker, Seller and Administrator routes at widths 360 and 1280.
* **Civic coverage gap.** All functional checks printed success including the React flows, then the operation-set assertion failed. The missing protected evidence GET was added. A focused Chromium run verified 404 for another citizen and 503 without image content for the owner in local mode. The first owner probe incorrectly expected 200 before checking the required scanner policy. The scanner-enabled success path is unverified. The entire Civic suite was not repeated.
* **Fixture storage mismatch.** Two background product image GETs returned 503. The active database referenced five legacy previews split between earlier local directories and absent from the isolated media root. After copying those synthetic PNGs without overwriting originals, five of five authenticated requests returned 200. Pair media storage with database snapshots. This does not establish a cause for historical intermittent wishlist failures.

## Security and release gates

Fresh npm audit reported zero vulnerabilities. The Java runtime inventory resolved 147 public coordinates. The OSV lookup was unavailable on both attempts. Java advisory clearance remains blocked. Flyway also logged a tested-version warning for MySQL 8.4. Verify the supported version matrix before release.

Keep production disabled pending managed TLS and keys, phishing-resistant administrator access and recovery approval, retention and tamper-resistant audit policies, least-privilege deployment, security review, realistic load, failover, alerting, disaster restore and CI verification. See [hardening evidence](SECURITY_HARDENING.md). No actual Razorpay Test Mode, settlement, paid AI, embeddings, private vector database, external mail, live push subscription, production object storage or real malware scanning was accepted. Historical regional data is excluded from this source preview. Authoritative Indian factors, incentives, privacy thresholds, taxes and payout policies remain open.

## Integrated workflows

The browser suites used Playwright, synthetic users, local mail, protected BFF sessions and server-side MFA. Each command below refers to the matching Python script under scripts. Initial failures are retained above.

* **MOD-02 to MOD-04 · check-civic.** Submission, cancellation, queue, role isolation, geolocation, ranking, capacity races, retry, reassignment, resolution, disputes, flags, reopening, verified performance, SLA and mobile and worker views passed before the coverage assertion. No award on submission. Replaying closure produced one award.
* **MOD-05 · check-market.** 36 Marketplace and order operations reported. Seller isolation, product lifecycle, validated PNGs, catalog, discounts, basket refresh, reviews, actual order-derived analytics, low stock and mobile cart passed.
* **MOD-06 · check-orders.** Two buyers contended for one unit. Forged callbacks failed. Late capture was held and refunded. Multi-vendor delivery, immutable snapshots, refund limits, balanced ledger, invoice and seller tracking passed. Direct HTTP assertions verified webhook 401, 400 and 202, including a stable replay receipt. The server used mock charges. TestModeTest used provider doubles.
* **MOD-07 · check-ecomate.** 13 operations including quotas, input controls, multi-item image fixtures, one-use tokens, multilingual responses, source grounding, evaluations and both portals passed. Inference was deterministic. AdaptersTest used substitutes for remote providers.
* **MOD-08 · check-carbon.** 11 operations passed. Six units, historical snapshots, replay, isolation, goals, incomplete periods, what-if separation, factor controls and eligibility publication passed locally with development data.
* **MOD-11 · check-notifications.** 14 JSON contracts, Marathi scheduling, preference filtering, local mailbox, SSE resumption, broadcast audit, deletion and UI passed. Re-publishing a synthetic role grant through RabbitMQ produced one recipient notice. Chromium retained inbox access after push denial. Provider acceptance, device delivery and reads remain separate.
* **MOD-12 · check-admin.** 26 owner-operation denials, scoped access, policy and domain audit history, idempotency, export filtering and isolation, the report UI, CSV download and directory passed. Reports ran before the final reward fixture batch. See the later reconciliation for final totals.

### Community scheduling defect

**Medium, fixed locally in 3ff82ae.** The first check-community run passed posts, stable pagination, group privacy and one verified participation award, then failed to find scheduled article revision 2. The database held a publication timestamp ending in .349009. MySQL CURRENT_TIMESTAMP without a precision returned whole seconds. Both the outer visibility predicate and the latest-revision subquery now use CURRENT_TIMESTAMP(6). With the session clock frozen at .560000 the old predicate still returned revision 1. The new predicate returned 1 immediately before publication and 2 at and after the boundary. Run `python3 scripts/test-publication.py` for the isolated MySQL regression. Six focused Maven tests passed after this change.

### Additional evidence and limitations

* **MOD-01 · check-identity.** Registration, CSRF, duplicate normalization, unverified login, invitations, logout, password reset, seller review, account permissions and revocation passed. Private seller document GET returned 403 to the applicant, 503 to the reviewer without scanning and 404 after decision. The development decision fixture does not prove production verification of seller documents.
* **FR-12-05.** The approved second knowledge edition was already present. Unsupported text, insufficient permission and duplicate publication returned 400, 403 and 409. The EcoMate ApplicationTest published the approved edition on an isolated database. No fresh successful HTTP publication was observed. Existing approved knowledge was preserved.
* **MOD-09 · check-rewards.** The initial fixture publisher lacked Netty. After adding the cached jars to CP9 the 14-operation run passed. It covered duplicate events, reclosure, reward limits, competition for wallet and inventory, funding, corrective entries, reversals, fraud holds, privacy, policy versions and dashboard flows. These were simulated benefits.
* **MOD-10 · check-community.** Focused continuation after the SQL fix passed scheduling, human review, appeals, delegated rights, mobile posting and permalink. The continuation used new accounts and timed out on the Verified label without an organizer relationship. A targeted setup registered and verified another synthetic participant. The organizer view and administrative reports and articles then passed. No single uninterrupted rerun of the whole suite is claimed.

## MySQL and event reconciliation

The run began at 10:57:52 UTC. Successful versioned migration filenames matched all nine service directories. Identity 6, Civic 4, Commerce 5, EcoMate 4, Carbon 2, Rewards 3, Community 3, Notifications 4 and Analytics 1 total 32. Identity applied V5 and V6 on startup. This was an upgrade of retained test data. Clean installation and recovery remain separate gates.

* Read-only queries matched 85 distinct new outbox IDs across six owners with zero unsent. For the seven notification event types, distinct producer IDs, inbox matches and IDs with recipient notices agreed across 44 grants, 2 restrictions, 10 submissions, 4 assignments, 3 confirmed orders, 1 redemption and 2 participations. No duplicate event-recipient pairs.
* Two verified closures each reached the intended wallet for 50 XP and 10 points. Two verified participations each credited 25 XP and 5 points. Two synthetic carbon events each credited 10 XP and zero points. The six historical Rewards rejection records remain intact. `python3 scripts/audit-rejections.py` matched all six to source and one accepted award each. Notifications and Analytics had zero rejection records.
* Zero wallet-to-ledger differences, invalid stock reservations, refund mismatches, unbalanced seller settlements, self-verifications, conflicting active assignments, duplicate escalation stages or invalid worker counts were found. All 37 new Civic transitions had actors and timestamps.
* `python3 scripts/reconcile-analytics.py` reconciled the final 30 December UTC snapshot to 10 complaints, 2 verified performance records, INR 307.22 synthetic captures, 4 assignments, 6 escalations, 1 redemption and 44 grants. Earlier dashboard counts predated the final fixtures.

## Verdict

**Conditional local acceptance across 12 modules.** 196 of 199 operations returned a successful status in a business scenario. All mapped routes had a successful response for 65 of 68 requirements. FR-01-05 and FR-02-02 lack clean private previews and FR-12-05 lacks fresh HTTP knowledge publication. Simulated dependencies apply throughout the table. Prioritize live scanner verification, an isolated clean knowledge publication fixture, the Java advisory scan and native Windows testing before broader release validation.

## Requirement results

Every row passed contract mapping and the anonymous boundary probe. Counts show distinct method and path pairs observed in Chromium business runs plus the direct HTTP webhook assertions. A 2xx indicates a successful response. A denial alone cannot establish a working positive path. Partial indicates missing positive evidence. Even full route coverage does not demonstrate every acceptance criterion. See the workflow notes for simulations, failed assertions and external dependencies.

| Requirement | Scope | 2xx / mapped | Result |
|---|---|---:|---|
| FR-01-01 | Register citizen with unique normalized email and secure password; verify email before protected actions. | 2/2 | Local routes |
| FR-01-02 | Authenticate, logout, reset password using expiring single-use tokens and revoke applicable sessions. | 3/3 | Local routes |
| FR-01-03 | Support multiple assigned roles and authorized dashboard switching. | 2/2 | Local routes |
| FR-01-04 | Invite workers and securely provision administrators; prohibit public privileged-role registration. | 3/3 | Local routes |
| FR-01-05 | Accept seller applications and documents; allow authorized review, approval or rejection with reason. | 4/5 | Partial |
| FR-01-06 | Maintain profiles, addresses, account restrictions and granular permissions. | 4/4 | Local routes |
| FR-02-01 | Submit title, description, category, location, priority request and evidence; generate unique reference. Categories include garbage, water leakage, road damage, street light, tree fall and other civic issues. | 2/2 | Local routes |
| FR-02-02 | Allow citizens to view own complaints and timeline; allow authorized staff scoped access. | 2/3 | Partial |
| FR-02-03 | Maintain status history, evidence metadata, timestamps and administrative remarks. | 1/1 | Local routes |
| FR-02-04 | Support category-specific SLA, priority review, escalation and cancellation according to policy. | 4/4 | Local routes |
| FR-03-01 | Match active available workers by specialization, service area, fresh location, distance and capacity. | 1/1 | Local routes |
| FR-03-02 | Rank eligible workers by configurable distance/workload scoring with deterministic tie-break. | 1/1 | Local routes |
| FR-03-03 | Reserve capacity and assign atomically; maintain assignment history. | 1/1 | Local routes |
| FR-03-04 | When no eligible worker is available, register the complaint successfully, keep it in the unassigned complaint queue, and periodically retry automatic assignment using configured eligibility, specialization, availability, location and workload constraints. Allow authorized administrators to assign or reassign manually with a reason. Automatic search radius expansion requires explicit authorization. | 2/2 | Local routes |
| FR-04-01 | Provide worker dashboard, availability and permission-based foreground location updates. | 1/1 | Local routes |
| FR-04-02 | Allow assigned worker to start task and upload before/after evidence. | 1/1 | Local routes |
| FR-04-03 | Submit resolution for citizen confirmation, dispute or eligible automatic closure. | 2/2 | Local routes |
| FR-04-04 | Allow evidence-backed fake complaint flags and administrative review; support reopen, close or reassign. | 2/2 | Local routes |
| FR-04-05 | Display verified workload and performance metrics. | 1/1 | Local routes |
| FR-05-01 | Allow approved sellers to create, edit, archive products, categories, images, prices and stock. | 9/9 | Local routes |
| FR-05-02 | Provide searchable, filterable, paginated catalog and product detail pages. | 2/2 | Local routes |
| FR-05-03 | Maintain persistent carts and wishlists; validate quantity and current availability. | 6/6 | Local routes |
| FR-05-04 | Support discounts, offers, reviews, ratings and moderation. | 7/7 | Local routes |
| FR-05-05 | Provide seller catalog, inventory, low-stock alerts and sales analytics. | 2/2 | Local routes |
| FR-06-01 | Validate checkout server-side, calculate monetary totals, snapshot address and prices, and split parent order into seller orders and items. | 2/2 | Local routes |
| FR-06-02 | Reserve inventory atomically with expiry and safe release. | 1/1 | Local routes |
| FR-06-03 | Use Razorpay as the approved primary payment provider and Razorpay Test Mode during development. Create Razorpay orders server-side and verify the signature, gateway order/payment IDs, amount, currency and payment state. Keep the integration loosely coupled to support future provider changes. | 3/3 | Local routes |
| FR-06-04 | Verify webhook authenticity, deduplicate events and reconcile uncertain or late payments. | 2/2 | Local routes |
| FR-06-05 | Support seller-specific fulfillment, tracking, cancellation and return requests. | 6/6 | Local routes |
| FR-06-06 | Support full and partial refunds, commission, seller settlement and financial audit records. | 3/3 | Local routes |
| FR-06-07 | Generate invoices and order/payment history with immutable financial snapshots. | 3/3 | Local routes |
| FR-07-01 | Provide environmental chatbot with conversation context and multilingual support. | 3/3 | Local routes |
| FR-07-02 | Classify text and images, including multiple waste items, into structured categories with uncertainty handling. | 2/2 | Local routes |
| FR-07-03 | Retrieve verified disposal guidance from versioned knowledge sources using RAG. | 1/1 | Local routes |
| FR-07-04 | Route requests through capability-aware provider adapters with fallback and bounded retries. | 1/1 | Local routes |
| FR-07-05 | Maintain versioned prompts, usage/token/cost metrics, quotas and feedback. | 3/3 | Local routes |
| FR-07-06 | Provide admin knowledge management, evaluation datasets and quality monitoring. | 2/2 | Local routes |
| FR-08-01 | Record activity inputs for transport, electricity, cooking, food, shopping and waste with explicit units and periods. | 2/2 | Local routes |
| FR-08-02 | Calculate deterministic CO2e using versioned region-appropriate emission factors and source metadata. | 2/2 | Local routes |
| FR-08-03 | Persist assessments and activity history; provide category breakdown and comparable baseline trends. | 1/1 | Local routes |
| FR-08-04 | Support reduction goals, what-if scenarios and personalized recommendations. | 4/4 | Local routes |
| FR-08-05 | Issue eligible rewards only under verified, deduplicated policy; distinguish estimates from certified savings. | 1/1 | Local routes |
| FR-09-01 | Maintain separate lifetime XP and redeemable points wallet with immutable ledger. | 1/1 | Local routes |
| FR-09-02 | Award points for eligible domain events under versioned policies and unique event references. | 1/1 | Local routes |
| FR-09-03 | Support levels, badges, achievements, streaks, challenges and leaderboards. | 3/3 | Local routes |
| FR-09-04 | Provide reward catalog, inventory, coupons and server-authorized scratch reveal. | 3/3 | Local routes |
| FR-09-05 | Redeem, expire, reverse or adjust points atomically with audit trail. | 2/2 | Local routes |
| FR-09-06 | Support fraud review, funded reward fulfillment and administrative analytics. | 3/3 | Local routes |
| FR-10-01 | Create, edit and archive posts with media, tags, mentions and permanent links. | 6/6 | Local routes |
| FR-10-02 | Support reactions, nested comments, bookmarks and following with pagination. | 8/8 | Local routes |
| FR-10-03 | Provide latest, trending, following and relevant regional feeds with privacy safeguards. | 1/1 | Local routes |
| FR-10-04 | Support public/private groups, memberships and moderator permissions. | 3/3 | Local routes |
| FR-10-05 | Manage campaigns, events, registration and verified participation. | 4/4 | Local routes |
| FR-10-06 | Publish sourced awareness articles with drafts, versions and scheduling. | 2/2 | Local routes |
| FR-10-07 | Support reporting, AI-assisted moderation, human decisions and appeals. | 5/5 | Local routes |
| FR-11-01 | Consume business events into persistent recipient inbox with deduplication. | 1/1 | Local routes |
| FR-11-02 | Provide real-time in-app updates, read/unread, pagination and recipient-scoped deletion. | 3/3 | Local routes |
| FR-11-03 | Support email and permission-based browser push; optional SMS subject to provider approval. | 3/3 | Local routes |
| FR-11-04 | Manage versioned multilingual templates, channel preferences, quiet hours and scheduled reminders. | 4/4 | Local routes |
| FR-11-05 | Track delivery attempts, bounded retries and terminal failures; distinguish provider acceptance from read status. | 1/1 | Local routes |
| FR-11-06 | Support authorized broadcasts and delivery analytics. | 2/2 | Local routes |
| FR-12-01 | Provide permission-scoped admin portal for users, workers, sellers and account restrictions. | 2/2 | Local routes |
| FR-12-02 | Manage complaints, assignments, disputes, SLA policies and escalation. | 1/1 | Local routes |
| FR-12-03 | Provide geographic hotspots, complaint trends and verified worker performance. | 5/5 | Local routes |
| FR-12-04 | Manage marketplace, financial reconciliation, refunds, settlements and commissions. | 1/1 | Local routes |
| FR-12-05 | Manage AI knowledge, rewards, community moderation and notification campaigns. | 0/1 | No positive HTTP |
| FR-12-06 | Maintain versioned validated configuration and append-oriented audit history. | 18/18 | Local routes |
| FR-12-07 | Generate permission-scoped reports and exports with filters. | 6/6 | Local routes |

## Operation evidence

Browser and direct webhook response statuses by method and path, excluding the separate anonymous sweep. Repeated statuses appear once. A dash indicates no matching business call observed. The browser observer retained only script name, verb, route template and status. No bodies or query strings were collected.

| Requirement | Operation | HTTP statuses |
|---|---|---|
| FR-01-01 | `POST /api/v1/identity/registrations` | 200, 400, 403 |
| FR-01-03 | `PUT /api/v1/identity/session/role` | 200, 403 |
| FR-01-04 | `POST /api/v1/identity/invitations` | 200, 400, 403 |
| FR-01-05 | `POST /api/v1/identity/seller-applications` | 200, 403 |
| FR-01-05 | `GET /api/v1/identity/seller-applications` | 200, 401, 403 |
| FR-01-06 | `PATCH /api/v1/identity/accounts/{id}` | 200, 403 |
| FR-02-01 | `POST /api/v1/civic/complaints` | 200, 400, 403, 404, 409 |
| FR-02-02 | `GET /api/v1/civic/complaints` | 200, 400 |
| FR-02-03 | `GET /api/v1/civic/complaints/{id}/history` | 200 |
| FR-02-04 | `POST /api/v1/civic/complaints/{id}/escalations` | 200 |
| FR-03-01 | `GET /api/v1/civic/complaints/{id}/candidates` | 200 |
| FR-03-02 | `GET /api/v1/civic/complaints/{id}/ranking` | 200 |
| FR-03-03 | `POST /api/v1/civic/complaints/{id}/assignments` | 200, 409 |
| FR-03-04 | `GET /api/v1/civic/assignments/unassigned` | 200, 403 |
| FR-04-01 | `PUT /api/v1/civic/workers/me/availability` | 200 |
| FR-04-02 | `POST /api/v1/civic/assignments/{id}/start` | 200, 400, 404, 409 |
| FR-04-03 | `POST /api/v1/civic/assignments/{id}/resolutions` | 200, 400, 404 |
| FR-04-04 | `POST /api/v1/civic/assignments/{id}/flags` | 200 |
| FR-04-05 | `GET /api/v1/civic/workers/me/performance` | 200, 401 |
| FR-05-01 | `POST /api/v1/commerce/products` | 200, 400, 403, 409 |
| FR-05-02 | `GET /api/v1/commerce/products` | 200, 400 |
| FR-05-03 | `PUT /api/v1/commerce/cart/{id}` | 200, 404, 409 |
| FR-05-03 | `DELETE /api/v1/commerce/cart/{id}` | 200 |
| FR-05-04 | `POST /api/v1/commerce/products/{id}/reviews` | 200, 400, 404, 409 |
| FR-05-04 | `GET /api/v1/commerce/products/{id}/reviews` | 200 |
| FR-05-05 | `GET /api/v1/commerce/sellers/me/inventory` | 200 |
| FR-06-01 | `POST /api/v1/commerce/checkouts` | 200, 400, 403, 409 |
| FR-06-02 | `GET /api/v1/commerce/purchases/{id}/reservations` | 200 |
| FR-06-03 | `POST /api/v1/commerce/purchases/{id}/payments` | 200, 404 |
| FR-06-07 | `GET /api/v1/commerce/purchases/{id}/payments` | 200 |
| FR-06-04 | `POST /api/v1/commerce/webhooks/razorpay` | 202, 400, 401 |
| FR-06-05 | `PATCH /api/v1/commerce/seller-orders/{id}` | 200, 404, 409 |
| FR-06-06 | `POST /api/v1/commerce/payments/{id}/refunds` | 200, 403, 409 |
| FR-06-07 | `GET /api/v1/commerce/purchases/{id}/invoices` | 200 |
| FR-07-01 | `POST /api/v1/ecomate/conversations` | 200, 400, 409 |
| FR-07-01 | `GET /api/v1/ecomate/conversations` | 200 |
| FR-07-02 | `POST /api/v1/ecomate/classifications` | 200, 404, 429 |
| FR-07-03 | `GET /api/v1/ecomate/knowledge` | 200 |
| FR-12-05 | `POST /api/v1/ecomate/knowledge` | 400, 403, 409 |
| FR-07-04 | `POST /api/v1/ecomate/conversations/{id}/messages` | 200, 400, 403, 404 |
| FR-07-01 | `GET /api/v1/ecomate/conversations/{id}/messages` | 200, 404 |
| FR-07-05 | `GET /api/v1/ecomate/usage` | 200 |
| FR-07-06 | `POST /api/v1/ecomate/evaluations` | 200, 403 |
| FR-08-01 | `POST /api/v1/carbon/activities` | 200, 400, 403, 409 |
| FR-08-01 | `GET /api/v1/carbon/activities` | 200, 403 |
| FR-08-02 | `POST /api/v1/carbon/assessments` | 200, 400, 404 |
| FR-08-03 | `GET /api/v1/carbon/assessments` | 200 |
| FR-08-04 | `POST /api/v1/carbon/simulations` | 200, 400, 404 |
| FR-08-05 | `GET /api/v1/carbon/assessments/{id}/eligibility` | 200, 404 |
| FR-09-01 | `GET /api/v1/reward/wallet` | 200, 403 |
| FR-09-02 | `GET /api/v1/reward/wallet/entries` | 200 |
| FR-09-03 | `GET /api/v1/reward/achievements` | 200 |
| FR-09-04 | `GET /api/v1/reward/rewards` | 200 |
| FR-09-04 | `POST /api/v1/reward/rewards` | 200, 403 |
| FR-09-05 | `POST /api/v1/reward/redemptions` | 200, 400, 409 |
| FR-09-06 | `POST /api/v1/reward/fraud-reviews` | 200, 403 |
| FR-10-01 | `POST /api/v1/community/posts` | 200, 400, 404 |
| FR-10-02 | `POST /api/v1/community/posts/{id}/replies` | 200 |
| FR-10-02 | `GET /api/v1/community/posts/{id}/replies` | 200 |
| FR-10-03 | `GET /api/v1/community/feed` | 200, 404 |
| FR-10-04 | `POST /api/v1/community/groups` | 200 |
| FR-10-04 | `GET /api/v1/community/groups` | 200 |
| FR-10-05 | `POST /api/v1/community/campaigns` | 200 |
| FR-10-05 | `GET /api/v1/community/campaigns` | 200 |
| FR-10-06 | `POST /api/v1/community/articles` | 200, 403 |
| FR-10-06 | `GET /api/v1/community/articles` | 200, 403 |
| FR-10-07 | `POST /api/v1/community/reports` | 200 |
| FR-10-07 | `GET /api/v1/community/reports` | 200, 403 |
| FR-11-01 | `GET /api/v1/notification/notifications` | 200, 404 |
| FR-11-02 | `PATCH /api/v1/notification/notifications/{id}` | 200, 404 |
| FR-11-02 | `DELETE /api/v1/notification/notifications/{id}` | 200, 404 |
| FR-11-03 | `POST /api/v1/notification/subscriptions` | 200, 400, 409 |
| FR-11-04 | `PUT /api/v1/notification/preferences` | 200, 400 |
| FR-11-04 | `GET /api/v1/notification/preferences` | 200 |
| FR-11-05 | `GET /api/v1/notification/deliveries` | 200, 403 |
| FR-11-06 | `POST /api/v1/notification/broadcasts` | 202, 403 |
| FR-12-01 | `POST /api/v1/identity/accounts/{id}/restrictions` | 200 |
| FR-12-02 | `POST /api/v1/civic/disputes/{id}/decisions` | 200 |
| FR-12-03 | `GET /api/v1/admin-analytics/analytics/hotspots` | 200, 403 |
| FR-12-04 | `GET /api/v1/commerce/reconciliation` | 200, 403 |
| FR-12-06 | `PUT /api/v1/identity/configuration/{id}` | 200, 400, 403 |
| FR-12-06 | `PUT /api/v1/civic/configuration/{id}` | 200 |
| FR-12-06 | `PUT /api/v1/commerce/configuration/{id}` | 200, 400, 403 |
| FR-12-06 | `PUT /api/v1/ecomate/configuration/{id}` | 200, 403 |
| FR-12-06 | `PUT /api/v1/carbon/configuration/{id}` | 200, 403, 409 |
| FR-12-06 | `PUT /api/v1/reward/configuration/{id}` | 200, 403, 409 |
| FR-12-06 | `PUT /api/v1/community/configuration/{id}` | 200, 403 |
| FR-12-06 | `PUT /api/v1/notification/configuration/{id}` | 200, 403, 409 |
| FR-12-06 | `PUT /api/v1/admin-analytics/configuration/{id}` | 200, 400, 403 |
| FR-12-07 | `POST /api/v1/admin-analytics/exports` | 202, 403, 409 |
| FR-01-01 | `POST /api/v1/identity/verifications` | 200, 400 |
| FR-01-02 | `DELETE /api/v1/identity/sessions/current` | 200 |
| FR-01-02 | `POST /api/v1/identity/password-resets` | 200 |
| FR-01-02 | `POST /api/v1/identity/password-resets/confirm` | 200, 400 |
| FR-01-04 | `POST /api/v1/identity/invitations/accept` | 200, 400 |
| FR-01-04 | `POST /api/v1/identity/administrators` | 200, 403 |
| FR-01-05 | `POST /api/v1/identity/seller-applications/{id}/decisions` | 200, 403, 409 |
| FR-01-06 | `GET /api/v1/identity/accounts/me` | 200, 401 |
| FR-01-06 | `POST /api/v1/identity/accounts/me/addresses` | 200 |
| FR-01-06 | `PUT /api/v1/identity/accounts/{id}/permissions` | 200 |
| FR-02-02 | `GET /api/v1/civic/complaints/{id}` | 200, 404 |
| FR-02-04 | `POST /api/v1/civic/complaints/{id}/cancellations` | 200 |
| FR-02-04 | `PUT /api/v1/civic/sla/{id}` | 200 |
| FR-03-04 | `POST /api/v1/civic/assignments/{id}/reassignments` | 200, 400 |
| FR-04-03 | `POST /api/v1/civic/resolutions/{id}/reviews` | 200, 404 |
| FR-04-04 | `POST /api/v1/civic/flags/{id}/reviews` | 200 |
| FR-05-01 | `PATCH /api/v1/commerce/products/{id}` | 200, 404, 409 |
| FR-05-01 | `DELETE /api/v1/commerce/products/{id}` | 200, 404 |
| FR-05-02 | `GET /api/v1/commerce/products/{id}` | 200, 404 |
| FR-05-01 | `POST /api/v1/commerce/categories` | 200 |
| FR-05-01 | `GET /api/v1/commerce/categories` | 200 |
| FR-05-03 | `GET /api/v1/commerce/cart` | 200 |
| FR-05-03 | `PUT /api/v1/commerce/wishlist/{id}` | 200 |
| FR-05-03 | `DELETE /api/v1/commerce/wishlist/{id}` | 200 |
| FR-05-03 | `GET /api/v1/commerce/wishlist` | 200 |
| FR-05-04 | `POST /api/v1/commerce/offers` | 200, 400, 404, 409 |
| FR-05-04 | `PATCH /api/v1/commerce/reviews/{id}` | 200, 403 |
| FR-05-05 | `GET /api/v1/commerce/sellers/me/sales` | 200, 403 |
| FR-06-03 | `POST /api/v1/commerce/payments/{id}/verification` | 200, 400 |
| FR-06-04 | `POST /api/v1/commerce/payments/{id}/reconciliation` | 200, 409 |
| FR-06-05 | `GET /api/v1/commerce/purchases` | 200 |
| FR-06-05 | `POST /api/v1/commerce/seller-orders/{id}/returns` | 200 |
| FR-06-05 | `POST /api/v1/commerce/seller-orders/{id}/cancellations` | 200, 404 |
| FR-06-06 | `POST /api/v1/commerce/settlements` | 200, 409 |
| FR-07-05 | `POST /api/v1/ecomate/messages/{id}/feedback` | 200, 404 |
| FR-07-05 | `POST /api/v1/ecomate/prompts` | 200, 403 |
| FR-08-04 | `POST /api/v1/carbon/goals` | 200 |
| FR-08-04 | `GET /api/v1/carbon/goals` | 200 |
| FR-08-04 | `GET /api/v1/carbon/assessments/{id}/recommendations` | 200, 404 |
| FR-09-03 | `GET /api/v1/reward/leaderboard` | 200 |
| FR-09-04 | `POST /api/v1/reward/coupons/{id}/reveal` | 200, 400, 409 |
| FR-09-05 | `POST /api/v1/reward/wallet/adjustments` | 200, 403 |
| FR-09-06 | `POST /api/v1/reward/redemptions/{id}/fulfillment` | 200, 403, 409 |
| FR-10-01 | `PATCH /api/v1/community/posts/{id}` | 200, 403 |
| FR-10-01 | `DELETE /api/v1/community/posts/{id}` | 200 |
| FR-10-01 | `GET /api/v1/community/posts/{id}` | 200, 404 |
| FR-10-02 | `PUT /api/v1/community/posts/{id}/reactions` | 200, 409 |
| FR-10-02 | `DELETE /api/v1/community/posts/{id}/reactions` | 200 |
| FR-10-02 | `PUT /api/v1/community/posts/{id}/bookmark` | 200 |
| FR-10-02 | `DELETE /api/v1/community/posts/{id}/bookmark` | 200, 409 |
| FR-10-02 | `PUT /api/v1/community/follows/{id}` | 200 |
| FR-10-02 | `DELETE /api/v1/community/follows/{id}` | 200 |
| FR-10-04 | `POST /api/v1/community/groups/{id}/members` | 200, 403 |
| FR-10-05 | `POST /api/v1/community/campaigns/{id}/registration` | 200, 403, 409 |
| FR-10-05 | `POST /api/v1/community/participants/{id}/verification` | 200, 403, 409 |
| FR-10-07 | `POST /api/v1/community/reports/{id}/decisions` | 200, 403 |
| FR-10-07 | `POST /api/v1/community/reports/{id}/appeals` | 200 |
| FR-11-02 | `GET /api/v1/notification/stream` | 200, 404 |
| FR-11-04 | `POST /api/v1/notification/templates` | 200, 403 |
| FR-11-04 | `POST /api/v1/notification/reminders` | 200 |
| FR-12-03 | `GET /api/v1/admin-analytics/analytics/performance` | 200 |
| FR-12-07 | `GET /api/v1/admin-analytics/exports/{id}` | 200, 404 |
| FR-01-05 | `POST /api/v1/identity/files` | 202, 400 |
| FR-02-01 | `POST /api/v1/civic/files` | 202, 400, 413 |
| FR-05-01 | `POST /api/v1/commerce/files` | 202, 400 |
| FR-07-02 | `POST /api/v1/ecomate/files` | 202, 400 |
| FR-10-01 | `POST /api/v1/community/files` | 202, 400 |
| FR-02-04 | `POST /api/v1/civic/complaints/{id}/remarks` | 200 |
| FR-05-04 | `GET /api/v1/commerce/reviews` | 200 |
| FR-05-04 | `GET /api/v1/commerce/sellers/me/offers` | 200 |
| FR-05-01 | `DELETE /api/v1/commerce/categories/{id}` | 200, 404, 409 |
| FR-05-01 | `PATCH /api/v1/commerce/categories/{id}` | 200 |
| FR-05-04 | `DELETE /api/v1/commerce/offers/{id}` | 200 |
| FR-05-01 | `GET /api/v1/commerce/files/{id}` | 200, 404, 503 |
| FR-06-01 | `GET /api/v1/commerce/checkout-quote` | 200 |
| FR-06-03 | `POST /api/v1/commerce/payments/{id}/mock-capture` | 200 |
| FR-06-07 | `GET /api/v1/commerce/purchases/{id}` | 200, 404 |
| FR-06-05 | `GET /api/v1/commerce/seller-orders` | 200 |
| FR-06-05 | `POST /api/v1/commerce/returns/{id}/decisions` | 200 |
| FR-06-06 | `GET /api/v1/commerce/payments/{id}/ledger` | 200, 403 |
| FR-07-06 | `GET /api/v1/ecomate/management` | 200, 403 |
| FR-08-02 | `GET /api/v1/carbon/factors` | 200 |
| FR-09-03 | `PUT /api/v1/reward/privacy` | 200 |
| FR-09-06 | `GET /api/v1/reward/management` | 200, 403 |
| FR-10-01 | `GET /api/v1/community/files/{id}` | 200, 404 |
| FR-10-07 | `GET /api/v1/community/configuration` | 200, 403 |
| FR-11-03 | `GET /api/v1/notification/mailbox` | 200 |
| FR-11-03 | `DELETE /api/v1/notification/subscriptions/{id}` | 200, 404 |
| FR-11-06 | `GET /api/v1/notification/management` | 200, 403 |
| FR-12-03 | `GET /api/v1/admin-analytics/analytics/trends` | 200, 400 |
| FR-12-03 | `GET /api/v1/admin-analytics/analytics/assignments` | 200 |
| FR-12-03 | `GET /api/v1/admin-analytics/analytics/escalations` | 200 |
| FR-12-07 | `GET /api/v1/admin-analytics/analytics/captures` | 200, 403 |
| FR-12-07 | `GET /api/v1/admin-analytics/analytics/grants` | 200 |
| FR-12-07 | `GET /api/v1/admin-analytics/analytics/redemptions` | 200 |
| FR-12-07 | `GET /api/v1/admin-analytics/exports/{id}/download` | 200, 404 |
| FR-12-06 | `GET /api/v1/identity/configuration` | 200 |
| FR-12-06 | `GET /api/v1/commerce/configuration` | 200, 403 |
| FR-12-06 | `GET /api/v1/admin-analytics/configuration` | 200, 403 |
| FR-12-06 | `GET /api/v1/civic/configuration/history` | 200, 403 |
| FR-12-06 | `GET /api/v1/community/configuration/history` | 200, 403 |
| FR-12-06 | `GET /api/v1/carbon/configuration/history` | 200, 403 |
| FR-12-06 | `GET /api/v1/notification/configuration/history` | 200, 403 |
| FR-12-06 | `GET /api/v1/reward/configuration/history` | 200, 403 |
| FR-12-06 | `GET /api/v1/ecomate/configuration/history` | 200, 403 |
| FR-12-01 | `GET /api/v1/identity/directory` | 200, 403 |
| FR-01-05 | `GET /api/v1/identity/seller-applications/{id}/document` | 403, 404, 503 |
| FR-02-02 | `GET /api/v1/civic/complaints/{id}/evidence/{fileId}` | 404, 503 |
| FR-01-03 | `POST /api/v1/identity/session/admin-factor` | 200, 403 |
