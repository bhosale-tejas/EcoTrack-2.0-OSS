# Phase 7 · REST and event contracts

Approved A1–A3 in [Decisions](DECISIONS.md). The [OpenAPI document](../contracts/rest/openapi.json) defines requests and responses. MOD-01 through MOD-12 are authorized for local implementation. The unversioned foundation probe is isolated from this proposal.

## Gateway rules

Use HTTPS and allowlisted /api/v1/{domain} routes. Route the first segment to the listed owner. Use plural resource names and opaque IDs. Route MOD-12 commands to domain owners. Configuration paths repeat for each owner. Issue a UUID X-Correlation-ID at ingress and propagate it to calls, responses, logs and events. Strip browser credentials on provider routes.

Public means no prior session, with throttling and anti-abuse controls. Use GET `/oauth2/authorization/eco` for Spring OIDC login and GET `/login/oauth2/code/eco` for the framework callback. PKCE stays at the BFF. Set a Secure HttpOnly SameSite session cookie. Require CSRF protection on cookie writes. User means any verified unrestricted role. Named roles also require the operation permission, current resource scope and ownership or explicit delegation. Admin is separately permissioned per operation. Require assigned worker, seller partition, participant verifier or group manager as applicable. Recheck opaque tokens and restrictions in each service. Service calls use audience-bound client credentials with matching operation scopes and original actor context.

## Common semantics

Reject unknown input and apply the linked SRS acceptance criteria, business rules and current state transition checks. Money uses INR decimal strings. Server computes all authoritative amounts. Redact sensitive fields. Collection items are authorized resource summaries. Use stable creation time and ID order, opaque cursors and allowlisted exact filters. Unsupported sort/filter returns 400. Idempotency-Key binds principal, route and body digest. Persist and replay the first result, return 409 for changed input. Never retry ambiguous financial effects without reconciliation.

All failures return JSON with code, safe message and correlationId. Use 400 malformed, 401 unauthenticated, 403 forbidden, 404 missing or concealed, 409 conflict, 413 size limit, 422 policy failure, 429 throttled and 503 unavailable. No stack traces. Return 200 on completed operations and 202 for durable asynchronous acceptance.

## Special transports

- Files use multipart form data. Check size, magic bytes, owner and purpose, quarantine until scanned and return only a private reference. Reject disallowed media with 415. No arbitrary public URLs. See [media limits](MEDIA.md) for HTTP 429 quotas, 503 scanner and storage failures and live access checks.
- Commerce returns the optional public testKeyId only for Test Mode payment creation. Pending or unverifiable provider operations return 503. See [order recovery](ORDERS.md) before retrying.
- Razorpay sends raw JSON with event and payload. Verify X-Razorpay-Signature against original bytes before processing, deduplicate X-Razorpay-Event-Id and reconcile order, amount, currency and capture. Acknowledge durable receipt only. Invalid signature gets 401.
- Notification stream uses authenticated text/event-stream with id equal to notification UUID, event notification.v1 and JSON data containing notificationId and UTC createdAt. Resume via Last-Event-ID in recipient scope. Refresh inbox after gaps. Recheck revocation and disconnect on loss of access.

## Operation index

