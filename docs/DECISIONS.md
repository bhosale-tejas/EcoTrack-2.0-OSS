# Decision register
All twelve feature-scope decisions were approved in planning. Detailed policies remain pending where identified in REQUIREMENTS.md.

| ID | Approved decision |
|---|---|
| DD-001 | Multiple roles per account |
| DD-002 | Waste management and civic issue reporting |
| DD-003 | Smart assignment and admin control |
| DD-004 | Hybrid resolution verification |
| DD-005 | Advanced marketplace with phased development |
| DD-006 | Complete production-oriented payment system |
| DD-007 | Complete advanced AI ecosystem |
| DD-008 | Complete advanced carbon management |
| DD-009 | Complete advanced gamification and rewards |
| DD-010 | Complete advanced community ecosystem |
| DD-011 | Complete advanced notification ecosystem |
| DD-012 | Complete advanced administration and analytics |

## Phase 4 owner-approved clarifications

- **DD-006, payment provider (Option A).** Razorpay is the approved primary provider. Development uses Razorpay Test Mode. Keep the integration loosely coupled for future provider changes and preserve the advanced payment scope, including server-side order creation, signature verification, webhooks, idempotency, reconciliation, refunds and seller settlement. Evaluate Razorpay Route for multi-vendor payments and settlements subject to account eligibility and feasibility verification. Live activation, commercial terms, settlement policies and production eligibility remain pending. This approval supersedes the previously approved payment-provider Option B. See [FR-06-03 in the SRS](REQUIREMENTS.md).
- **DD-003, no eligible worker (Option A).** Register the complaint successfully and keep it in the unassigned queue. Retry automatic assignment periodically under the configured eligibility, specialization, availability, location and workload constraints. Authorized administrators can assign or reassign manually with a reason. Prevent complaint loss and duplicate creation. Automatic search radius expansion requires explicit authorization. Retry intervals and exact assignment parameters remain pending. See [FR-03-04, BR-04 and UC-03 in the SRS](REQUIREMENTS.md).

## Phase 5 architecture decisions

The owner approved all thirteen decisions together. [Architecture](ARCHITECTURE.md) defines their application across MOD-01 through MOD-12 without reducing feature scope.

| ID | Option | Owner-approved decision |
|---|---|---|
| AD-001 | C | Microservices Architecture |
| AD-002 | B | Eight primary domain services plus Admin Analytics |
| AD-003 | B | Monorepo and feature-based Clean Architecture |
| AD-004 | B | React and TypeScript with role-based portals |
| AD-005 | B | Database-per-service |
| AD-006 | B | OAuth 2.0, OIDC, BFF and introspected access tokens |
| AD-007 | B | Replaceable external provider adapters |
| AD-008 | B | REST, RabbitMQ, SSE and transactional outbox |
| AD-009 | B | Layered security, granular permissions and auditing |
| AD-010 | B | Docker Compose first |
| AD-011 | B | Approved technology stack |
| AD-012 | B | Comprehensive testing and observability |
| AD-013 | B | Consolidated documentation and incremental implementation |

**Superseded proposal.** The planning baseline proposed a modular monolith. AD-001 replaces it with independently deployable microservices. AD-005 confines database constraints to each owner and AD-008 requires reliable asynchronous delivery across boundaries. Use fresh synthetic development data only. No legacy import is authorized.

AD-011 approves candidate versions subject to verification. Remaining providers, numerical defaults, financial and retention policies remain open. Before any architecture change, record rationale, affected decisions and requirements, security, migration and operational impact, verification plan and explicit owner approval. Preserve superseded entries.

## Original owner checklist · approved below

The owner authorized Phase 5 finalization, Phase 6–7 proposals and foundation work through Phase 10. This supersedes earlier sequencing gates for that work only. No business migrations or production workflows are authorized.

| ID | Recommendation | Alternative | Impact and scope |
|---|---|---|---|
| D1 | Binary UUID keys with local version counters | Local numeric keys plus public UUIDs | Index size, external references and migrations across all modules, BR-16 |
| D2 | Lock scarce resources, append ledger corrections and persist replay keys | Conditional updates with conflict retries | Throughput and consistency for Civic, Commerce and Reward, NFR-06 and BR-04/07–11 |
| D3 | Approve category-specific retention with deletion and legal holds | Short common default with regulated exceptions | Privacy, audit, location, exports and replay windows across owners, NFR-09, BR-17 |
| A1 | Versioned domain routes, cursor lists and operation permissions | Resource-only routes and offset pages | Client compatibility, scope and access across all modules, NFR-02/05 |
| A2 | Stable request keys, event envelope and consumer-specific queues | Separate event family envelopes with equivalent replay controls | Retry cost and compatibility for all producers and consumers, NFR-06 |
| A3 | Quarantined multipart uploads and recipient-scoped SSE resumption | Scoped direct upload tickets and SSE refresh from inbox | Bandwidth and privacy for MOD-01/02/05/07/10/11, BR-14/15 |

Approve exact thresholds separately. Retain proposed SRS defaults as candidates only. Provider eligibility, financial, moderation, emission factor, reward, assignment, verification and privacy policies remain open before affected implementation.

## Phase 11 owner approval

