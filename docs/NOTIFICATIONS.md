# Notifications · MOD-11 local development

Use an isolated synthetic stack. Open Notifications on a role dashboard. Inbox, live updates, preferences, one-time reminders and local mail are available to authenticated accounts. Authorized administrators have separate delivery management and broadcast controls.

## Local setup

1. Reuse [Identity](IDENTITY.md), the BFF, Redis and Vite. Use UTC, Java 21, MySQL 8.4 on loopback 13306 and a notification_dev account scoped to ecotrack_notifications. Set NOTIFICATION_DB_PASSWORD outside Git. Flyway applies V1 through V4 on startup. HTTP binds loopback 8088 and management 9088.
2. Start the Identity, Civic, Commerce, Reward and Community topic exchanges on RabbitMQ foundation before the consumer. On loopback 15673 grant notification_dev configure and write on `^notification[.]inbound$` and read on `^(notification[.]inbound|(identity|civic|commerce|community|reward)[.]events)$`. Set NOTIFICATION_BROKER_PASSWORD and NOTIFICATION_RELAY_ENABLED=true. Verify the seven bindings before producing events. Existing history is not automatically backfilled. Enable each producer's local relay separately.
3. For local simulated push, provision a dedicated development P-256 key pair outside Git. Supply NOTIFICATION_VAPID_PRIVATE as base64url PKCS#8 DER, NOTIFICATION_VAPID_PUBLIC as base64url uncompressed point and NOTIFICATION_KEY as 32 independent random bytes in hex. Missing keys disable registration. Never reuse production keys. The mock verifies its ES256 signature locally against its public key and accepts only https://push.invalid endpoints. The browser requests permission before creating a simulated subscription. No provider URL is contacted.
4. For an existing synthetic permission administrator, supply BOOTSTRAP_ACCOUNT_ID and -Diam.upgradeNotification=true for one Identity start and remove bootstrap settings afterwards. ADMIN plus notification.manage controls templates, delivery metrics, retries and jobs. ADMIN plus notification.broadcast controls scheduled local announcements. The browser never receives OAuth tokens or signing secrets.

## Optional external transports · disabled by default

Use the local modes for development. External sends and subscriptions require separate authorization and an isolated environment. No SMS support is enabled. The Windows launcher explicitly disables both external transports. Use service-only environment variables from a private secret store. Keep passwords, account mappings, subscription URLs, keys and signed headers out of Git, browser bundles, request logs and debug traces.

- **SMTP** uses Spring Mail and Angus for authenticated STARTTLS with required TLS, hostname verification and five-second connection, read and write timeouts. NOTIFICATION_SMTP_ENABLED selects SMTP. Set NOTIFICATION_SMTP_HOST, NOTIFICATION_SMTP_PORT (default 587), NOTIFICATION_SMTP_USER, NOTIFICATION_SMTP_PASSWORD and NOTIFICATION_SMTP_FROM. NOTIFICATION_SMTP_RECIPIENTS is a private comma-separated list of account-UUID=address entries. The operator must verify each mapping and keep it current. There is no live Identity directory sync. Unmapped IDs fail closed. A client cannot select an email address. Use a trusted SMTP host and restrict network egress.
- **Web Push** uses NOTIFICATION_WEB_PUSH, the three push keys above and NOTIFICATION_VAPID_CONTACT (plain mailbox address). Use HTTPS or localhost. Under Preferences choose Allow browser push, grant permission and separately enable PUSH. One active subscription per account. Remove it before switching modes, browser accounts or rotating VAPID keys. Re-register after permission changes. The client sends endpoint and keys through the authenticated BFF. The service encrypts details with recipient-bound AES-GCM. Only the public application key goes to the client. Unsubscribe removes the owned server record and attempts local removal on the registering browser.
- **Network boundary** restricts HTTPS to exact fcm.googleapis.com FCM send/wp and updates.push.services.mozilla.com wpush v1/v2 paths. No redirects, custom ports, credentials, query strings, fragments, raw IPs or arbitrary origins. Validate at registration and after decryption. Require trusted DNS and network-level egress filtering in production. Safari and other hosts need separate validation. RFC 8292 ES256 assertions use the endpoint origin and expire in one hour. Push carries no message payload. A five-minute TTL limits stale alerts. The worker ignores payloads and shows a generic prompt. Opening the application requires the ordinary authenticated session to read inbox content.
- **Recovery** pins provider and push subscription at enqueue. Existing V1–V3 rows remain local. A short transaction claims each external attempt after checking current settings. Provider I/O happens after commit. Revocation cannot recall an in-flight send. Retry SMTP temporary failures and push 408, 429, 5xx and transport failures with configured delays. Push 404/410 deletes only the matching recipient and subscription. Permanent failures become DEAD. Interrupted claims expire after two minutes as UNKNOWN for manual reconciliation. Ambiguous SMTP failures also require review to avoid duplicate mail. Push retries can repeat a wake-up. The worker uses one notification tag.
- **Monitoring** shows provider, state, outcome, attempt count and retry time to notification managers. ACCEPTED records transport acceptance only. Delivery receipts, bounces, live directory verification, automated key rotation and production egress controls remain release work.