| SRS | Owner | Method and path | Role | Purpose and validation basis |
|---|---|---|---|---|
| FR-01-01 | identity | `POST /api/v1/identity/registrations` | public | Register citizen with unique normalized email and secure password; verify email before protected actions. |
| FR-01-03 | identity | `PUT /api/v1/identity/session/role` | user | Switch assigned non-administrator roles. |
| FR-01-03 | identity | `POST /api/v1/identity/session/admin-factor` | assigned administrator | CSRF-protected enrollment, verification and recovery. Never log or replay secret responses. |
| FR-01-04 | identity | `POST /api/v1/identity/invitations` | admin | Invite workers and securely provision administrators; prohibit public privileged-role registration. |
| FR-01-05 | identity | `POST /api/v1/identity/seller-applications` | citizen | Accept seller applications and documents; allow authorized review, approval or rejection with reason. |
| FR-01-06 | identity | `PATCH /api/v1/identity/accounts/{id}` | user | Maintain profiles, addresses, account restrictions and granular permissions. |
| FR-02-01 | civic | `POST /api/v1/civic/complaints` | citizen | Submit title, description, category, location, priority request and evidence; generate unique reference. Categories include garbage, water leakage, road damage, street light, tree fall and other civic issues. |
| FR-02-02 | civic | `GET /api/v1/civic/complaints` | user | Allow citizens to view own complaints and timeline; allow authorized staff scoped access. |
| FR-02-03 | civic | `GET /api/v1/civic/complaints/{id}/history` | user | Maintain status history, evidence metadata, timestamps and administrative remarks. |
| FR-02-04 | civic | `POST /api/v1/civic/complaints/{id}/remarks` | admin | Require civic.review and reason. Optional effective priority. |
| FR-02-04 | civic | `POST /api/v1/civic/complaints/{id}/escalations` | admin | Support category-specific SLA, priority review, escalation and cancellation according to policy. |
| FR-03-01 | civic | `GET /api/v1/civic/complaints/{id}/candidates` | admin | Match active available workers by specialization, service area, fresh location, distance and capacity. |
| FR-03-02 | civic | `GET /api/v1/civic/complaints/{id}/ranking` | admin | Rank eligible workers by configurable distance/workload scoring with deterministic tie-break. |
| FR-03-03 | civic | `POST /api/v1/civic/complaints/{id}/assignments` | admin | Reserve capacity and assign atomically; maintain assignment history. |
| FR-03-04 | civic | `GET /api/v1/civic/assignments/unassigned` | admin | When no eligible worker is available, register the complaint successfully, keep it in the unassigned complaint queue, and periodically retry automatic assignment using configured eligibility, specialization, availability, location and workload constraints. Allow authorized administrators to assign or reassign manually with a reason. Automatic search radius expansion requires explicit authorization. |
| FR-04-01 | civic | `PUT /api/v1/civic/workers/me/availability` | worker | Provide worker dashboard, availability and permission-based foreground location updates. |
| FR-04-02 | civic | `POST /api/v1/civic/assignments/{id}/start` | worker | Allow assigned worker to start task and upload before/after evidence. |
| FR-04-03 | civic | `POST /api/v1/civic/assignments/{id}/resolutions` | worker | Submit resolution for citizen confirmation, dispute or eligible automatic closure. |
| FR-04-04 | civic | `POST /api/v1/civic/assignments/{id}/flags` | worker | Allow evidence-backed fake complaint flags and administrative review; support reopen, close or reassign. |
| FR-04-05 | civic | `GET /api/v1/civic/workers/me/performance` | worker | Display verified workload and performance metrics. |
| FR-05-01 | commerce | `POST /api/v1/commerce/products` | seller | Allow approved sellers to create, edit, archive products, categories, images, prices and stock. |
| FR-05-02 | commerce | `GET /api/v1/commerce/products` | citizen | Provide searchable, filterable, paginated catalog and product detail pages. |
| FR-05-03 | commerce | `PUT /api/v1/commerce/cart/{id}` | citizen | Maintain persistent carts and wishlists; validate quantity and current availability. |
| FR-05-04 | commerce | `POST /api/v1/commerce/products/{id}/reviews` | citizen | Support discounts, offers, reviews, ratings and moderation. |
| FR-05-05 | commerce | `GET /api/v1/commerce/sellers/me/inventory` | seller | Provide seller catalog, inventory, low-stock alerts and sales analytics. |
| FR-06-01 | commerce | `POST /api/v1/commerce/checkouts` | citizen | Validate checkout server-side, calculate monetary totals, snapshot address and prices, and split parent order into seller orders and items. |
| FR-06-02 | commerce | `GET /api/v1/commerce/purchases/{id}/reservations` | citizen | Reserve inventory atomically with expiry and safe release. |
| FR-06-03 | commerce | `POST /api/v1/commerce/purchases/{id}/payments` | citizen | Use Razorpay as the approved primary payment provider and Razorpay Test Mode during development. Create Razorpay orders server-side and verify the signature, gateway order/payment IDs, amount, currency and payment state. Keep the integration loosely coupled to support future provider changes. |
| FR-06-04 | commerce | `POST /api/v1/commerce/webhooks/razorpay` | provider | Verify webhook authenticity, deduplicate events and reconcile uncertain or late payments. |
| FR-06-05 | commerce | `PATCH /api/v1/commerce/seller-orders/{id}` | seller | Support seller-specific fulfillment, tracking, cancellation and return requests. |
| FR-06-06 | commerce | `POST /api/v1/commerce/payments/{id}/refunds` | admin | Support full and partial refunds, commission, seller settlement and financial audit records. |
| FR-06-07 | commerce | `GET /api/v1/commerce/purchases/{id}/invoices` | citizen | Generate invoices and order/payment history with immutable financial snapshots. |
| FR-07-01 | ecomate | `POST /api/v1/ecomate/conversations` | citizen | Provide environmental chatbot with conversation context and multilingual support. |
| FR-07-02 | ecomate | `POST /api/v1/ecomate/classifications` | citizen | Classify text and images, including multiple waste items, into structured categories with uncertainty handling. |
| FR-07-03 | ecomate | `GET /api/v1/ecomate/knowledge` | citizen | Retrieve verified disposal guidance from versioned knowledge sources using RAG. |
| FR-07-04 | ecomate | `POST /api/v1/ecomate/conversations/{id}/messages` | citizen | Route requests through capability-aware provider adapters with fallback and bounded retries. |
| FR-07-05 | ecomate | `GET /api/v1/ecomate/usage` | user | Maintain versioned prompts, usage/token/cost metrics, quotas and feedback. |
| FR-07-06 | ecomate | `POST /api/v1/ecomate/evaluations` | admin | Provide admin knowledge management, evaluation datasets and quality monitoring. |
| FR-08-01 | carbon | `POST /api/v1/carbon/activities` | citizen | Record activity inputs for transport, electricity, cooking, food, shopping and waste with explicit units and periods. |
| FR-08-02 | carbon | `POST /api/v1/carbon/assessments` | citizen | Calculate deterministic CO2e using versioned region-appropriate emission factors and source metadata. |
| FR-08-03 | carbon | `GET /api/v1/carbon/assessments` | citizen | Persist assessments and activity history; provide category breakdown and comparable baseline trends. |
| FR-08-04 | carbon | `POST /api/v1/carbon/simulations` | citizen | Support reduction goals, what-if scenarios and personalized recommendations. |
| FR-08-05 | carbon | `GET /api/v1/carbon/assessments/{id}/eligibility` | citizen | Issue eligible rewards only under verified, deduplicated policy; distinguish estimates from certified savings. |
| FR-09-01 | reward | `GET /api/v1/reward/wallet` | citizen | Maintain separate lifetime XP and redeemable points wallet with immutable ledger. |
| FR-09-02 | reward | `GET /api/v1/reward/wallet/entries` | citizen | Award points for eligible domain events under versioned policies and unique event references. |
| FR-09-03 | reward | `GET /api/v1/reward/achievements` | citizen | Support levels, badges, achievements, streaks, challenges and leaderboards. |
| FR-09-04 | reward | `GET /api/v1/reward/rewards` | citizen | Provide reward catalog, inventory, coupons and server-authorized scratch reveal. |
| FR-09-05 | reward | `POST /api/v1/reward/redemptions` | citizen | Redeem, expire, reverse or adjust points atomically with audit trail. |
| FR-09-06 | reward | `POST /api/v1/reward/fraud-reviews` | admin | Support fraud review, funded reward fulfillment and administrative analytics. |
| FR-10-01 | community | `POST /api/v1/community/posts` | citizen | Create, edit and archive posts with media, tags, mentions and permanent links. |
| FR-10-02 | community | `POST /api/v1/community/posts/{id}/replies` | citizen | Support reactions, nested comments, bookmarks and following with pagination. |
| FR-10-03 | community | `GET /api/v1/community/feed` | citizen | Provide latest, trending, following and relevant regional feeds with privacy safeguards. |
| FR-10-04 | community | `POST /api/v1/community/groups` | citizen | Support public/private groups, memberships and moderator permissions. |
| FR-10-05 | community | `POST /api/v1/community/campaigns` | citizen | Manage campaigns, events, registration and verified participation. |
| FR-10-06 | community | `POST /api/v1/community/articles` | admin | Publish sourced awareness articles with drafts, versions and scheduling. |
| FR-10-07 | community | `POST /api/v1/community/reports` | citizen | Support reporting, AI-assisted moderation, human decisions and appeals. |
| FR-11-01 | notification | `GET /api/v1/notification/notifications` | user | Consume business events into persistent recipient inbox with deduplication. |
| FR-11-02 | notification | `PATCH /api/v1/notification/notifications/{id}` | user | Provide real-time in-app updates, read/unread, pagination and recipient-scoped deletion. |
| FR-11-03 | notification | `POST /api/v1/notification/subscriptions` | user | Support email and permission-based browser push; optional SMS subject to provider approval. |
| FR-11-04 | notification | `PUT /api/v1/notification/preferences` | user | Manage versioned multilingual templates, channel preferences, quiet hours and scheduled reminders. |
| FR-11-05 | notification | `GET /api/v1/notification/deliveries` | admin | Track delivery attempts, bounded retries and terminal failures; distinguish provider acceptance from read status. |
| FR-11-06 | notification | `POST /api/v1/notification/broadcasts` | admin | Support authorized broadcasts and delivery analytics. |
| FR-12-01 | identity | `POST /api/v1/identity/accounts/{id}/restrictions` | admin | Provide permission-scoped admin portal for users, workers, sellers and account restrictions. |
| FR-12-02 | civic | `POST /api/v1/civic/disputes/{id}/decisions` | admin | Manage complaints, assignments, disputes, SLA policies and escalation. |
| FR-12-03 | admin-analytics | `GET /api/v1/admin-analytics/analytics/hotspots` | admin | Provide geographic hotspots, complaint trends and verified worker performance. |
| FR-12-04 | commerce | `GET /api/v1/commerce/reconciliation` | admin | Manage marketplace, financial reconciliation, refunds, settlements and commissions. |
| FR-12-05 | ecomate | `POST /api/v1/ecomate/knowledge` | admin | Manage AI knowledge, rewards, community moderation and notification campaigns. |
| FR-12-06 | identity | `PUT /api/v1/identity/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-06 | civic | `PUT /api/v1/civic/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-06 | commerce | `PUT /api/v1/commerce/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-06 | ecomate | `PUT /api/v1/ecomate/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-06 | carbon | `PUT /api/v1/carbon/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-06 | reward | `PUT /api/v1/reward/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-06 | community | `PUT /api/v1/community/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-06 | notification | `PUT /api/v1/notification/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-06 | admin-analytics | `PUT /api/v1/admin-analytics/configuration/{id}` | admin | Maintain versioned validated configuration and append-oriented audit history. |
| FR-12-07 | admin-analytics | `POST /api/v1/admin-analytics/exports` | admin | Generate permission-scoped reports and exports with filters. |
| FR-01-01 | identity | `POST /api/v1/identity/verifications` | public | Register citizen with unique normalized email and secure password; verify email before protected actions. |
| FR-01-02 | identity | `DELETE /api/v1/identity/sessions/current` | user | Authenticate, logout, reset password using expiring single-use tokens and revoke applicable sessions. |
| FR-01-02 | identity | `POST /api/v1/identity/password-resets` | public | Authenticate, logout, reset password using expiring single-use tokens and revoke applicable sessions. |
| FR-01-02 | identity | `POST /api/v1/identity/password-resets/confirm` | public | Authenticate, logout, reset password using expiring single-use tokens and revoke applicable sessions. |
| FR-01-04 | identity | `POST /api/v1/identity/invitations/accept` | public | Invite workers and securely provision administrators; prohibit public privileged-role registration. |
| FR-01-04 | identity | `POST /api/v1/identity/administrators` | admin | Invite workers and securely provision administrators; prohibit public privileged-role registration. |
| FR-01-05 | identity | `POST /api/v1/identity/seller-applications/{id}/decisions` | admin | Accept seller applications and documents; allow authorized review, approval or rejection with reason. |
| FR-01-06 | identity | `GET /api/v1/identity/accounts/me` | user | Maintain profiles, addresses, account restrictions and granular permissions. |
| FR-01-06 | identity | `POST /api/v1/identity/accounts/me/addresses` | user | Maintain profiles, addresses, account restrictions and granular permissions. |
| FR-01-06 | identity | `PUT /api/v1/identity/accounts/{id}/permissions` | admin | Maintain profiles, addresses, account restrictions and granular permissions. |
| FR-02-02 | civic | `GET /api/v1/civic/complaints/{id}` | user | Allow citizens to view own complaints and timeline; allow authorized staff scoped access. |
| FR-02-04 | civic | `POST /api/v1/civic/complaints/{id}/cancellations` | citizen | Support category-specific SLA, priority review, escalation and cancellation according to policy. |
| FR-02-04 | civic | `PUT /api/v1/civic/sla/{id}` | admin | Support category-specific SLA, priority review, escalation and cancellation according to policy. |
| FR-03-04 | civic | `POST /api/v1/civic/assignments/{id}/reassignments` | admin | When no eligible worker is available, register the complaint successfully, keep it in the unassigned complaint queue, and periodically retry automatic assignment using configured eligibility, specialization, availability, location and workload constraints. Allow authorized administrators to assign or reassign manually with a reason. Automatic search radius expansion requires explicit authorization. |
| FR-04-03 | civic | `POST /api/v1/civic/resolutions/{id}/reviews` | citizen | Submit resolution for citizen confirmation, dispute or eligible automatic closure. |
| FR-04-04 | civic | `POST /api/v1/civic/flags/{id}/reviews` | admin | Allow evidence-backed fake complaint flags and administrative review; support reopen, close or reassign. |
| FR-05-01 | commerce | `PATCH /api/v1/commerce/products/{id}` | seller | Allow approved sellers to create, edit, archive products, categories, images, prices and stock. |
| FR-05-01 | commerce | `DELETE /api/v1/commerce/products/{id}` | seller | Allow approved sellers to create, edit, archive products, categories, images, prices and stock. |
| FR-05-01 | commerce | `POST /api/v1/commerce/categories` | seller | Allow approved sellers to create, edit, archive products, categories, images, prices and stock. |
| FR-05-02 | commerce | `GET /api/v1/commerce/products/{id}` | citizen | Provide searchable, filterable, paginated catalog and product detail pages. |
| FR-05-03 | commerce | `GET /api/v1/commerce/cart` | citizen | Maintain persistent carts and wishlists; validate quantity and current availability. |
| FR-05-03 | commerce | `DELETE /api/v1/commerce/cart/{id}` | citizen | Maintain persistent carts and wishlists; validate quantity and current availability. |
| FR-05-03 | commerce | `PUT /api/v1/commerce/wishlist/{id}` | citizen | Maintain persistent carts and wishlists; validate quantity and current availability. |
| FR-05-03 | commerce | `GET /api/v1/commerce/wishlist` | citizen | Maintain persistent carts and wishlists; validate quantity and current availability. |
| FR-05-04 | commerce | `POST /api/v1/commerce/offers` | seller | Support discounts, offers, reviews, ratings and moderation. |
| FR-05-04 | commerce | `PATCH /api/v1/commerce/reviews/{id}` | admin | Support discounts, offers, reviews, ratings and moderation. |
| FR-05-05 | commerce | `GET /api/v1/commerce/sellers/me/sales` | seller | Provide seller catalog, inventory, low-stock alerts and sales analytics. |
| FR-06-03 | commerce | `POST /api/v1/commerce/payments/{id}/verification` | citizen | Use Razorpay as the approved primary payment provider and Razorpay Test Mode during development. Create Razorpay orders server-side and verify the signature, gateway order/payment IDs, amount, currency and payment state. Keep the integration loosely coupled to support future provider changes. |
| FR-06-04 | commerce | `POST /api/v1/commerce/payments/{id}/reconciliation` | admin | Verify webhook authenticity, deduplicate events and reconcile uncertain or late payments. |
| FR-06-05 | commerce | `GET /api/v1/commerce/purchases` | citizen | Support seller-specific fulfillment, tracking, cancellation and return requests. |
| FR-06-05 | commerce | `POST /api/v1/commerce/seller-orders/{id}/returns` | citizen | Support seller-specific fulfillment, tracking, cancellation and return requests. |
| FR-06-05 | commerce | `POST /api/v1/commerce/seller-orders/{id}/cancellations` | citizen | Support seller-specific fulfillment, tracking, cancellation and return requests. |
| FR-06-06 | commerce | `POST /api/v1/commerce/settlements` | admin | Support full and partial refunds, commission, seller settlement and financial audit records. |
| FR-06-07 | commerce | `GET /api/v1/commerce/purchases/{id}/payments` | citizen | Generate invoices and order/payment history with immutable financial snapshots. |
| FR-07-01 | ecomate | `GET /api/v1/ecomate/conversations/{id}/messages` | citizen | Provide environmental chatbot with conversation context and multilingual support. |
| FR-07-05 | ecomate | `POST /api/v1/ecomate/messages/{id}/feedback` | citizen | Maintain versioned prompts, usage/token/cost metrics, quotas and feedback. |
| FR-07-05 | ecomate | `POST /api/v1/ecomate/prompts` | admin | Maintain versioned prompts, usage/token/cost metrics, quotas and feedback. |
| FR-08-04 | carbon | `POST /api/v1/carbon/goals` | citizen | Support reduction goals, what-if scenarios and personalized recommendations. |
| FR-08-04 | carbon | `GET /api/v1/carbon/assessments/{id}/recommendations` | citizen | Support reduction goals, what-if scenarios and personalized recommendations. |
| FR-09-03 | reward | `GET /api/v1/reward/leaderboard` | citizen | Support levels, badges, achievements, streaks, challenges and leaderboards. |
| FR-09-04 | reward | `POST /api/v1/reward/coupons/{id}/reveal` | citizen | Provide reward catalog, inventory, coupons and server-authorized scratch reveal. |
| FR-09-05 | reward | `POST /api/v1/reward/wallet/adjustments` | admin | Redeem, expire, reverse or adjust points atomically with audit trail. |
| FR-09-06 | reward | `POST /api/v1/reward/redemptions/{id}/fulfillment` | admin | Support fraud review, funded reward fulfillment and administrative analytics. |
| FR-10-01 | community | `PATCH /api/v1/community/posts/{id}` | citizen | Create, edit and archive posts with media, tags, mentions and permanent links. |
| FR-10-01 | community | `DELETE /api/v1/community/posts/{id}` | citizen | Create, edit and archive posts with media, tags, mentions and permanent links. |
| FR-10-02 | community | `PUT /api/v1/community/posts/{id}/reactions` | citizen | Support reactions, nested comments, bookmarks and following with pagination. |
| FR-10-02 | community | `PUT /api/v1/community/posts/{id}/bookmark` | citizen | Support reactions, nested comments, bookmarks and following with pagination. |
| FR-10-02 | community | `PUT /api/v1/community/follows/{id}` | citizen | Support reactions, nested comments, bookmarks and following with pagination. |
| FR-10-04 | community | `POST /api/v1/community/groups/{id}/members` | citizen | Support public/private groups, memberships and moderator permissions. |
| FR-10-05 | community | `POST /api/v1/community/campaigns/{id}/registration` | citizen | Manage campaigns, events, registration and verified participation. |
| FR-10-05 | community | `POST /api/v1/community/participants/{id}/verification` | citizen | Manage campaigns, events, registration and verified participation. |
| FR-10-07 | community | `POST /api/v1/community/reports/{id}/decisions` | admin | Support reporting, AI-assisted moderation, human decisions and appeals. |
| FR-10-07 | community | `POST /api/v1/community/reports/{id}/appeals` | citizen | Support reporting, AI-assisted moderation, human decisions and appeals. |
| FR-11-02 | notification | `DELETE /api/v1/notification/notifications/{id}` | user | Provide real-time in-app updates, read/unread, pagination and recipient-scoped deletion. |
| FR-11-02 | notification | `GET /api/v1/notification/stream` | user | Provide real-time in-app updates, read/unread, pagination and recipient-scoped deletion. |
| FR-11-04 | notification | `POST /api/v1/notification/templates` | admin | Manage versioned multilingual templates, channel preferences, quiet hours and scheduled reminders. |
| FR-11-04 | notification | `POST /api/v1/notification/reminders` | user | Manage versioned multilingual templates, channel preferences, quiet hours and scheduled reminders. |
| FR-12-03 | admin-analytics | `GET /api/v1/admin-analytics/analytics/performance` | admin | Provide geographic hotspots, complaint trends and verified worker performance. |
| FR-12-07 | admin-analytics | `GET /api/v1/admin-analytics/exports/{id}` | admin | Generate permission-scoped reports and exports with filters. |
| FR-01-05 | identity | `GET /api/v1/identity/seller-applications/{id}/document` | seller.review | Pending, non-self application only. Optional page 1–25. Scanned PNG only. |
| FR-02-02 | civic | `GET /api/v1/civic/complaints/{id}/evidence/{fileId}` | complaint reader | Evidence must belong to this complaint. Scanned PNG only. |
| FR-01-05 | identity | `POST /api/v1/identity/files` | citizen | Validate and quarantine the upload. Return fileId with HTTP 202. |
| FR-01-05 | identity | `GET /api/v1/identity/seller-applications` | admin | Require seller.review. List pending applications in UUID order, after optional cursor, with limit 1–100 and default 20. |
| FR-02-01 | civic | `POST /api/v1/civic/files` | user | Submit title, description, category, location, priority request and evidence; generate unique reference. Categories include garbage, water leakage, road damage, street light, tree fall and other civic issues. |
| FR-05-01 | commerce | `POST /api/v1/commerce/files` | user | Allow approved sellers to create, edit, archive products, categories, images, prices and stock. |
| FR-07-02 | ecomate | `POST /api/v1/ecomate/files` | user | Classify text and images, including multiple waste items, into structured categories with uncertainty handling. |
| FR-10-01 | community | `POST /api/v1/community/files` | user | Create, edit and archive posts with media, tags, mentions and permanent links. |

