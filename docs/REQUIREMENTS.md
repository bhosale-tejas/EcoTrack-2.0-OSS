# EcoTrack 2.0 — Software Requirements Specification

Version 1.0 | Planning baseline | 5 December 2026

Status: Consolidated draft for review. All twelve feature-scope decisions are approved; detailed policies and proposed technical targets remain subject to validation. This document specifies intended behavior, not implemented functionality.

[Implementation evidence for all 68 requirements](TRACEABILITY.md) is maintained separately from this baseline.

## 3.1 Introduction and scope

EcoTrack 2.0 is a responsive Java full-stack web platform for civic issue resolution, sustainable commerce, environmental intelligence and community participation. It re-engineers the original Flutter/Firebase application without modifying the original repository.

Objectives: improve complaint resolution and accountability; match workers intelligently; enable secure green commerce; provide evidence-based environmental guidance; track carbon footprints; incentivize verified sustainable actions; enable community participation; provide administrative oversight.

Actors: CITIZEN (self-registration), WORKER (authorized invitation), SELLER (approved application), ADMIN (secure provisioning and granular permissions). One identity may hold multiple roles. External actors include payment, media, mapping, email, push and AI providers.

Baseline stack: Java 21, Spring Boot, Spring Security, Spring Data JPA/Hibernate, MySQL, React/Vite, Maven Wrapper, npm, Git/GitHub. The [approved microservices architecture](ARCHITECTURE.md) applies BR-16 foreign keys within each owning database only. Native mobile apps, guaranteed background GPS, cryptocurrency, tradable carbon credits, IoT hardware, foundational AI model training and real municipal integrations are excluded from initial scope. PWA and legacy data import are conditional future work. Use fresh synthetic development data only; no real user data import is authorized by this specification.

## 3.2 Functional requirements

Each numbered requirement is normative within approved feature scope. Implementation details and policy values marked TBD must be resolved before the relevant implementation. All operations require applicable authentication, authorization, validation, error handling and auditability.

### MOD-01 — Identity and Access Management (DD-001)

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-01-01 | Register citizen with unique normalized email and secure password; verify email before protected actions. | Duplicate email is rejected; unverified account cannot perform protected actions. |
| FR-01-02 | Authenticate, logout, reset password using expiring single-use tokens and revoke applicable sessions. | Expired or reused token fails; revoked session cannot access protected APIs. |
| FR-01-03 | Support multiple assigned roles and authorized dashboard switching. | Citizen with approved seller role can access both portals; unassigned role is denied. |
| FR-01-04 | Invite workers and securely provision administrators; prohibit public privileged-role registration. | Invitation is single-use and grants only authorized roles. |
| FR-01-05 | Accept seller applications and documents; allow authorized review, approval or rejection with reason. | Approval grants seller role once; rejection grants none. |
| FR-01-06 | Maintain profiles, addresses, account restrictions and granular permissions. | Unauthorized profile access is denied; restriction is enforced server-side. |

### MOD-02 — Waste and Civic Complaint Management (DD-002)

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-02-01 | Submit title, description, category, location, priority request and evidence; generate unique reference. Categories include garbage, water leakage, road damage, street light, tree fall and other civic issues. | Valid submission persists once; invalid coordinates or category fail. |
| FR-02-02 | Allow citizens to view own complaints and timeline; allow authorized staff scoped access. | Other citizen cannot read private complaint details. |
| FR-02-03 | Maintain status history, evidence metadata, timestamps and administrative remarks. | Every successful transition records actor and time. |
| FR-02-04 | Support category-specific SLA, priority review, escalation and cancellation according to policy. | Overdue eligible complaint is escalated once per configured stage. |

### MOD-03 — Intelligent Worker Assignment (DD-003)

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-03-01 | Match active available workers by specialization, service area, fresh location, distance and capacity. | Ineligible or stale-location worker is excluded from automatic matching. |
| FR-03-02 | Rank eligible workers by configurable distance/workload scoring with deterministic tie-break. | Identical inputs yield deterministic selection. |
| FR-03-03 | Reserve capacity and assign atomically; maintain assignment history. | Concurrent requests cannot exceed capacity or create two active assignments for one complaint. |
| FR-03-04 | When no eligible worker is available, register the complaint successfully, keep it in the unassigned complaint queue, and periodically retry automatic assignment using configured eligibility, specialization, availability, location and workload constraints. Allow authorized administrators to assign or reassign manually with a reason. Automatic search radius expansion requires explicit authorization. | An unsuccessful assignment attempt leaves the complaint queued. Retries neither lose nor duplicate the complaint or create duplicate assignments, and the search radius stays within its authorized bounds. |

