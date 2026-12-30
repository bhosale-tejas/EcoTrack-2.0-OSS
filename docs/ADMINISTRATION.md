# Administration and Analytics · MOD-12

Local development only. Use synthetic accounts, locations, payments and content. See [traceability](TRACEABILITY.md) and [contracts](API_CONTRACTS.md).

## Operator workflow

Sign in, switch to an authorized ADMIN role and open /admin. Identity authenticates requests. The gateway forwards each domain request to its existing owner. A visible control never grants permission.

- FR-12-01 · Use analytics.directory for paged role lookups. Only opaque account references, roles, verification and access status are displayed. Invitations, grants, permission changes, seller review and restrictions have separate checks. Worker invitations now require a reason. Prospective Identity audit rows capture state changes without addresses, documents or credentials.
- FR-12-02 · Use Civic controls for assignment ranking and overrides, worker coverage, priorities, resolution disputes, SLA and escalation. Changes stay in Civic transactions with their reasons. Review permissions do not confer financial access.
- FR-12-03 · Select an authorized metric, inclusive UTC days and optional exact dimension. Maximum 366 days ending no later than today. Geographic cells use the floor of latitude and longitude in degrees. Never use a cell as a precise address.
- FR-12-04 · Marketplace moderation, reconciliation, refunds and simulated settlement remain Commerce operations. Finance configuration controls the commission in basis points for future checkout snapshots. Gross captures include late verified payments. For net amounts, adjustments and balances use the Commerce ledger.
- FR-12-05 · Use the respective EcoMate knowledge, reward policy and fraud, Community moderation and Notifications campaign panels. Each service checks its own rights. Providers and external effects remain simulated.
- FR-12-06 · Select a policy owner for authorized history. Identity minimum password length (configured floor 15 through 64), Commerce commission (0–10000 basis points) and Analytics CSV lifetime (1–60 minutes) require the next revision, a reason code and a valid value. Use analytics.identity, finance.configure and analytics.configure respectively. Revisions apply prospectively. Restore a previous value by writing another revision. The other six services retain their own forms, recording scoped change summaries and reason references. Dates, actors and prior/new summaries are append-oriented at application level. No retrospective reconstruction or tamper-proof database guarantee. Never enter secrets in reasons.
- FR-12-07 · An export needs the metric permission plus analytics.export. Download requires the same requester and current permissions. Refresh after a changed snapshot. The default access window is 15 minutes. CSV contains synthetic aggregate rows only.

## Projection semantics

| Scope under analytics | Metrics | Counting rule |
|---|---|---|
| civic | trends, hotspots | One submission per complaint by day or coarse cell. Missing legacy cell is unknown. |
| civic | performance | First attributed verified closure per complaint by pseudonymous worker. Missing worker identifiers are excluded even on earlier projections. |
| civic | assignments, escalations | Initial assignment events by assignment ID and escalation stages by escalation ID. |
| finance | captures | Gross verified INR by distinct payment ID and occurrence day. |
| activity | grants, redemptions | Account and role pairs, and distinct redemption IDs. Neither measures current balances. |

The service validates exchange, routing key, envelope, source identifiers and values before persisting a checkpoint and facts together. Event IDs and business keys suppress replay. Facts use occurrence time, independent of receipt order. No cross-service joins. A queue drain older than 30 seconds, missing heartbeat or unresolved rejection marks data stale and blocks new exports. A current heartbeat cannot establish publisher completeness. Coverage begins at binding. Investigate gaps against the source outbox before authorizing replay with original IDs.

## Local setup and checks

Use Java 21 and existing local services. Provision ecotrack_analytics on loopback MySQL port 13306 for analytics_dev only. Supply ANALYTICS_DB_PASSWORD securely. For RabbitMQ on loopback 15673 use foundation and a dedicated analytics_dev account with configure/write limited to analytics.inbound and read on that queue and identity.events, civic.events, commerce.events and reward.events. Supply ANALYTICS_BROKER_PASSWORD and set ANALYTICS_RELAY_ENABLED=true. Start after the exchanges exist. The HTTP port is 8089. To upgrade an existing synthetic bootstrap operator once, use BOOTSTRAP_ACCOUNT_ID with -Diam.upgradeAnalytics=true on Identity, then restart without the flag.