## RabbitMQ event catalog

All fields required. Publish after commit through confirmed outbox. JSON envelope has eventId UUID, type exact routing key below, occurredAt UTC RFC3339, correlationId UUID, aggregateId UUID, sequence positive integer and data object defined below. Fields ending Id are UUIDs. Money is an INR decimal string. Use per-consumer durable queues, deduplicate by consumer and eventId plus business key and ack only after inbox commit. Reconcile sequence gaps with the owner. Back off transient retries, dead-letter exhausted or invalid messages and audit authorized replay with original IDs. Add compatible optional fields only, version breaking changes and overlap readers during rollout.

| Routing key | Publisher | Consumers and action | Required data |
|---|---|---|---|
| Identity.RoleGranted.v1 | Identity | Notifications alerts user, Analytics counts grants | accountId, role enum CITIZEN/WORKER/SELLER/ADMIN |
| Identity.Restricted.v1 | Identity | Gateway terminates sessions, Notifications alerts user | accountId, restrictionId |
| Complaint.Submitted.v1 | Civic | Civic schedules matching, Notifications confirms, Analytics counts submissions | complaintId, citizenId, optional region (coarse grid cell) |
| Complaint.Assigned.v1 | Civic | Notifications alerts parties, Analytics counts workload | complaintId, workerId, citizenId, assignmentId |
| Complaint.Reassigned.v1 | Civic | Replace the previous assignment | complaintId, citizenId, workerId, assignmentId |
| Complaint.ResolutionSubmitted.v1 | Civic | Request citizen verification | complaintId, citizenId, assignmentId, resolutionId |
| Complaint.Disputed.v1 | Civic | Route for administrative review | complaintId, resolutionId, reviewId |
| Complaint.Escalated.v1 | Civic | Warn at stage 1 or escalate at stage 2 | complaintId, escalationId, stage integer |
| Complaint.VerifiedClosed.v1 | Civic | Rewards checks policy, Analytics updates totals | complaintId, citizenId, resolutionId, optional workerId for attribution |
| Order.Confirmed.v1 | Commerce | Notifications scopes buyer and seller notices | purchaseId, buyerId, sellerOrderIds UUID array, sellerIds UUID array in matching order for new events |
| Payment.Verified.v1 | Commerce | Analytics records captured amount | paymentId, purchaseId, amount decimal string, currency literal INR |
| Carbon.AssessmentEligible.v1 | Carbon | Rewards checks caps | assessmentId, citizenId, policyVersion integer |
| Campaign.ParticipationVerified.v1 | Community | Rewards validates participation | participantId, campaignId, citizenId |
| Reward.Redeemed.v1 | Reward | Notifications issues receipt, Analytics counts fulfillment | redemptionId, citizenId, rewardId |

