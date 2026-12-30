# EcoTrack 2.0 · Functional traceability

See [final acceptance](FINAL_ACCEPTANCE.md) for fresh per-requirement and per-operation results, including missing positive paths.

The 68 SRS requirements below map to the primary contract and module evidence. Each module link describes its implementation and verification limits. The matrix combines earlier checkpoint evidence with the MOD-12 regression runs. It does not claim a fresh end-to-end test of every criterion. All production acceptance remains unverified.

**Local** means implemented with local test evidence. **Simulated** identifies a mock, synthetic input or simulated external effect. **Blocked** identifies a missing external validation or approval. For a requirement with multiple routes, the first listed contract is representative. See the [complete OpenAPI](../contracts/rest/openapi.json) for the rest.

See [media verification](MEDIA.md) for FR-01-05, FR-02-01–03, FR-04-02/04, FR-05-01, FR-07-02 and FR-10-01/04. The local probes used simulated storage and scanner services. Real provider validation remains open.

See [stabilization evidence](STABILIZATION.md) for the seven focused retests. The [acceptance matrix](SYSTEM_ACCEPTANCE.md) classifies each criterion by the verification method used.

## MOD-01 · [Identity and access](IDENTITY.md)

Local password, role, seller review and restriction workflows. Synthetic mail and uploads. Local ADMIN TOTP and recovery tested under FR-01-03 and FR-01-04. Production MFA, TLS and key custody remain open. See [security hardening](SECURITY_HARDENING.md).

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-01-01 | Register citizen with unique normalized email and secure password; verify email before protected actions. | Duplicate email is rejected; unverified account cannot perform protected actions. | `POST /api/v1/identity/registrations` | Local |
| FR-01-02 | Authenticate, logout, reset password using expiring single-use tokens and revoke applicable sessions. | Expired or reused token fails; revoked session cannot access protected APIs. | `DELETE /api/v1/identity/sessions/current` | Local · simulated effects · [retested](STABILIZATION.md) |
| FR-01-03 | Support multiple assigned roles and authorized dashboard switching. | Citizen with approved seller role can access both portals; unassigned role is denied. | `PUT /api/v1/identity/session/role`, `POST /api/v1/identity/session/admin-factor` | Local |
| FR-01-04 | Invite workers and securely provision administrators; prohibit public privileged-role registration. | Invitation is single-use and grants only authorized roles. | `POST /api/v1/identity/invitations` | Local · simulated effects |
| FR-01-05 | Accept seller applications and documents; allow authorized review, approval or rejection with reason. | Approval grants seller role once; rejection grants none. | `POST /api/v1/identity/seller-applications` | Local |
| FR-01-06 | Maintain profiles, addresses, account restrictions and granular permissions. | Unauthorized profile access is denied; restriction is enforced server-side. | `PATCH /api/v1/identity/accounts/{id}` | Local |

## MOD-02 · [Complaint intake](CIVIC.md)

Local ownership, evidence and SLA flows. Production evidence scanning and municipal integration open.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-02-01 | Submit title, description, category, location, priority request and evidence; generate unique reference. Categories include garbage, water leakage, road damage, street light, tree fall and other civic issues. | Valid submission persists once; invalid coordinates or category fail. | `POST /api/v1/civic/complaints` | Local |
| FR-02-02 | Allow citizens to view own complaints and timeline; allow authorized staff scoped access. | Other citizen cannot read private complaint details. | `GET /api/v1/civic/complaints` | Local |
| FR-02-03 | Maintain status history, evidence metadata, timestamps and administrative remarks. | Every successful transition records actor and time. | `GET /api/v1/civic/complaints/{id}/history` | Local |
| FR-02-04 | Support category-specific SLA, priority review, escalation and cancellation according to policy. | Overdue eligible complaint is escalated once per configured stage. | `POST /api/v1/civic/complaints/{id}/escalations` | Local |

## MOD-03 · [Worker assignment](CIVIC.md)

Local ranking and transactional capacity checks. Production geography, weights and workload scale open.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-03-01 | Match active available workers by specialization, service area, fresh location, distance and capacity. | Ineligible or stale-location worker is excluded from automatic matching. | `GET /api/v1/civic/complaints/{id}/candidates` | Local |
| FR-03-02 | Rank eligible workers by configurable distance/workload scoring with deterministic tie-break. | Identical inputs yield deterministic selection. | `GET /api/v1/civic/complaints/{id}/ranking` | Local |
| FR-03-03 | Reserve capacity and assign atomically; maintain assignment history. | Concurrent requests cannot exceed capacity or create two active assignments for one complaint. | `POST /api/v1/civic/complaints/{id}/assignments` | Local |
| FR-03-04 | When no eligible worker is available, register the complaint successfully, keep it in the unassigned complaint queue, and periodically retry automatic assignment using configured eligibility, specialization, availability, location and workload constraints. Allow authorized administrators to assign or reassign manually with a reason. Automatic search radius expansion requires explicit authorization. | An unsuccessful assignment attempt leaves the complaint queued. Retries neither lose nor duplicate the complaint or create duplicate assignments, and the search radius stays within its authorized bounds. | `GET /api/v1/civic/assignments/unassigned` | Local |