### MOD-04 — Worker Task Management (DD-004)

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-04-01 | Provide worker dashboard, availability and permission-based foreground location updates. | Offline or stale worker is excluded from automatic assignment. |
| FR-04-02 | Allow assigned worker to start task and upload before/after evidence. | Unassigned worker cannot modify task; missing required evidence blocks resolution. |
| FR-04-03 | Submit resolution for citizen confirmation, dispute or eligible automatic closure. | Resolution submission alone does not issue closure reward. |
| FR-04-04 | Allow evidence-backed fake complaint flags and administrative review; support reopen, close or reassign. | Worker flag alone does not penalize citizen; review decision is audited. |
| FR-04-05 | Display verified workload and performance metrics. | Reopened or disputed work is not falsely counted as verified closure. |

### MOD-05 — Green Marketplace (DD-005)

[Local implementation and verification](MARKETPLACE.md) cover the marketplace portion. [MOD-06](ORDERS.md) now revalidates checkout and supplies captured delivery evidence locally.

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-05-01 | Allow approved sellers to create, edit, archive products, categories, images, prices and stock. | Seller cannot modify another seller product; negative price or stock fails. |
| FR-05-02 | Provide searchable, filterable, paginated catalog and product detail pages. | Archived products cannot be purchased. |
| FR-05-03 | Maintain persistent carts and wishlists; validate quantity and current availability. | Cart persists across sessions; checkout revalidates stock and price. |
| FR-05-04 | Support discounts, offers, reviews, ratings and moderation. | Only eligible verified purchasers can review under configured policy. |
| FR-05-05 | Provide seller catalog, inventory, low-stock alerts and sales analytics. | Seller sees only own business data. |

### MOD-06 — Orders and Payments (DD-006)

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-06-01 | Validate checkout server-side, calculate monetary totals, snapshot address and prices, and split parent order into seller orders and items. | Client-supplied total cannot override server total; seller subtotals reconcile. |
| FR-06-02 | Reserve inventory atomically with expiry and safe release. | Two buyers cannot reserve the last unit simultaneously. |
| FR-06-03 | Use Razorpay as the approved primary payment provider and Razorpay Test Mode during development. Create Razorpay orders server-side and verify the signature, gateway order/payment IDs, amount, currency and payment state. Keep the integration loosely coupled to support future provider changes. | Forged or mismatched callback cannot confirm order. |
| FR-06-04 | Verify webhook authenticity, deduplicate events and reconcile uncertain or late payments. | Duplicate webhook produces one business effect; late payment is reconciled without overselling. |
| FR-06-05 | Support seller-specific fulfillment, tracking, cancellation and return requests. | Unauthorized seller cannot fulfill another seller order. |
| FR-06-06 | Support full and partial refunds, commission, seller settlement and financial audit records. | Refund total cannot exceed eligible captured amount; duplicate refund prevented. |
| FR-06-07 | Generate invoices and order/payment history with immutable financial snapshots. | Historical invoice does not change when product price changes. |

### MOD-07 — EcoMate AI (DD-007)

[Local implementation and acceptance limits](ECOMATE.md) cover English, Hindi and Marathi fixtures. Production models, evidence, quotas and retention remain pending.

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-07-01 | Provide environmental chatbot with conversation context and multilingual support. | User can continue a conversation; another user cannot access it. |
| FR-07-02 | Classify text and images, including multiple waste items, into structured categories with uncertainty handling. | Invalid model output is rejected or safely handled; ambiguous item prompts clarification. |
| FR-07-03 | Retrieve verified disposal guidance from versioned knowledge sources using RAG. | Hazardous guidance is grounded in curated sources; unavailable evidence is disclosed. |
| FR-07-04 | Route requests through capability-aware provider adapters with fallback and bounded retries. | Unavailable provider triggers eligible fallback or clear safe error. |
| FR-07-05 | Maintain versioned prompts, usage/token/cost metrics, quotas and feedback. | Quota exhaustion prevents excess provider calls. |
| FR-07-06 | Provide admin knowledge management, evaluation datasets and quality monitoring. | Only authorized staff can publish knowledge; evaluation results are recorded. |