## Conditional validation

Apply category evidence policy to submissions. Refuse an empty required evidence list. Location collection stops when a worker becomes unavailable. Require an authorized group manager for membership grants and an independent campaign verifier for attendance. Citizen resolution confirmation requires ownership. Disputes require reasons. Audit financial and points corrections against a versioned policy. Never accept a caller-selected payment outcome or reward. Collection filter fields are limited to visible summary fields, with stable server-side ID tie-breaking and rejection of private fields.

The separate local development probe is GET /api/foundation/ping. It returns only service and correlationId, has no database effects and provides no evidence of authentication. It is outside the proposed versioned business surface.

### Local Identity exceptions

Use GET /api/csrf through the BFF for the CSRF token and header name. The current gateway uses ECO_SESSION. Registration returns a uniform accepted acknowledgement. Login and callback are Spring protocol routes outside the domain API. The local Identity service returns 400 for malformed upload content and 413 for size limits. Some security-filter failures have status only. The standard error envelope remains the target for those responses. Idempotent replay applies to transactional commands. Sensitive credential fields are excluded from stored request fingerprints. See [Identity verification](IDENTITY.md).

### Local Civic bindings

The 22 original Civic routes plus POST /api/v1/civic/complaints/{id}/remarks use the [OpenAPI schemas](../contracts/rest/openapi.json). Citizen and worker permissions derive from the live active role and object relationship. Admin reads require civic.read, candidate and assignment operations civic.assign, priority, escalation and case decisions civic.review, and worker profile or SLA updates civic.policy. Reassigning a review also requires civic.review. Administrators should receive read access to use the dashboard. Uploads accept citizens and workers only.