## MOD-04 · [Worker operations](CIVIC.md)

Local availability, disputes and verified closure. Synthetic coordinates and evidence.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-04-01 | Provide worker dashboard, availability and permission-based foreground location updates. | Offline or stale worker is excluded from automatic assignment. | `PUT /api/v1/civic/workers/me/availability` | Local |
| FR-04-02 | Allow assigned worker to start task and upload before/after evidence. | Unassigned worker cannot modify task; missing required evidence blocks resolution. | `POST /api/v1/civic/assignments/{id}/start` | Local |
| FR-04-03 | Submit resolution for citizen confirmation, dispute or eligible automatic closure. | Resolution submission alone does not issue closure reward. | `POST /api/v1/civic/assignments/{id}/resolutions` | Local · [retested](STABILIZATION.md) |
| FR-04-04 | Allow evidence-backed fake complaint flags and administrative review; support reopen, close or reassign. | Worker flag alone does not penalize citizen; review decision is audited. | `POST /api/v1/civic/assignments/{id}/flags` | Local |
| FR-04-05 | Display verified workload and performance metrics. | Reopened or disputed work is not falsely counted as verified closure. | `GET /api/v1/civic/workers/me/performance` | Local |

## MOD-05 · [Green Marketplace](MARKETPLACE.md)

Local commerce and authoritative order links. Synthetic catalog and inventory.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-05-01 | Allow approved sellers to create, edit, archive products, categories, images, prices and stock. | Seller cannot modify another seller product; negative price or stock fails. | `POST /api/v1/commerce/products` | Local |
| FR-05-02 | Provide searchable, filterable, paginated catalog and product detail pages. | Archived products cannot be purchased. | `GET /api/v1/commerce/products` | Local |
| FR-05-03 | Maintain persistent carts and wishlists; validate quantity and current availability. | Cart persists across sessions; checkout revalidates stock and price. | `PUT /api/v1/commerce/cart/{id}` | Local |
| FR-05-04 | Support discounts, offers, reviews, ratings and moderation. | Only eligible verified purchasers can review under configured policy. | `POST /api/v1/commerce/products/{id}/reviews` | Local |
| FR-05-05 | Provide seller catalog, inventory, low-stock alerts and sales analytics. | Seller sees only own business data. | `GET /api/v1/commerce/sellers/me/inventory` | Local |

## MOD-06 · [Orders and payments](ORDERS.md)

Local ledger, default mock and opt-in Test Mode adapter verified with simulated responses. Actual provider interoperability and production tax, commission and payouts blocked on external validation or approval.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-06-01 | Validate checkout server-side, calculate monetary totals, snapshot address and prices, and split parent order into seller orders and items. | Client-supplied total cannot override server total; seller subtotals reconcile. | `POST /api/v1/commerce/checkouts` | Local |
| FR-06-02 | Reserve inventory atomically with expiry and safe release. | Two buyers cannot reserve the last unit simultaneously. | `GET /api/v1/commerce/purchases/{id}/reservations` | Local |
| FR-06-03 | Use Razorpay as the approved primary payment provider and Razorpay Test Mode during development. Create Razorpay orders server-side and verify the signature, gateway order/payment IDs, amount, currency and payment state. Keep the integration loosely coupled to support future provider changes. | Forged or mismatched callback cannot confirm order. | `POST /api/v1/commerce/purchases/{id}/payments` | Simulated · external validation blocked |
| FR-06-04 | Verify webhook authenticity, deduplicate events and reconcile uncertain or late payments. | Duplicate webhook produces one business effect; late payment is reconciled without overselling. | `POST /api/v1/commerce/webhooks/razorpay` | Simulated · external validation blocked |
| FR-06-05 | Support seller-specific fulfillment, tracking, cancellation and return requests. | Unauthorized seller cannot fulfill another seller order. | `PATCH /api/v1/commerce/seller-orders/{id}` | Local |
| FR-06-06 | Support full and partial refunds, commission, seller settlement and financial audit records. | Refund total cannot exceed eligible captured amount; duplicate refund prevented. | `POST /api/v1/commerce/payments/{id}/refunds` | Local · simulated effects |
| FR-06-07 | Generate invoices and order/payment history with immutable financial snapshots. | Historical invoice does not change when product price changes. | `GET /api/v1/commerce/purchases/{id}/payments` | Local |