### MOD-08 — Carbon Management (DD-008)

[Local acceptance and policy limits](CARBON.md) cover synthetic Indian factors, synthetic French fixtures and Indian candidate events. Certified savings and reward grants are excluded.

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-08-01 | Record activity inputs for transport, electricity, cooking, food, shopping and waste with explicit units and periods. | Negative or incompatible inputs are rejected. |
| FR-08-02 | Calculate deterministic CO2e using versioned region-appropriate emission factors and source metadata. | Known fixture produces reproducible result with factor version. |
| FR-08-03 | Persist assessments and activity history; provide category breakdown and comparable baseline trends. | Historical assessment remains reproducible after factor update. |
| FR-08-04 | Support reduction goals, what-if scenarios and personalized recommendations. | Simulation does not overwrite actual assessment. |
| FR-08-05 | Issue eligible rewards only under verified, deduplicated policy; distinguish estimates from certified savings. | Repeated assessment cannot bypass reward limits. |

### MOD-09 — Gamification and Rewards (DD-009)

[Local acceptance and policy boundaries](REWARDS.md) cover synthetic offers, XP-only Carbon events and test-only campaign participation.

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-09-01 | Maintain separate lifetime XP and redeemable points wallet with immutable ledger. | Balance reconciles with ledger; XP is not spendable currency. |
| FR-09-02 | Award points for eligible domain events under versioned policies and unique event references. | Repeated event cannot award twice. |
| FR-09-03 | Support levels, badges, achievements, streaks, challenges and leaderboards. | Ranking and achievement eligibility are computed consistently; privacy preferences respected. |
| FR-09-04 | Provide reward catalog, inventory, coupons and server-authorized scratch reveal. | Client cannot select reward or claim twice. |
| FR-09-05 | Redeem, expire, reverse or adjust points atomically with audit trail. | Concurrent redemption cannot overdraw wallet. |
| FR-09-06 | Support fraud review, funded reward fulfillment and administrative analytics. | Unfunded or unavailable reward cannot be redeemed. |

### MOD-10 — EcoConnect Community (DD-010)

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-10-01 | Create, edit and archive posts with media, tags, mentions and permanent links. | Only owner or authorized moderator may modify content. |
| FR-10-02 | Support reactions, nested comments, bookmarks and following with pagination. | Duplicate reaction is prevented; pagination is stable. |
| FR-10-03 | Provide latest, trending, following and relevant regional feeds with privacy safeguards. | Exact residential location is not exposed in regional feeds. |
| FR-10-04 | Support public/private groups, memberships and moderator permissions. | Non-member cannot read private group content. |
| FR-10-05 | Manage campaigns, events, registration and verified participation. | Unverified participation does not trigger rewards. |
| FR-10-06 | Publish sourced awareness articles with drafts, versions and scheduling. | Only authorized publisher can publish. |
| FR-10-07 | Support reporting, AI-assisted moderation, human decisions and appeals. | AI flag alone does not impose irreversible sanctions. |

### MOD-11 — Notifications (DD-011)

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-11-01 | Consume business events into persistent recipient inbox with deduplication. | Duplicate event does not create duplicate recipient notification. |
| FR-11-02 | Provide real-time in-app updates, read/unread, pagination and recipient-scoped deletion. | User cannot modify another user notification. |
| FR-11-03 | Support email and permission-based browser push; optional SMS subject to provider approval. | Denied push permission does not block in-app inbox. |
| FR-11-04 | Manage versioned multilingual templates, channel preferences, quiet hours and scheduled reminders. | Optional messages respect preferences; mandatory security messages follow documented exceptions. |
| FR-11-05 | Track delivery attempts, bounded retries and terminal failures; distinguish provider acceptance from read status. | Transient failure retries; exhausted retry is visible to authorized staff. |
| FR-11-06 | Support authorized broadcasts and delivery analytics. | Broadcast audience and actor are audited. |

### MOD-12 — Administration and Analytics (DD-012)