PUT configuration/{id} takes the worker account UUID, next revision starting at 1, reason and settings with area and skills. PUT sla/{id} takes a fresh policy UUID for each revision, category, priority, duration in seconds and reason. Registration and priority changes use the latest applicable revision. Existing deadlines otherwise remain fixed. List filter is an exact uppercase status, sort is created, newest complaints first. History is chronological. Performance returns active and verified counters. Decide reviews with REOPEN or CLOSE, or use the reassignment endpoint. Confirmation returns the resolution UUID as the review receipt. The UI and service use synthetic information only.

Internal Identity GET /api/internal/actor resolves the presented opaque user token to id, role and permissions. GET /api/internal/workers/{id} accepts the dedicated civic-reader client with identity.worker scope and returns a Boolean. Neither is routed by the BFF. Consumer names in the event catalog describe future integrations. Current Civic scheduling polls durable rows and needs no inbound queue.

### Local Marketplace bindings

[MOD-05](MARKETPLACE.md) uses /api/v1/commerce. The OpenAPI file covers the original 17 operations and the following nine supporting operations. Only approved sellers can upload product images. Require market.moderate for review decisions and queue access. Use the existing Idempotency-Key and CSRF headers on writes.

| Requirement | Method and suffix | Authorization |
|---|---|---|
| FR-05-01 | GET /categories | Seller-owned or citizen-visible |
| FR-05-01 | PATCH and DELETE /categories/{id} | Owning seller |
| FR-05-01 | GET /files/{id} | Owning seller or authenticated citizen viewing active listing |
| FR-05-03 | DELETE /wishlist/{id} | Owning citizen |
| FR-05-04 | GET /products/{id}/reviews | Citizen |
| FR-05-04 | GET /reviews | Moderator |
| FR-05-04 | GET /sellers/me/offers and DELETE /offers/{id} | Owning seller |