## MOD-07 · [EcoMate AI](ECOMATE.md)

[Synthetic adapter tests](ECOMATE.md) cover OpenAI, Gemini, multilingual embedding and private Qdrant protocols. Mocks remain the default. Real model safety, quality, billing and vector interoperability are unverified.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-07-01 | Provide environmental chatbot with conversation context and multilingual support. | User can continue a conversation; another user cannot access it. | `POST /api/v1/ecomate/conversations` | Simulated · external validation blocked |
| FR-07-02 | Classify text and images, including multiple waste items, into structured categories with uncertainty handling. | Invalid model output is rejected or safely handled; ambiguous item prompts clarification. | `POST /api/v1/ecomate/classifications` | Simulated · external validation blocked |
| FR-07-03 | Retrieve verified disposal guidance from versioned knowledge sources using RAG. | Hazardous guidance is grounded in curated sources; unavailable evidence is disclosed. | `GET /api/v1/ecomate/knowledge` | Local · simulated effects |
| FR-07-04 | Route requests through capability-aware provider adapters with fallback and bounded retries. | Unavailable provider triggers eligible fallback or clear safe error. | `POST /api/v1/ecomate/conversations/{id}/messages` | Simulated · external validation blocked |
| FR-07-05 | Maintain versioned prompts, usage/token/cost metrics, quotas and feedback. | Quota exhaustion prevents excess provider calls. | `GET /api/v1/ecomate/usage` | Local · simulated effects |
| FR-07-06 | Provide admin knowledge management, evaluation datasets and quality monitoring. | Only authorized staff can publish knowledge; evaluation results are recorded. | `POST /api/v1/ecomate/evaluations` | Local · simulated effects |

## MOD-08 · [Carbon management](CARBON.md)

Reproducible local estimates. Both regional catalogues are synthetic in this preview. No certified credits.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-08-01 | Record activity inputs for transport, electricity, cooking, food, shopping and waste with explicit units and periods. | Negative or incompatible inputs are rejected. | `POST /api/v1/carbon/activities` | Local |
| FR-08-02 | Calculate deterministic CO2e using versioned region-appropriate emission factors and source metadata. | Known fixture produces reproducible result with factor version. | `POST /api/v1/carbon/assessments` | Synthetic FR and IN fixtures |
| FR-08-03 | Persist assessments and activity history; provide category breakdown and comparable baseline trends. | Historical assessment remains reproducible after factor update. | `GET /api/v1/carbon/assessments` | Local · simulated effects |
| FR-08-04 | Support reduction goals, what-if scenarios and personalized recommendations. | Simulation does not overwrite actual assessment. | `POST /api/v1/carbon/simulations` | Local · simulated effects |
| FR-08-05 | Issue eligible rewards only under verified, deduplicated policy; distinguish estimates from certified savings. | Repeated assessment cannot bypass reward limits. | `GET /api/v1/carbon/assessments/{id}/eligibility` | Local · simulated effects |

## MOD-09 · [Gamification and rewards](REWARDS.md)

Local event accounting. Simulated points, funding and fulfillment. Production anti-fraud policy pending.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-09-01 | Maintain separate lifetime XP and redeemable points wallet with immutable ledger. | Balance reconciles with ledger; XP is not spendable currency. | `GET /api/v1/reward/wallet` | Local |
| FR-09-02 | Award points for eligible domain events under versioned policies and unique event references. | Repeated event cannot award twice. | `GET /api/v1/reward/wallet/entries` | Local |
| FR-09-03 | Support levels, badges, achievements, streaks, challenges and leaderboards. | Ranking and achievement eligibility are computed consistently; privacy preferences respected. | `GET /api/v1/reward/achievements` | Local |
| FR-09-04 | Provide reward catalog, inventory, coupons and server-authorized scratch reveal. | Client cannot select reward or claim twice. | `GET /api/v1/reward/rewards` | Local · simulated effects |
| FR-09-05 | Redeem, expire, reverse or adjust points atomically with audit trail. | Concurrent redemption cannot overdraw wallet. | `POST /api/v1/reward/redemptions` | Local · simulated effects |
| FR-09-06 | Support fraud review, funded reward fulfillment and administrative analytics. | Unfunded or unavailable reward cannot be redeemed. | `POST /api/v1/reward/fraud-reviews` | Local · simulated effects |

## MOD-10 · [EcoConnect Community](COMMUNITY.md)