| Requirement | Required behavior | Acceptance criterion |
|---|---|---|
| FR-12-01 | Provide permission-scoped admin portal for users, workers, sellers and account restrictions. | Operations admin cannot perform finance action without permission. |
| FR-12-02 | Manage complaints, assignments, disputes, SLA policies and escalation. | Manual override requires reason and audit entry. |
| FR-12-03 | Provide geographic hotspots, complaint trends and verified worker performance. | Metrics use explicit status definitions and date ranges. |
| FR-12-04 | Manage marketplace, financial reconciliation, refunds, settlements and commissions. | Financial changes require applicable permission and audit. |
| FR-12-05 | Manage AI knowledge, rewards, community moderation and notification campaigns. | Each administrative operation checks its own permission. |
| FR-12-06 | Maintain versioned validated configuration and append-oriented audit history. | Configuration change records actor, reason and previous/new values without secrets. |
| FR-12-07 | Generate permission-scoped reports and exports with filters. | Export totals match source query; private fields are excluded unless authorized. |

## 3.3 Business rules and validation

| ID | Rule / proposed default | Status |
|---|---|---|
| BR-01 | Normalize email; immutable user ID; roles granted only by authorized workflows. | Required |
| BR-02 | Password policy: minimum 15 characters in development, allow long passphrases, reject common or compromised passwords, hash with Argon2id and progressively throttle after five failures. | Approved development default |
| BR-03 | Complaint coordinates latitude -90..90, longitude -180..180; valid category; nonblank title/description; evidence policy per category. | Development · optional citizen photos, 5 MiB each |
| BR-04 | Automatic assignment radius 10 km, location freshness 5 minutes, capacity 3 active tasks, distance/workload weights 60/40 are approved for local development. | Retry every five minutes. Each automatic retry applies the configured eligibility, specialization, availability, location and workload constraints. Automatic search radius expansion requires explicit authorization. |
| BR-05 | Citizen verification window 48 hours; automatic closure only with before and after evidence when eligible and undisputed. | Approved for development |
| BR-06 | SLA by category and priority; admin overrides require reason. | Development · high 8 h, medium 24 h, low 72 h. Warn at 75% and escalate at 100% once per stage. |
| BR-07 | Store monetary values as decimal INR, compute server-side, use explicit rounding and tax rules; preserve price snapshots. | Local HALF_UP, simulated zero tax and 5% commission. Production terms pending |
| BR-08 | Coordinate reservation expiry and late capture reconciliation. | Configurable 15 minutes locally |
| BR-09 | Refund, cancellation, return and settlement eligibility depend on documented policy and gateway capabilities. | Simulated settlement and seven-day returns locally. Production policy and eligibility pending |
| BR-10 | Carbon factor source, region, unit, version and effective date required; avoid double counting; estimates are not certified credits. | Required; factor dataset TBD |
| BR-11 | Rewards use unique event/policy references; no cash withdrawal; expiry, caps, XP and point values configurable. | Required; amounts and funding TBD |
| BR-12 | Community reports and AI flags require review for serious sanctions; appeals and privacy rules apply. | Required; moderation policy TBD |
| BR-13 | AI secrets server-side; bounded context, input/output validation, no unrestricted privileged tools. | Required; provider, quota, languages, retention TBD |
| BR-14 | Notification preferences, mandatory security exceptions, bounded retries and deduplication. | Required; schedules and retry limits TBD |
| BR-15 | Development limits of 5 MiB for ordinary images and 10 MiB for seller PDF/JPEG/PNG documents. Validate actual content and quarantine private files. | Approved development defaults |
| BR-16 | Store UTC timestamps; use explicit user timezone for display; enforce foreign keys, unique constraints and transaction boundaries. | Required |
| BR-17 | Collect worker location only for permitted operational use; stop collection when unavailable; enforce freshness. | Development · retain latest point only and expire after 24 hours |

### State models (proposed names)

Complaint: SUBMITTED → ASSIGNED → IN_PROGRESS → RESOLUTION_SUBMITTED → CLOSED. A dispute enters ADMIN_REVIEW, which may close, reopen or reassign. Fake flags enter review rather than automatic rejection. Cancellation/rejection require eligible state and reason. If no eligible worker is available, the registered complaint remains SUBMITTED in the unassigned complaint queue for periodic retry or authorized manual assignment under FR-03-04. Reassignment preserves history and releases prior capacity atomically.

Seller application: PENDING → APPROVED or REJECTED; resubmission under policy. Account restriction is separate from role assignment.