The owner approved the recommended columns of D1, D2, D3, A1, A2 and A3. The prior pending checklist is historical. D3 establishes category-specific retention, deletion and holds. Legal periods remain open. Only MOD-01 implementation is authorized.

Development defaults are 15-character minimum with long passphrases, Argon2id, common-password denial, progressive delay after five failures, ten-minute access, seven-day maximum refresh, 30-minute idle (15 for admins), eight-hour absolute sessions, 24-hour verification and 15-minute reset. Rotate refresh tokens and reject reuse. Require verified MFA before any privileged production access, with passkeys preferred. Ordinary images are limited to 5 MiB and seller PDF/JPEG/PNG documents to 10 MiB.

Consistency review preserved the SRS and service owners. Replace the public registration ID with a uniform acceptance response to prevent enumeration. Delegate login to Spring's OIDC BFF callback and logout to the BFF. Keep credentials out of SPA code. Role selection belongs to a session. Authorize seller decisions and worker invitations through live grants. Database and contract acceptance applies to the reviewed design baseline, with physical implementation details and domain policies subject to their own verification.

## Phase 11 · Civic authorization

Owner approved MOD-02–04 for development only and publication of the preceding Identity checkpoint only. Policy v1 uses a 10 km fixed Haversine radius, five-minute location freshness and retry, three active jobs, distance/load weights 60/40 and latest-only location expiry at 24 hours. No automatic expansion. Use MapLibre with synthetic fixtures. SLA hours are 8/24/72 for high/medium/low with category overrides and once-only 75% warning and 100% escalation. Audit priority changes. Citizen photos are optional, normal worker closure requires before and after photos, each limited to 5 MiB. Only undisputed eligible resolutions can time out after 48 hours. No municipal emergency guarantee, production uploads or downstream module implementation.

## Phase 11 · MOD-05

Owner authorized local Green Marketplace and publication of the prior five Civic commits only. MOD-06 remains excluded. Isolate verified purchase evidence in a Commerce read model with no HTTP writer. Use only synthetic delivered facts until order integration. Development choices pending operational review include fixed INR discounts with no overlap, manual review approval, one rating per verified delivered line and seller-configurable stock warnings. No financial settlement or operational moderation policy is implied.

## Phase 11 · MOD-06
Owner authorized publishing through 2006acf and local FR-06-01–07. Use INR HALF_UP, 15-minute reservations, 5% simulated commission, seven-day returns and simulated tax and settlements. Only mock gateway activity is enabled without authorized Test credentials. No live movement of funds. Development choices include zero default tax, return approval by owning seller, finance approval for refunds, and holding late captures for refund without reacquiring stock. Checkout consumes a versioned cart and Identity-owned address. Retain earlier synthetic fixtures for migration safety and exclude them from authoritative sales and reviews.

### Phase 11 · MOD-07 local authorization
The owner authorized publication through a907e8d and local FR-07-01 through FR-07-06. Reuse Identity, BFF, MySQL and React. Allow deterministic mock providers for English, Hindi and Marathi. Keep commercial inference, embeddings, external vector validation, retention and production limits pending. Do not publish EcoMate or start MOD-08.

[Provider, vector store, usage and retention recommendations](ECOMATE.md) are proposals only. No paid calls, remote vector deployment, production data controls or external disposal policy are approved. Razorpay Test Mode verification remains outstanding.

### Phase 11 · MOD-08 local authorization
Owner approved publication through 55cd35d and local FR-08-01 through FR-08-05. Use synthetic development coefficients unless independently verified. Keep scenarios outside actual history and send local eligibility events only. No rewards, credits or production policies are authorized.

[Carbon local policy](CARBON.md) uses monthly periods, region IN, synthetic coefficients, nine-place HALF_UP line rounding and complete closed-month eligibility. These are development choices. Confirm the dataset vintage, geography, gas coverage, GWP basis, correction workflow, goal periods and eligibility verification before production.

### Phase 11 · MOD-09 local authorization
The owner authorized publication through 057b12b and local FR-09-01 through FR-09-06. Start with 50 XP and 10 points per verified closure, 10 XP only for synthetic Carbon, 50 points per UTC day, 90-day points expiry and no routine XP expiry. Community remains fixture-only. Use simulated funding and coupons without real value or paid scratch access.

[Reward policies](REWARDS.md) use local defaults only. The proposed production funding, anti-fraud controls, privacy and retention rules, reward thresholds and fulfillment arrangements remain pending owner decisions.

### Phase 11 · MOD-10 local authorization
The owner approved publication through a4b82b9 and local FR-10-01 through FR-10-07. Consume verified campaign participation in Rewards at configurable 25 XP and five simulated points under the existing daily cap. Mock moderation is advisory only. Do not start MOD-11.

### Phase 11 · MOD-11 local authorization

Owner authorized publication through ca6897f and local FR-11-01 through FR-11-06. Use synthetic delivery, multilingual templates, local quiet hours 22:00–07:00 and three retries after 1, 5 and 30 minutes. Preserve mandatory security alerts. No external messaging or MOD-12 work.

### Phase 11 · MOD-12 local authorization

Owner authorized publication through f09fafc and local FR-12-01 through FR-12-07. Retain owner APIs and separate databases. Analytics receives coarse Civic cells and verified worker references, projects immutable facts and exports aggregates only. Proposed local retention, access scopes and metric definitions require production review.