Local community features and event delivery. Mock moderation, synthetic images and organizer controls.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-10-01 | Create, edit and archive posts with media, tags, mentions and permanent links. | Only owner or authorized moderator may modify content. | `POST /api/v1/community/posts` | Local |
| FR-10-02 | Support reactions, nested comments, bookmarks and following with pagination. | Duplicate reaction is prevented; pagination is stable. | `POST /api/v1/community/posts/{id}/replies` | Local · [retested](STABILIZATION.md) |
| FR-10-03 | Provide latest, trending, following and relevant regional feeds with privacy safeguards. | Exact residential location is not exposed in regional feeds. | `GET /api/v1/community/feed` | Local |
| FR-10-04 | Support public/private groups, memberships and moderator permissions. | Non-member cannot read private group content. | `POST /api/v1/community/groups` | Local |
| FR-10-05 | Manage campaigns, events, registration and verified participation. | Unverified participation does not trigger rewards. | `POST /api/v1/community/campaigns` | Local |
| FR-10-06 | Publish sourced awareness articles with drafts, versions and scheduling. | Only authorized publisher can publish. | `POST /api/v1/community/articles` | Local |
| FR-10-07 | Support reporting, AI-assisted moderation, human decisions and appeals. | AI flag alone does not impose irreversible sanctions. | `POST /api/v1/community/reports` | Local · simulated effects |

## MOD-11 · [Notifications](NOTIFICATIONS.md)

Local inbox, SSE and delivery jobs. SMTP and Web Push adapters tested locally with simulated providers. Live interoperability requires authorization.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-11-01 | Consume business events into persistent recipient inbox with deduplication. | Duplicate event does not create duplicate recipient notification. | `GET /api/v1/notification/notifications` | Local · [retested](STABILIZATION.md) |
| FR-11-02 | Provide real-time in-app updates, read/unread, pagination and recipient-scoped deletion. | User cannot modify another user notification. | `PATCH /api/v1/notification/notifications/{id}` | Local |
| FR-11-03 | Support email and permission-based browser push; optional SMS subject to provider approval. | Denied push permission does not block in-app inbox. | `POST /api/v1/notification/subscriptions` | Local adapters and Chromium worker · [provider verification pending](NOTIFICATIONS.md) |
| FR-11-04 | Manage versioned multilingual templates, channel preferences, quiet hours and scheduled reminders. | Optional messages respect preferences; mandatory security messages follow documented exceptions. | `PUT /api/v1/notification/preferences` | Local |
| FR-11-05 | Track delivery attempts, bounded retries and terminal failures; distinguish provider acceptance from read status. | Transient failure retries; exhausted retry is visible to authorized staff. | `GET /api/v1/notification/deliveries` | Local · simulated effects |
| FR-11-06 | Support authorized broadcasts and delivery analytics. | Broadcast audience and actor are audited. | `POST /api/v1/notification/broadcasts` | Local · simulated effects |

## MOD-12 · [Administration and analytics](ADMINISTRATION.md)

Local scoped operations, aggregate projections and CSV. Synthetic data only. Production policy approval, retention, recovery and scale testing pending.

| ID | Functional scope | Acceptance criterion | Primary API | Status |
|---|---|---|---|---|
| FR-12-01 | Provide permission-scoped admin portal for users, workers, sellers and account restrictions. | Operations admin cannot perform finance action without permission. | `POST /api/v1/identity/accounts/{id}/restrictions` | Local |
| FR-12-02 | Manage complaints, assignments, disputes, SLA policies and escalation. | Manual override requires reason and audit entry. | `POST /api/v1/civic/disputes/{id}/decisions` | Local · [retested](STABILIZATION.md) |
| FR-12-03 | Provide geographic hotspots, complaint trends and verified worker performance. | Metrics use explicit status definitions and date ranges. | `GET /api/v1/admin-analytics/analytics/hotspots` | Local |
| FR-12-04 | Manage marketplace, financial reconciliation, refunds, settlements and commissions. | Financial changes require applicable permission and audit. | `GET /api/v1/commerce/reconciliation` | Local · simulated effects |
| FR-12-05 | Manage AI knowledge, rewards, community moderation and notification campaigns. | Each administrative operation checks its own permission. | `POST /api/v1/ecomate/knowledge` | Local · owner APIs with simulated providers · [retested](STABILIZATION.md) |
| FR-12-06 | Maintain versioned validated configuration and append-oriented audit history. | Configuration change records actor, reason and previous/new values without secrets. | `PUT /api/v1/identity/configuration/{id}` | Local |
| FR-12-07 | Generate permission-scoped reports and exports with filters. | Export totals match source query; private fields are excluded unless authorized. | `POST /api/v1/admin-analytics/exports` | Local |