## Behavior and acceptance

| Requirement | Behavior |
|---|---|
| FR-11-01 | Validate the exchange, route, event ID, envelope, aggregate and recipient fields. Commit inbox deduplication, unique recipient rows and channel jobs before broker acknowledgement. Invalid messages leave only a rejection digest. |
| FR-11-02 | Read, unread, UUID keyset pages and soft deletion use server identity. SSE emits notification.v1 with notificationId and createdAt. The BFF forwards Last-Event-ID. Each bounded stream rechecks Identity before each batch and reconnects after 1.5 seconds. Use Open inbox after a gap. |
| FR-11-03 | Local mailbox and simulated push remain defaults. SMTP and browser push are opt-in. Provider interoperability is pending. |
| FR-11-04 | English, Hindi and Marathi templates have immutable revisions. The email language also selects inbox text. Per-channel local time and timezone are configurable. A one-time reminder or unread-count digest runs at the requested instant. |
| FR-11-05 | Delivery jobs record each attempt and provider reference independently of inbox read state. RETRY schedules another attempt. DEAD retains the job and its attempt history for authorized staff. No automatic terminal replay. |
| FR-11-06 | Broadcasts take 1–100 explicit account IDs. Duplicate IDs collapse before scheduling. Actor, audience, schedule and text persist together. Dashboard totals include attempts, job states, inbox rows, current read count, rejected events and broadcasts. |

Role grants and restrictions always produce security mail and bypass quiet hours. Push still requires opt-in and subscription. Other optional jobs recheck settings at dispatch. The inbox remains available throughout quiet hours. Defaults are 22:00–07:00 in the selected IANA zone, Asia/Kolkata initially. Equal endpoints disable quiet hours. Override defaults with notification.start, notification.end and notification.zone. Optional channels start disabled. Three retry delays default to 1, 5 and 30 minutes after the preceding failure. An audited revision can replace these delays. notification.mock.failures controls deterministic simulated failures and defaults to zero.

## External adapter verification · 2026-12-29

- `./mvnw -o -pl services/notification-service verify` after resolving the mail dependencies. All ten tests passed, including a loopback SMTP server that offered authentication without STARTTLS. The client withheld credentials and message content. Flyway V4 on H2 in MySQL mode, simulated mail acceptance, recipient isolation, endpoint rejection, VAPID request construction, encrypted subscription binding, retry timing and 410 cleanup.
- In frontend run `npm test -- src/features/notification/Notifications.test.tsx` and `./node_modules/.bin/tsc --noEmit`. Four tests passed including denied permission and mocked PushManager success and rollback.
- `python3 scripts/check-notification-worker.py` passed with Playwright and Linux Chromium. A loopback server and DevTools simulated push exercised real worker registration and the browser notification store. No actual provider registration or OS display verification.
- `node --test scripts/windows/stack.test.mjs` passed four checks on Linux. Native Windows, MySQL, RabbitMQ and real provider interoperability were outside this run.

## Earlier verification

The following commands use the repository toolchain, existing local dependencies and synthetic environment variables. For Python set MAIL_DIR, TEST_ADMIN_EMAIL and TEST_ADMIN_PASSWORD. The Rewards suite also needs its fixture classpath CP9 and CIVIC_BROKER_PASSWORD. The Orders suite requires MOCK_WEBHOOK_KEY. Keep all values outside the repository. These scripts create disposable accounts, events, policy revisions and local records.

```sh
./mvnw -o -pl services/api-gateway,services/identity-service,services/commerce-service verify
./mvnw -o -pl services/notification-service verify
(cd frontend && npm run build && npm test)
CHECK_NOTIFICATION_UI=1 python3 -u scripts/check-notifications.py
python3 -u scripts/check-rewards.py
python3 -u scripts/check-orders.py
python3 -u scripts/check-civic.py
python3 -u scripts/check-community.py
docker exec eco11-rabbitmq-1 rabbitmqctl list_bindings -p foundation source_name destination_name routing_key
node scripts/check-design.mjs
git diff --check
```