Product and inventory queries accept q, categoryId, min and max in INR, filter (all, stock, offers or seller-only low), sort (newest, price or -price), cursor and limit from 1 to 100. The default page size is 20. Product price in responses is the effective unit price and listPrice is the base. Basket valid indicates that the quantity fits current availability. Sales period is a UTC calendar month. Approval decisions use APPROVE or REJECT with a reason.

## Local Orders and Payments

[MOD-06](ORDERS.md) adds six supporting operations under /api/v1/commerce. GET /checkout-quote returns the cart version. GET /purchases/{id} and GET /seller-orders expose actor-scoped views. POST /returns/{id}/decisions records the seller decision. GET /payments/{id}/ledger requires finance access. POST /payments/{id}/mock-capture simulates provider capture locally. Browser writes retain CSRF and replay protection. The provider webhook requires a separate signature over the raw request body. Verify captured INR in paise against the stored order before confirmation.

## Local EcoMate

[EcoMate](ECOMATE.md) adds GET /api/v1/ecomate/conversations for owned history and GET /api/v1/ecomate/management for staff fixtures, prompts, revision settings and aggregate quality. Admin writes require ai.manage. The BFF protects all routes. Classification accepts an optional locale and up to three distinct file IDs. Results include labels, mock confidence, a history reference and an uncertainty or evidence statement. A 429 response indicates the quota or outstanding upload limit. The local list implementation uses offset cursors and fixed ordering. Knowledge supports text filtering.