Commands run from the repository with local caches and test credentials supplied outside source control. The browser harness requires isolated synthetic data and the local mailbox.

```sh
./mvnw -o -pl services/identity-service,services/api-gateway,services/commerce-service,services/civic-service verify
./mvnw -o -pl services/civic-service,services/carbon-service,services/notification-service,services/ecomate-service,services/reward-service,services/community-service verify
./mvnw -o -pl services/admin-analytics-service verify
./mvnw -o -pl services/reward-service verify
./mvnw -o -pl services/identity-service test
(cd frontend && npm run build && npm test -- --maxWorkers=2)
python3 -u scripts/check-orders.py
python3 -u scripts/check-rewards.py
OWNER_HISTORY=1 ADMIN_UI=1 python3 -u scripts/check-admin.py
python3 -u scripts/check-identity.py
python3 -u scripts/check-civic.py
python3 scripts/reconcile-analytics.py
node scripts/check-design.mjs
```

## Release decisions

Approve the role matrix, geographical granularity, minimum cohort size, worker pseudonym handling, metric definitions, retention and physical purge, backfill and rejection recovery before production. Load, failover, durable audit protection, MFA, TLS, secret rotation and independent privacy review remain open. Preserve earlier provider and legal gates including Razorpay Test Mode, tax and payouts, AI inference and vector retrieval, authoritative carbon factors, reward funding, moderation safeguards and external messaging. No live delivery or financial activity was authorized.

## Local verification record · 27 December 2026

The latest runs covered 59 distinct Maven tests across ten projects, counting Civic once and using the revised Rewards and Identity results. All passed. The Vite build and 24 frontend tests passed. Local design checks and an independent OpenAPI parser validated 196 operations, 68 requirement IDs and 18 architecture/database diagrams.

The administrator browser run checked 31 JSON operations plus CSV download and rendered directory and report views. It denied an operations administrator financial access, directory access, configuration changes and another user's exports. It exercised stale fingerprints, invalid ranges, policy bounds, reasons, actor attribution, idempotent writes and all eight metrics. Six policy history endpoints were read. Four were also exercised through configuration changes alongside the three new numeric policies. Separate Identity tests exercised invitations, role switching, seller decisions and revocation. A MySQL sample of twelve new Identity audit rows across nine action types contained actor, time, reason and both state summaries.

The Orders and Rewards scripts passed with synthetic money and inventory, including concurrent writes and replay. The Rewards fixture suite alone missed a real compatibility failure. The new worker field caused strict Rewards parsing to reject Civic messages. Rewards now ignores only that additional field. Four synthetic outbox messages were re-sent with their original IDs and all four reached ACCEPTED. Historical rejection records were retained. Eight fixture closures without worker attribution are excluded from performance. Six early escalation events needed replay after queue binding. Re-sending an already counted event did not inflate totals.

The Civic harness initially encountered service restarts, a 503 during startup, an outdated operation count and a browser navigation timeout. After adding the history request and running on a stable stack, all 24 Civic operations passed including assignment races, disputes, verification and mobile flows. A changing report returned 409 during concurrent writes. A stable rerun passed.

Final reconciliation for the synthetic UTC day matched 31 submissions in four cells, eight verified closures across eight workers, 16 assignment events, 14 escalation events, 38 grants, one redemption and INR 107.22 in gross mock captures. Complaint, worker and payment checks used source records. Other counts used owner outboxes. The read-only harness queried one schema at a time. All eight Civic closure IDs were accepted by Rewards. RabbitMQ showed zero queued or unacknowledged analytics messages and MySQL showed zero Analytics rejections. The final Identity sample included 18 of 18 complete audit state pairs. This evidence covers the synthetic day only.