Order: PENDING_PAYMENT → CONFIRMED → PROCESSING → SHIPPED → DELIVERED; eligible cancellation and return paths. Parent status is derived from seller-order states; partial fulfillment supported. Payment: CREATED → PENDING → VERIFIED_CAPTURED or FAILED/EXPIRED; uncertain outcomes reconciled. Refund: REQUESTED → PROCESSING → COMPLETED or FAILED; cumulative partial refunds tracked separately. Do not equate browser callback with capture.

Notification delivery: PENDING → PROCESSING → ACCEPTED or RETRY_PENDING or FAILED; read state independent. Reward redemption: REQUESTED → RESERVED → FULFILLED or CANCELLED/FAILED with compensating ledger entry where required.

## 3.4 Non-functional requirements

Targets below are proposed engineering acceptance targets, not measured results or guaranteed production SLAs.

| ID | Requirement and verification |
|---|---|
| NFR-01 | HTTPS in deployed environments; secure cookies/CSRF policy appropriate to chosen authentication; no secrets in repository or logs. Verify security configuration and secret scan. |
| NFR-02 | Enforce role, permission and object ownership checks; test cross-user and cross-role denial. |
| NFR-03 | Validate DTOs, parameterize queries, safely render user content and restrict uploads. Test malicious and invalid inputs. |
| NFR-04 | Proposed p95 internal API latency <=500 ms at 50 concurrent simulated users on documented test environment, excluding external provider calls and large exports. Measure with load test. |
| NFR-05 | Paginate list endpoints (proposed default 20, maximum 100); index measured query patterns; avoid N+1 queries. Verify query plans and load tests. |
| NFR-06 | Atomic local transactions, concurrency controls and idempotent event consumers; external operations reconciled, not assumed ACID. Verify failure injection and concurrent tests. |
| NFR-07 | Provider timeouts, bounded retries, circuit breakers where appropriate and graceful degradation. Test provider outage. |
| NFR-08 | Responsive interface at 360, 768 and 1440 px proposed; keyboard navigation, labels, contrast and WCAG 2.2 AA target. Verify automated and manual accessibility checks. |
| NFR-09 | Minimize personal data; private document access; retention and deletion policies defined before production; no card credentials stored. |
| NFR-10 | Structured logs, correlation IDs, health endpoints, operational metrics and restricted audit records. Verify sensitive data redaction. |
| NFR-11 | Modular boundaries, documented APIs, versioned database migrations, reproducible Maven/npm builds. Verify clean checkout build. |
| NFR-12 | Unit, integration, security and end-to-end tests for critical workflows; no known unresolved critical defects at release. |
| NFR-13 | Proposed backup RPO 24 hours and RTO 4 hours; validate restore in target environment before claiming compliance. |
| NFR-14 | CI checks and documented deployment/rollback procedures; environment-specific configuration and least-privilege DB accounts. |

## 3.5 Use cases and acceptance criteria

The functional requirement tables contain individual acceptance criteria. The following end-to-end scenarios establish cross-module behavior.

| Use case | Actor / precondition | Main flow | Exception / acceptance |
|---|---|---|---|
| UC-01 Registration | Visitor | Register, verify, login | Duplicate email and expired verification rejected. |
| UC-02 Seller onboarding | Verified citizen | Apply, admin reviews, role granted, switch dashboard | Rejected application grants no role; repeat approval idempotent. |
| UC-03 Civic complaint | Citizen | Submit evidence and location, register the complaint, queue it, assign an eligible worker and notify. | If no eligible worker is available, registration still succeeds. The complaint remains in the unassigned queue for periodic retry under the configured constraints or authorized manual assignment or reassignment. Retries preserve the complaint without duplicates. Automatic search radius expansion requires explicit authorization. |
| UC-04 Resolution | Assigned worker and citizen | Start, evidence, submit, confirm, close, reward | Dispute enters review; no reward before eligible closure. |
| UC-05 Fake complaint | Assigned worker, authorized admin | Flag with evidence, review, decision | No automatic penalty; decision audited. |
| UC-06 Multi-vendor checkout | Citizen, available products | Validate, reserve, gateway payment, verify, split fulfillment | Forged callback rejected; duplicate webhook no duplicate order effect; late payment reconciled. |
| UC-07 Return/refund | Buyer, seller, finance admin as applicable | Request, validate, approve, gateway refund, reconcile | Cumulative refund bounded; seller isolation enforced. |
| UC-08 AI guidance | Authenticated citizen | Ask text/image, retrieve knowledge, classify, respond | Invalid output or unavailable provider handled safely; no invented verified guidance. |
| UC-09 Carbon assessment | Citizen | Record activity, calculate, save, compare, simulate | Invalid unit rejected; historical factor version retained; simulation separate. |
| UC-10 Reward redemption | Citizen with eligible balance | Select reward, reserve inventory, debit, fulfill | Concurrent redemption cannot overdraw; failure compensated. |
| UC-11 Community campaign | Citizen, organizer/moderator | Publish event, register, verify participation, reward | Unverified participation not rewarded; private groups protected. |
| UC-12 Notifications | Business event and recipient | Persist inbox, deliver eligible channels, read | Duplicate event deduplicated; failed channel retried independently. |
| UC-13 Admin oversight | Authorized administrator | Filter metrics, review issue, change config, export | Unauthorized permission denied; changes audited. |
| UC-14 Account restriction | Authorized admin | Apply restriction, revoke affected access, notify, expire/review | Restricted operations denied even with existing session; expiry enforced server-side. |