Maven passed Gateway 1, Identity 7, Commerce 8 and Notifications 6. The controlled-clock H2 tests check recovery after a transient failure, no early retry, four attempts through minute 36, terminal state, optional channel opt-out, zero implicit reads, overnight quiet hours and scoped order recipients. The frontend build passed with dependency directive warnings. Vitest passed 20 tests including permission denial, administrative visibility and stream cleanup.

For a repeat-delivery check, one synthetic Identity role-grant outbox record was marked unsent on its producer. The same ID was confirmed again and retained one recipient notification. A multi-vendor Commerce event produced three inbox rows. One Civic assignment produced two. Delivery acceptance is local simulation. There is no evidence of external receipt.

## Operational limits and pending decisions

The scheduler uses a local serialization lock and batches of 50. Production needs load, failover and recovery testing, durable redrive authorization, audience eligibility and consent rules, subscription rotation, revocation handling, retention and deletion policies, provider credentials and callback verification. Tombstones, command receipts, mailbox entries and event IDs are retained locally. The local audience is explicitly supplied and does not validate directory membership. Actual provider registrations, external SMTP acceptance and external broadcasts remain unverified. SMS and recurring schedules remain disabled.

Before rollback stop publishers or preserve the durable queue, pause intake and dispatch, and back up the schema. Restore compatible binaries and a matching snapshot in isolation and reconcile event IDs, recipients and channel attempts before resuming. Do not clear inbox or ledger history to force retries. Rollback was not exercised. All prior release gates remain open, including Razorpay Test Mode, real AI/embedding/vector validation, authoritative carbon factors, funded reward policies, Community moderation and production security.

### Reproducing the evidence

Check counts inside ecotrack_notifications after the local suites finish. A broadcast's schedule rows have distinct IDs per recipient. Commands are also scoped by actor, HTTP method, path and idempotency key. A matching retry returns the prior result.

```sql
SELECT title, COUNT(DISTINCT event_ref) AS events, COUNT(*) AS recipients
FROM notification GROUP BY title;
SELECT event_ref, recipient, COUNT(*) FROM notification
GROUP BY event_ref, recipient HAVING COUNT(*) > 1;
SELECT channel, state, COUNT(*) FROM delivery GROUP BY channel, state;
SELECT COUNT(*) FROM delivery d
WHERE d.tries <> (SELECT COUNT(*) FROM attempt a WHERE a.delivery_id=d.id);
SELECT COUNT(*) FROM rejected;
```

The final Chromium run exercised all 14 JSON operations against OpenAPI plus live SSE and Last-Event-ID via the BFF. It checked another account's patch, deletion and cursor rejection, mandatory role-grant email, optional mail suppression, Marathi scheduling, digest, simulated subscription ownership, push and mailbox acceptance, administrator policy conflicts, broadcast deduplication and both rendered dashboards. Frontend tests checked denied permission without a blocked inbox. Manual anonymous GET checks on ports 8080 and 8088 returned 401 and a POST to broadcasts without CSRF on 8080 returned 403.

The first Orders browser run encountered a development page reload. The complete rerun passed including the mock checkout, seller and finance screens. The Rewards suite passed 14 operations and the Civic suite passed 23. Both MySQL migrations succeeded. Flyway warned that MySQL 8.4 exceeds its verified 8.1 range. The local OpenAPI parser validated 179 operations across 68 requirements and Mermaid parsed 18 diagrams.

### Final local integration snapshot

Across synthetic runs the five live local producer services generated 44 distinct RabbitMQ events and 53 recipient rows. These totals exclude the six local reminder, digest and broadcast rows.

| Producer | Events | Recipient rows |
|---|---:|---:|
| Identity grants and restriction | 27 | 27 |
| Civic submissions and assignments | 12 | 16 |
| Commerce confirmations | 3 | 8 |
| Reward redemptions | 1 | 1 |
| Community verified participation | 1 | 1 |

The Community regression passed 28 JSON operations and both dashboards. The verified participation event reached Notifications and independently credited Rewards once. The inbound queue had zero ready or unacknowledged messages. MySQL showed zero duplicate recipient/event pairs, zero attempt-count mismatches and zero rejected messages. It recorded 29 local mailbox acceptances and two simulated push acceptances. One inbox item was marked read at the final snapshot. No external delivery was measured.
