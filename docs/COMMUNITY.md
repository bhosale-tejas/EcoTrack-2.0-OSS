# EcoConnect · MOD-10 local checkpoint

Use synthetic records and photos only. Open EcoConnect on the Citizen or Administrator dashboard. The service rejects production profiles.

## Setup and recovery

1. Reuse the [Identity](IDENTITY.md) and [Rewards](REWARDS.md) stack with UTC, Java 21, MySQL 8.4, Redis and RabbitMQ. Restrict community_dev to ecotrack_community on loopback 13306. Supply COMMUNITY_DB_PASSWORD outside Git. Flyway applies Community V1 and Rewards V2 on startup.
2. On RabbitMQ foundation at loopback 15673, provision community_dev with configure, write and read restricted to `^community[.]events$`. Supply COMMUNITY_BROKER_PASSWORD and COMMUNITY_RELAY_ENABLED=true. Start Community on 8087 with management on 9087. The relay declares the durable topic exchange. Give reward_dev read access to community.events in addition to the [existing permissions](REWARDS.md). Keep each producer credential separate.
3. Start Rewards with its relay enabled. Confirm the reward.verified queue binds Campaign.ParticipationVerified.v1 before verifying attendance. No diagnostic queue is required. The single local relay uses mandatory publishing, persistent messages and confirms. Inspect unsent outbox rows after five attempts. Resolve routing or availability first and preserve the event ID on authorized recovery. Follow Rewards rejected-message handling for intake failures.
4. Start the rebuilt Identity, BFF and Vite. A synthetic permission administrator can receive community.publish and community.moderate using BOOTSTRAP_ACCOUNT_ID and -Diam.upgradeCommunity=true for one Identity start. Remove the bootstrap settings afterwards. The gateway uses the existing session and CSRF flow. Community checks the active role and permissions through Identity on every request.
5. Back up both schemas before migration. To roll back locally, pause verification, drain events, stop the relay and consumer and retain the outbox, inbox and ledger. Restore matching binaries and compatible snapshots in isolation. Reconcile before reopening. Rollback and production recovery were not exercised.

## Acceptance evidence

| Requirement | Local behavior and checks |
|---|---|
| FR-10-01 | Author edit, archive, UUID permalink, hashtags, mentions and image attachment. Denied another citizen's edit and file reuse. PNG and JPEG inputs up to 5 MiB and four megapixels are decoded and re-encoded as PNG. Up to four files per command. |
| FR-10-02 | One active reaction, duplicate conflict, nested replies with sequence cursors, bookmarks and follows with removal. Method changes conflict on command-key reuse. |
| FR-10-03 | Latest, reaction and reply ranking, following, regional, saved, mentions and tag filters. Recommendations prioritize mentions then followed authors. Each snapshot belongs to one actor and query, lasts ten minutes and rechecks access. No profile address or coordinates are used. |
| FR-10-04 | Public join, private request, owner approval, moderator promotion and removal. Pending and removed members cannot retrieve private posts or media. Group names are discoverable. Only managers see rosters. |
| FR-10-05 | A campaign is a timed event. Another citizen registers before start. The organizer verifies after start with private evidence. Group organizers must retain manager rights and participants must retain membership. Self-registration by the organizer, self-verification, premature verification and duplicate registration failed. |
| FR-10-06 | Publisher-only immutable editions, HTTPS source and scheduled visibility on read. Citizens saw revision two only when due. A moderator without publication rights could not publish. |
| FR-10-07 | Keyword matching is a deterministic AI mock. A flagged post stayed visible until human action. Reports capture a text snapshot. An independent administrator dismissed a flag, hid separately reported content and a different reviewer restored it on appeal. The original reviewer could not decide the appeal. |

## Integration and test commands

On an isolated local stack with synthetic operator credentials in TEST_ADMIN_EMAIL and TEST_ADMIN_PASSWORD and the local mailbox path in MAIL_DIR, run from the repository root with Playwright, Chromium and jsonschema available.

```sh
./mvnw -o -am -pl services/identity-service,services/api-gateway,services/community-service,services/reward-service verify
(cd frontend && npm run build && npm test)
python3 -u scripts/check-community.py
node scripts/check-design.mjs
git diff --check
```

- Maven passed 19 tests across Gateway (1), Identity (7), Community (5) and Rewards (6). Frontend build passed with dependency directive warnings. Vitest passed 17 tests across five files. OpenAPI validation and traceability covered 175 operations and 68 requirements. The local validator also parsed 18 Mermaid diagrams.
- [Browser integration](../scripts/check-community.py) exercises real BFF sessions, service databases and the broker. It creates test accounts and revises the mock rule with its existing keyword. Use a disposable stack with default awards. The script checks 28 JSON operations against the contract, image access separately and concurrent verification by HTTP status.
- A fresh wallet had zero XP before verification. Concurrent commands returned 200 and 409. One delivery credited 25 lifetime XP and five simulated points. For a separate replay check, the same synthetic campaign outbox row was marked unsent in the isolated database and republished to the Rewards binding. MySQL retained one ACCEPTED inbox row and one ledger entry for that campaign and citizen. Tests also cover a fresh message ID for the same source and a wallet at the daily cap. The cap suppresses points while XP continues.
- The final Chromium run passed mobile posting, permalink navigation, attendance display and the administrator case and article views. Across three synthetic campaigns, MySQL recorded three sent outbox rows, three accepted events, three unique ledger sources, 75 XP and 15 simulated points. RabbitMQ reported zero messages left in reward.verified.
- The event contains campaign, participant and citizen IDs. Evidence stays in Community. Rewards checks live recipient eligibility, holds and the shared daily cap before posting. There is no campaign fixture in the runtime award path.

## Limits and pending decisions

Organizer authority derives from event creation in development. Decide production organizer vetting, attendance fraud controls, verification windows, private-group discovery, regional taxonomy, moderation staffing, appeal timelines and retention. Manual reports and mock flags review text. They do not inspect image content. Free text and visible image content may still disclose locations. Production needs distributed abuse controls, validation of [private storage and scanning](MEDIA.md), deletion policy and reviewed content safeguards.

Local writes use a service-wide lock. Feed snapshots are process-local and limited to 500. Directory scans, rankings, read-time scheduling and broker recovery need load and resilience testing. No real moderation model, production data, external payouts or deployment were used. Existing [AI](ECOMATE.md), [Carbon](CARBON.md), [payment](ORDERS.md), [Rewards](REWARDS.md) and other release dependencies remain open.