### Release gates

All applicable FR acceptance criteria and critical end-to-end scenarios pass; migrations tested; security and concurrency checks pass; provider sandbox tests pass where applicable; no unresolved critical defects; documentation and review completed. Production launch additionally requires legal/privacy review, provider eligibility, real operational policies, deployment verification and recovery testing.

## 3.6 Consolidated baseline and traceability

| Decision | Module | Status |
|---|---|---|
| DD-001 | MOD-01 — Identity and Access Management | Feature scope approved |
| DD-002 | MOD-02 — Waste and Civic Complaint Management | Feature scope approved |
| DD-003 | MOD-03 — Intelligent Worker Assignment | Feature scope approved |
| DD-004 | MOD-04 — Worker Task Management | Feature scope approved |
| DD-005 | MOD-05 — Green Marketplace | Feature scope approved |
| DD-006 | MOD-06 — Orders and Payments | Feature scope approved |
| DD-007 | MOD-07 — EcoMate AI | Feature scope approved |
| DD-008 | MOD-08 — Carbon Management | Feature scope approved |
| DD-009 | MOD-09 — Gamification and Rewards | Feature scope approved |
| DD-010 | MOD-10 — EcoConnect Community | Feature scope approved |
| DD-011 | MOD-11 — Notifications | Feature scope approved |
| DD-012 | MOD-12 — Administration and Analytics | Feature scope approved |

### Implementation sequence

Foundation and identity → shared media/event/notification/admin foundation → civic operations → green commerce → AI → carbon → rewards → community → advanced notification/admin analytics → production readiness. Security, tests and documentation are continuous. Early event contracts allow later consumers without rewriting core workflows.

### Open decisions and constraints

AD-006 establishes OIDC with a gateway session and introspected opaque access tokens. Exact compatible version pins, mapping/routing provider and other unselected providers and their costs, AI models/vector store/languages, emission factor dataset, production retention periods, operational assignment parameters and SLA, financial policies, reward funding and rules, moderation policy and deployment environment remain unresolved. Proposed defaults require confirmation before relevant implementation. Evaluate Razorpay Route for multi-vendor payments and settlements subject to account eligibility and feasibility verification. Live activation, commercial terms, settlement policies and production eligibility remain pending. Live settlement and refunds depend on merchant/provider eligibility and applicable law. Browser location and push require permissions and supported secure contexts. Local Identity API validation is recorded in [Identity](IDENTITY.md). No live Firebase export or production load test has been performed. No repository change is implied by this document.

### Change control

Record requirement ID, rationale, impact, approval and version for changes. Codex must implement only the assigned scope, report unresolved requirements, preserve security controls and provide test evidence. AGENTS.md is already in place as part of Phase 4. Phase 5 decisions AD-001 through AD-013 govern architecture. Changes require impact analysis, explicit owner approval and retained decision history. The owner accepted the reviewed Phase 6 and 7 design baseline under D1–D3 and A1–A3. Only MOD-01 implementation is authorized.

### Local verification references

See [EcoConnect acceptance evidence](COMMUNITY.md) for FR-10-01 through FR-10-07 and the verified attendance input to MOD-09. The release gates remain in effect.

See [Notifications acceptance evidence](NOTIFICATIONS.md) for FR-11-01 through FR-11-06. The owner authorized local scheduling and retry defaults for BR-14. External channel approvals remain open.
