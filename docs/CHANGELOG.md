# Development history

## v0.1.0 source preview

Independent MIT source snapshot with new database fixtures and private reporting guidance. The entries below are historical and may describe data absent from this preview.

- 2026-12-30 · Prepared contributor documentation, notices, dependency inventory and a [draft source preview](RELEASE_NOTES.md). No licence or release issued.
- 2026-12-30 · Published f8e4733 to draft PR #2. Corrected Chromium login redirects and microsecond Community scheduling locally. Added [final acceptance](FINAL_ACCEPTANCE.md), API boundary coverage and private preview checks.
- 2026-12-29 · Media published through 417b5d1. Added local [security hardening](SECURITY_HARDENING.md) for grants, administrator MFA, gateway limits and recovery procedures.
- 2026-12-29 · Published Notifications through 6e8e20b. Added [private media storage](MEDIA.md), scanner checks, raster previews and journal recovery locally.
- 2026-12-29 · Published Carbon through fc5ebd1. Added opt-in [SMTP and Web Push](NOTIFICATIONS.md), delivery monitoring and subscription cleanup locally. No external sends.
- 2026-12-29 · Windows setup published through 968386e. Added local [French Carbon reference review](CARBON.md), regional isolation, exact conversions and source checks. Indian inputs remain synthetic.
- 2026-12-29 · Published EcoMate through b1157c8. Added the [Windows PowerShell workflow](LOCAL_SETUP_WINDOWS.md) locally with scoped infrastructure, readiness checks and private NTFS paths.
- 2026-12-29 · Published through 6c9e548. Added [EcoMate adapter and reservation tests](ECOMATE.md) locally. No external provider validation.
- 2026-12-29 · Published through 8b592ce. Added the opt-in [Razorpay Test Mode adapter](ORDERS.md), checkout and durable recovery locally. Provider interoperability remains open.
- 2026-12-28 · Published through e19bd87. Verified [local issuer introspection and Marketplace latency](MARKETPLACE_PERFORMANCE.md). NFR-04 remains open.
- 2026-12-28 · Published stabilization through 4591290. Added local [performance and recovery results](PERFORMANCE_RESILIENCE.md), Redis failure handling, actor timing and a read-only historical rejection audit.
- 2026-12-28 · Published acceptance through dee3c30. Added local [stabilization](STABILIZATION.md) for messaging, Redis, analytics and seven acceptance gaps. The Marketplace 503 cause remains open.
- 2026-12-27 · Published MOD-12 through d76f0e4 to draft PR #2. Recorded [consolidated acceptance](SYSTEM_ACCEPTANCE.md), recovery checks, intermittent failures and open release gates.
- 2026-12-27 · Fast-forwarded draft PR #2 through Notifications f09fafc. Added local [Administration and Analytics](ADMINISTRATION.md), scoped exports, configuration history and [consolidated traceability](TRACEABILITY.md). Worker invitations now require a reason.
- 2026-12-24 · Published Community through ca6897f to draft PR #2. Implemented [Notifications](NOTIFICATIONS.md) locally with recipient-scoped SSE, localized reminders, delivery attempts and audited local broadcasts.
- 2026-12-24 · Published Rewards through a4b82b9 to draft PR #2. Added [EcoConnect](COMMUNITY.md) and connected verified attendance to local reward policies.
- 2026-12-23 · Published Carbon through 057b12b on the draft branch. Added [Rewards](REWARDS.md) locally with verified event consumption, a points ledger, free reveals and simulated fulfillment.
- 2026-12-23 · Published EcoMate through 55cd35d on the draft branch. Added [Carbon Management](CARBON.md) locally with synthetic factors and an eligibility probe.
- 2026-12-23 · Published Orders through a907e8d to the draft branch and added [EcoMate](ECOMATE.md) locally with mock inference and scoped evidence.
- 2026-12-23 · Published MOD-05 to the draft branch. Added local [MOD-06](ORDERS.md) with simulated payments and settlements and verified delivery evidence.
- Baseline 1.0: approved twelve feature-scope decisions; consolidated SRS drafted.
- Phase 4: adopted Phase/Subphase terminology and initialized repository documentation and Codex guidelines.
- 2026-12-05, DD-006 / FR-06-03: Owner-approved payment Option A supersedes the previously approved payment-provider Option B. Razorpay is the primary provider and development uses Test Mode. Advanced payment scope is preserved. Razorpay Route feasibility and account eligibility, live activation, commercial terms, settlement policies and production eligibility remain pending.
- 2026-12-05, DD-003 / FR-03-04 / BR-04 / UC-03: Owner-approved Option A clarifies successful registration, persistent unassigned queuing, periodic constrained retries and authorized manual assignment or reassignment. Retries preserve complaints without duplicates. Automatic radius expansion requires explicit authorization. Exact retry intervals and assignment parameters remain pending.

For future changes record date, affected IDs, old/new behavior, reason, impact, approval and verification status.
- Phase 4 publication confirmed by PR #1, merge a83eb25 on main.
- Phase 5 local documentation, review and publication pending. Owner decisions AD-001 through AD-013 supersede the modular monolith proposal with nine services, isolated databases, a gateway BFF and reliable events. Aligned the SRS, roadmap, overview, repository guidance and progress across MOD-01 through MOD-12. Feature scope and Phase 4 clarifications are unchanged. Database design and contracts remain pending.
- Phases 6–7 proposed nine private database designs, OpenAPI and asynchronous contracts. Owner decisions D1–D3 and A1–A3 remain pending.
- Phase 8 added Maven Wrapper, independent service builds, private health checks and local probe routing.
- Phase 9 initialized a single React and TypeScript application with four preview routes.
- Phase 10 verified the local preview path and isolated infrastructure startups. Combined startup and authenticated business integration remain unverified.

## Phase 11 · Identity

- Accepted the reviewed Phase 6 and 7 baseline and recorded D1–D3 and A1–A3. Reconciled BR-02 and BR-15 with the approved local defaults. Preserved all functional IDs.
- Implemented FR-01-01 through FR-01-06, including MySQL migrations, private test mail, OIDC with PKCE, Redis-backed BFF sessions, account workflows, scoped administration and quarantined documents.
- Added confirmed local RabbitMQ outbox delivery and an optional compact broker image. Verified Identity, Gateway, React and all three infrastructure dependencies together.
- Corrected optional address submission, review queue visibility, stale session display and throttling during active delays. Added browser contract, negative authorization, refresh rotation and machine scope checks. See [Identity](IDENTITY.md) for evidence and remaining security gates.

## Phase 11 · 2026-12-21

- Owner authorized publishing the existing foundation and Identity checkpoint through e73e667. Draft PR #2 targets main. No merge.
- Owner authorized local MOD-02–04, FR-02-01 through FR-04-05 and development defaults for BR-03–06 and BR-17. Implemented the persistent queue, worker capacity controls, evidence lifecycle, SLA, review and verified closure with seven versioned events. Kept Civic changes local.
- Extended the BFF and Identity for live actor and worker checks. Added a local MapLibre fixture, role dashboards, Flyway V1/V2, browser regression coverage and MySQL races. See [Civic](CIVIC.md) for evidence and release gates. No downstream module included.

## Phase 11 · 2026-12-23

- Published the five reviewed Civic commits through c12f94f to dev/foundation-identity and refreshed draft PR #2. Main unchanged.
- Added local MOD-05 seller management, catalog, carts, wishlists, fixed offers, verified reviews, moderation, sales summaries and low-stock alerts. Extended Commerce contracts and added the private Commerce Flyway migration. Delivery facts are synthetic fixtures. MOD-06 remains excluded.