## Local Carbon

[Carbon](CARBON.md) adds GET /api/v1/carbon/activities for owned drafts, GET /api/v1/carbon/goals for owned targets and GET /api/v1/carbon/factors for citizen and authorized administrator reference data. POST activities saves one monthly total by YYYY-MM and category. Optional region defaults to IN. FR requires a published synthetic French fixture for that month (422 if missing). Drafts store normalized units. POST assessments takes all saved IDs for one month, matching region IN or FR and a fresh UUID. GET assessments returns actuals newest first with offset cursors, frozen lines, comparable baseline and signed change. Simulation changes map categories to replacement quantities in original units. Only carbon.manage administrators see pending candidates. PUT configuration/{id} requires that permission and a reason to append a synthetic IN revision or publish an exact FR candidate by ID, revision and settings. Use a distinct idempotency key per logical write.

## Local Rewards

[Rewards](REWARDS.md) adds PUT /api/v1/reward/privacy for opt-in pseudonymous rankings, POST /api/v1/reward/rewards for simulated offer provisioning and GET /api/v1/reward/management for policy, case and inventory summaries. Management requires reward.manage. Identity GET /api/internal/recipients/{id} is restricted to identity.reward machine scope. The coupon reveal has no request body. A redemption request chooses only the catalog ID and quantity. Confirmation and reversal are independent administrator decisions against a pending reservation. The BFF requires CSRF and the service requires command replay keys.

## Local EcoConnect

[Community](COMMUNITY.md) extends the Community path family with detail and reply reads, image reads, group and campaign directories, article versions, moderation cases and configuration reads. DELETE removes a reaction, bookmark or follow. Citizens can read their own hidden cases and published articles. Administrator reads require community.moderate or community.publish respectively. Drafts may omit publishAt. Supply a groupId with GROUP visibility. Use a fresh command key per method and resource. Campaign.ParticipationVerified.v1 carries only the three documented data IDs. Rewards policy reads and replacements include campaignXp and campaignPoints.

## Local Notifications

The [notification service](NOTIFICATIONS.md) extends the documented endpoints with GET preferences, GET mailbox, GET management and DELETE subscriptions/{id}. Inbox cursor and stream after refer to a recipient-owned notification ID. Last-Event-ID takes precedence. GET preferences includes webPush and smtp mode flags. Subscription POST accepts only endpoint and keys. Delivery pagination uses a numeric offset. Each job includes provider and outcome without endpoint or address. Acknowledging a provider attempt never marks an item read. Preferences accept EMAIL or PUSH, an optional en, hi or mr locale and a quietHours object with zone, start and end. Use REMINDER or DIGEST for one-time schedules. Broadcasts take an explicit accountIds audience and return 202 after scheduling.

Commerce attaches sellerIds to new Order.Confirmed.v1 messages in sellerOrderIds order. Consumers of legacy messages can address the buyer only. Never interpret a seller order UUID as an account ID. The shared recipient message is generic. Complaint.Assigned.v1 targets citizen and worker, and Campaign.ParticipationVerified.v1 independently reaches Rewards and Notifications.

## Local Administration

See [access, filters and metric definitions](ADMINISTRATION.md). Worker invitation requests require a reason. Use Identity directory for scoped role lookups. Keep writes on the respective owner API. Analytics exposes aggregate reads and requester-bound CSV jobs. Refresh a changed report before exporting. Consumers must tolerate the new optional Civic fields. Rewards ignores workerId and still credits only the eligible citizen.
