# EcoTrack 2.0 system architecture

[Owner decisions AD-001 through AD-013](DECISIONS.md) govern this Phase 5 design. Technical review complete. Publication pending. All components below describe intended behavior.

## 5.1 Architecture selection

AD-001 and AD-002 separate eight operational domains and one reporting service. Each builds, migrates and deploys independently. Keep worker capacity and complaint transitions together in Civic, and inventory and seller orders together in Commerce. These invariants need atomic writes. Reporting can tolerate delay and scale separately. The cost is more deployments, network failures, duplicated projections and explicit recovery work. No feature in DD-001 through DD-012 is removed.

## 5.2 Context, containers and responsibilities

### System context

```mermaid
flowchart LR
  People[Citizens, workers, sellers and administrators] -->|HTTPS| Eco[EcoTrack]
  Eco -->|Payment orders and queries| Pay[Razorpay]
  Pay -->|Signed callbacks| Eco
  Eco --> Intelligence[AI, retrieval and mapping providers]
  Eco --> Media[Private object storage]
  Eco --> Channels[Email and browser push providers]
  Channels --> People
```

### Containers and communication paths

```mermaid
flowchart TD
  Browser[React portals] -->|HTTPS REST| Edge[Spring Cloud Gateway BFF]
  Edge -->|SSE| Browser
  Edge --> Sessions[(Redis sessions)]
  Edge -->|OIDC and access checks| I
  Edge -->|Authorized routes| Domains
  Callback[Provider webhook] -->|Restricted route via gateway| C
  subgraph Domains[Business services]
    I[identity-service]
    V[civic-service]
    C[commerce-service]
    E[ecomate-service]
    K[carbon-service]
    R[reward-service]
    G[community-service]
    N[notification-service]
    A[admin-analytics-service]
  end
  Domains -->|Each accesses only its own database| SQL[(MySQL databases)]
  Domains -->|Outbox| Bus[RabbitMQ]
  Bus -->|Subscribed queues| Domains
  Domains --> Ports[Owner-specific adapters]
  Ports --> Store[S3-compatible storage]
  Ports --> External[External providers]
  N -->|Recipient stream| Edge
```

The gateway routes requests and manages sessions. Business rules run in services. Each protected service calls Identity for live access decisions. The adapter box represents code inside each owner. It introduces no shared integration service.

### Service ownership and proposed database names

| Service | Authoritative responsibilities | Private database |
|---|---|---|
| identity-service | Accounts, credentials, roles, invitations, seller applications, profiles, restrictions and grants | ecotrack_identity |
| civic-service | Complaints, evidence metadata, worker availability, capacity, assignments, resolutions and disputes | ecotrack_civic |
| commerce-service | Catalog, carts, inventory, purchases, seller fulfillment, refunds and settlement ledger | ecotrack_commerce |
| ecomate-service | Conversations, classification, curated knowledge, prompts, evaluation and usage | ecotrack_ecomate |
| carbon-service | Activity history, factors, assessments, goals and simulations | ecotrack_carbon |
| reward-service | Policies, XP, points ledger, challenges, reward stock and redemption | ecotrack_rewards |
| community-service | Posts, memberships, moderation, articles, campaigns and attendance | ecotrack_community |
| notification-service | Recipient inboxes, preferences, templates, subscriptions, broadcasts and attempts | ecotrack_notifications |
| admin-analytics-service | Reporting projections, metric definitions, report filters and export jobs | ecotrack_analytics |

### Requirement traceability

Ranges include both endpoints in the [SRS](REQUIREMENTS.md). All services apply NFR-01 through NFR-14 as applicable. BR-15 governs each upload owner and BR-16 applies to all databases.

| Module | Functional range | Responsible service | Rules and scenarios |
|---|---|---|---|
| MOD-01 | FR-01-01 to FR-01-06 | identity-service | BR-01, BR-02, UC-01, UC-02, UC-14 |
| MOD-02 | FR-02-01 to FR-02-04 | civic-service | BR-03, BR-06, UC-03 |
| MOD-03 | FR-03-01 to FR-03-04 | civic-service | BR-04, UC-03 |
| MOD-04 | FR-04-01 to FR-04-05 | civic-service | BR-05, BR-17, UC-04, UC-05 |
| MOD-05 | FR-05-01 to FR-05-05 | commerce-service | BR-07, UC-06 |
| MOD-06 | FR-06-01 to FR-06-07 | commerce-service | BR-07, BR-08, BR-09, UC-06, UC-07 |
| MOD-07 | FR-07-01 to FR-07-06 | ecomate-service | BR-13, UC-08 |
| MOD-08 | FR-08-01 to FR-08-05 | carbon-service | BR-10, UC-09 |
| MOD-09 | FR-09-01 to FR-09-06 | reward-service | BR-11, UC-04, UC-10, UC-11 |
| MOD-10 | FR-10-01 to FR-10-07 | community-service | BR-12, UC-11 |
| MOD-11 | FR-11-01 to FR-11-06 | notification-service | BR-14, UC-12 |
| MOD-12 | FR-12-01 to FR-12-07 | admin-analytics-service | UC-13, UC-14 |

For MOD-12 the admin portal sends FR-12-01 commands to Identity and worker operations to Civic, FR-12-02 to Civic, FR-12-04 to Commerce and FR-12-05 to the respective content, rewards, community and messaging owners. Each owner validates and audits its own FR-12-06 settings. Analytics serves FR-12-03 and FR-12-07 and owns only its reporting configuration and audit. A stale projection can never grant permission or authorize a refund.

## 5.3 Backend and repository layout

AD-003 uses a monorepo with independent Maven Wrapper builds and container releases. Proposed future layout only, with slashes denoting nested directories.

```text
EcoTrack-2.0/
  services/
    api-gateway/
    identity-service/
    civic-service/
    commerce-service/
    ecomate-service/
    carbon-service/
    reward-service/
    community-service/
    notification-service/
    admin-analytics-service/
  frontend/
  contracts/
    rest/
    events/
  infrastructure/
    docker/
    monitoring/
    deployment/
  docs/
  .github/
    workflows/
  AGENTS.md
  README.md
  .gitignore
```

Within each capability the API validates explicit request DTOs and maps response DTOs and consistent safe errors. Application use cases authorize commands, set local transaction boundaries and call domain rules through constructor-injected collaborators. The domain depends on no transport or persistence framework. Infrastructure implements ports with Spring Data JPA, Hibernate, messaging and provider clients. Configuration wires adapters and security by profile. Share versioned contracts only across business boundaries. Keep entities, repositories and Flyway migrations private.

## 5.4 Frontend

AD-004 uses one responsive React, TypeScript and Vite app. Organize by feature with shared accessible controls and React Router layouts for Citizen, Worker, Seller and Administrator. A multi-role user selects an authorized portal. Recheck the selection server-side, cancel in-flight requests, clear role-sensitive caches and reconnect streams on role change or logout. All application API traffic uses approved gateway routes.

Tailwind CSS supports responsive layouts. TanStack Query handles server state, Zustand ephemeral UI state, React Hook Form and Zod form feedback. Provide labeled alternatives for Recharts and MapLibre GL JS, keyboard navigation, focus recovery and loading, empty and error states. UI guards aid navigation. Services decide permissions, prices and ownership.

## 5.5 Data boundaries

AD-005 permits a single development MySQL host with nine logical databases and separate restricted accounts. Use fresh synthetic data only. No legacy import. Each owner runs its own Flyway history and enforces local foreign keys, uniqueness, validity and version checks. Lock scarce resources or use conditional updates and verify affected counts. Bind idempotency keys to actor, operation and request content. Persist UTC instants and decimal INR using BigDecimal with explicit rounding.

Never use cross-service SQL access, joins, foreign keys, shared entities or repositories. Store immutable external IDs. Use scoped REST for current facts or minimized event projections for delayed reads. Reconcile missing references through owners. Redis is disposable session infrastructure, never a financial ledger. [Phase 6](DATABASE_DESIGN.md) proposes tables, columns, relationships, indexes and ERD.

## 5.6 Authentication and authorization

1. Identity handles public CITIZEN registration with verified email, single-use authorized WORKER invitations, SELLER applications with reviewed documents and approval, and secure ADMIN provisioning. Grant roles idempotently. Apply adaptive password hashing and rate limits. Use expiring single-use verification and reset links, generic reset responses and revocation after reset.
2. Under AD-006 the Spring Security BFF uses OAuth 2.0 and OpenID Connect authorization code flow with PKCE. Bind state, nonce and verifier to the initiating session. Validate redirect, issuer, audience and ID token before rotating the session ID.
3. Keep access and refresh tokens server-side in protected Redis-backed sessions. Give the browser only a Secure, HttpOnly, SameSite session cookie and enforce CSRF on state changes. Never place tokens in browser storage or URLs.
4. Forward opaque access tokens to authorized destinations. Each protected service authenticates to Identity for introspection and checks active status, audience, expiry, role, granular permission, live restrictions and local ownership. Identity applies equivalent authoritative checks locally. Fail closed on unverifiable access. Use separate scoped service credentials for machine calls and preserve delegated actor limits.
5. Revoke tokens and affected sessions on logout, restriction or relevant privilege loss. Recheck access on refresh and long-lived streams, disconnect revoked sessions and enforce restriction expiry server-side. Require administrative MFA before production.

Identity owns durable JDBC grants, factor state and login budgets. Gateway retains Redis sessions and shared peer limits. ADMIN activation requires Identity step-up. See [security hardening](SECURITY_HARDENING.md) for local key custody, recovery and production gates.

## 5.7 External integrations

AD-007 puts provider-specific formats behind replaceable ports. Use mocks and approved sandboxes first. No paid subscriptions, account creation or unapproved live calls.

- Commerce uses Razorpay Test Mode for development. Keep order creation, payment lookup, webhook verification, refunds and settlement behind payment interfaces. Route feasibility, merchant eligibility, production activation, commercial terms and settlement policy remain open.
- EcoMate routes multilingual chat, image and multi-item classification and curated RAG through capability-aware adapters for multiple providers and vector retrieval. Bound context, retries, fallback, quota and cost. Track usage and prompt and source versions. Validate structured responses, ask about uncertain items and disclose missing evidence. Evaluate against reviewed datasets and monitor feedback and quality. Minimize personal data before dispatch.
- Civic separates maps, geocoding and routing. Preserve validated coordinates when routing fails. Keep provider keys server-side. Service owners isolate private S3-compatible objects by scoped prefixes and authorize each read.
- Notifications uses SMTP-compatible email and permission-based Web Push with VAPID. SMS depends on separate provider approval. Denied push leaves the inbox usable.

## 5.8 Communication and recovery

AD-008 uses bounded REST/HTTP for immediate responses, RabbitMQ for committed facts, authenticated SSE through the BFF for browser updates and signed webhooks for provider callbacks. Persist business changes and an outbox record atomically. Relay to durable queues using publisher confirms and check unroutable returns before marking sent. A crash can duplicate delivery. Each consumer commits its unique inbox receipt and local effects together before acknowledgement. Deduplicate by stable event identity and business key. Delivery is at least once. Use aggregate versions to detect stale updates and reconcile gaps with the owner.

Use bounded retries with backoff and jitter for transient failures. Quarantine exhausted or malformed messages in dead-letter queues. Authorized operators inspect and correct the cause, record scope, reason and actor, replay with original IDs to affected consumers and compare resulting totals with authoritative records. For distributed workflows a saga coordinator persists each step and deadline, checks uncertain outcomes before retry and issues idempotent compensation. External calls never share the local transaction.

Proposed versioned events below use the service names in 5.2 abbreviated by domain. Maintain compatibility during upgrades and introduce a new version for breaking changes. [Phase 7](API_CONTRACTS.md) defines REST endpoints and event payloads.

| Event | Producer and precondition | Consumer responsibility |
|---|---|---|
| Identity.RoleGranted.v1 | Identity commits authorized grant | Notifications informs account holder. Analytics updates counts |
| Complaint.Submitted.v1 | Civic persists submission | Civic schedules matching. Notifications confirms receipt |
| Complaint.Assigned.v1 | Civic commits capacity and assignment | Notifications informs worker and citizen. Analytics tracks workload |
| Complaint.VerifiedClosed.v1 | Civic verifies eligible closure | Rewards evaluates policy. Analytics updates verified totals |
| Order.Confirmed.v1 | Commerce commits confirmed seller orders | Notifications informs buyer and scoped sellers |
| Payment.Verified.v1 | Commerce validates capture | Analytics updates financial projection once per capture |
| Carbon.AssessmentEligible.v1 | Carbon verifies eligible actual assessment | Rewards checks caps and duplicate claims |
| Campaign.ParticipationVerified.v1 | Community verifies attendance | Rewards checks participant eligibility |
| Reward.Redeemed.v1 | Rewards commits fulfillment | Notifications sends receipt. Analytics updates redemption totals |

### Registration and assignment

```mermaid
flowchart TD
  Submit[Validate citizen submission and idempotency key] --> Save[Commit SUBMITTED and outbox once]
  Save --> Receipt[Return success and complaint reference]
  Save --> Queue[Unassigned queue]
  Queue --> Match{Eligible worker available?}
  Match -->|No, periodic retry| Queue
  Match -->|Yes| Lock[Recheck status and reserve capacity atomically]
  Queue -->|Authorized manual decision with reason| Lock
  Lock -->|Conflict| Check[Reload assignment before retry]
  Check -->|Still unassigned| Queue
  Lock -->|Committed| Notify[Publish assignment and notify]
```

Filter by eligibility, specialization, service area, availability, fresh foreground location and workload. Rank by distance and load with deterministic ties. Stop location collection when unavailable. Never expand radius automatically without explicit authorization. Retry against the same complaint with at most one active assignment. Authorized reassignment records a reason and history, releases prior capacity and reserves the replacement atomically.

### Resolution and verified closure

```mermaid
flowchart TD
  Worker[Assigned worker starts and supplies required evidence] --> Submitted[Resolution submitted]
  Submitted --> Decision{Citizen response}
  Decision -->|Dispute| Review[Authorized review]
  Decision -->|Confirmation| Gate{Eligible for verified closure?}
  Decision -->|Policy window elapsed and undisputed| Gate
  Worker -->|Evidence-backed fake flag| Review
  Review -->|Reopen or reassign| Worker
  Review -->|Audited closure decision| Gate
  Gate -->|No| Hold[Hold for correction or review]
  Gate -->|Yes| Close[Commit verified closure and emit fact]
```

A flag alone never penalizes a citizen. Recheck disputes under lock before closure. Submission alone earns nothing. Exclude disputed or reopened work from verified totals and reconcile reversals under policy.

### Multi-vendor checkout and reconciliation

```mermaid
sequenceDiagram
  participant B as Buyer via BFF
  participant C as Commerce
  participant P as Razorpay
  B->>C: Submit cart and request key
  C->>C: Reprice, snapshot address and prices, reserve stock and split seller orders
  C->>P: Create provider order server-side
  P-->>C: Provider order reference
  B->>C: Return checkout evidence
  P-->>C: Signed webhook via gateway
  C->>P: Query authoritative payment state
  alt Verified capture and stock secured
    C->>C: Confirm once, record audit and publish via outbox
  else Expired reservation or uncertain outcome
    C->>C: Reconcile before fulfillment or compensation
  end
```

Callbacks may arrive in either order or be absent. Authenticate raw webhook bytes, deduplicate and verify checkout signature, payment and order IDs, amount, currency and captured state. Reject mismatches. Poll unresolved payments. Release expired holds safely. On late capture reacquire stock atomically or hold for authorized refund without overselling. Derive parent status from seller fulfillment. Preserve invoice snapshots, commissions and seller isolation. Bound cumulative full and partial refunds by eligible capture under lock. Reconcile provider refunds and seller settlements with audited financial entries.

### Reward issuance and redemption

```mermaid
flowchart LR
  Fact[Verified closure, assessment or participation] --> Policy{Eligible and unique under versioned policy?}
  Policy -->|No| Skip[Record decision without credit]
  Policy -->|Yes| Ledger[Commit immutable points entry and separate XP]
  Ledger --> Request[User requests redemption]
  Request --> Reserve[Check funding and atomically reserve stock and debit available points]
  Reserve --> Fulfill{Fulfillment result}
  Fulfill -->|Confirmed| Done[Publish redemption once]
  Fulfill -->|Unknown| Query[Reconcile with provider]
  Query --> Fulfill
  Fulfill -->|Failed| Undo[Release stock and append compensating credit once]
```

Reject insufficient funds, expired rewards and duplicate claims. Lock wallet and inventory consistently. Persist the policy version and unique source reference. Never allow cash withdrawal.

### Notification delivery

```mermaid
flowchart TD
  Event[Committed event] --> Inbox[Deduplicate and persist recipient inbox]
  Inbox --> Stream[Authorized SSE via BFF]
  Inbox --> Rules[Check preferences, consent, quiet hours and mandatory exceptions]
  Rules --> Attempts[Queue eligible channels independently]
  Attempts -->|Accepted| Recorded[Record provider acceptance]
  Attempts -->|Failure| Retry[Bounded retry then visible terminal failure]
  Stream --> Read[Recipient explicitly marks read]
```

Reconnect by refreshing the authorized inbox. Use versioned localized templates and stable delivery keys. Provider acceptance never marks an item read.

### Administrative analytics

```mermaid
flowchart LR
  Owners[Domain outboxes] --> Bus[RabbitMQ]
  Bus --> Project[Deduplicate and update projections]
  Project --> Report[Scoped reports with freshness timestamp]
  Admin[Admin via BFF] -->|Authorized query| Report
  Admin -->|Command with reason| Owner[Authoritative service]
  Owner --> Audit[Check permission and commit change with audit]
  Audit --> Owners
```

Show lag, date range and metric definitions. Reconcile totals through owner APIs. Recheck scope when generating and downloading exports, filter private fields and audit access.

## 5.9 Defense in depth

AD-009 combines HTTPS, restricted internal networks, gateway authentication, rate and request limits, service checks in 5.6 and least-privilege database, broker and object grants. Isolate webhook routes from browser sessions and enforce provider authentication. Rotate secrets through protected runtime configuration. Validate DTOs and outputs, parameterize queries and encode rendered content.

Quarantine uploads, enforce size and actual content type, scan before release and restrict private downloads to approved users. Treat retrieved text, prompts and model output as untrusted data. Isolate instructions, restrict tools and prevent AI from granting permissions or imposing sanctions. Apply financial verification in 5.8. Never retain card credentials.

Each owner appends restricted operational audit records with actor, action, resource, UTC timestamp, reason, correlation ID and safe previous/new values where applicable. Validate and version configuration changes. Redact sensitive fields throughout telemetry. Exclude passwords, tokens, payment secrets and unnecessary personal information. Define retention and deletion by category before production, including objects, projections and backup expiry, respecting legal holds.

## 5.10 Infrastructure and deployment

AD-010 starts with Docker and Docker Compose profiles for selective startup. Use environment-native DNS, configured service URLs, environment variables and Spring profiles. Expose only approved gateway ingress. Isolate MySQL, Redis, RabbitMQ, monitoring and service networks. Defer Eureka, Spring Cloud Config Server, Kubernetes and service mesh unless separately approved.

| Environment | Operating model |
|---|---|
| Local | Start only necessary services and dependencies with synthetic fixtures, mocks and approved test integrations |
| Integration and CI | GitHub Actions runs isolated disposable databases and brokers, migrations, security scans and contracts |
| Staging | Rehearse production-like isolation, sandbox callbacks, upgrades, rollback and restore with separate secrets |
| Production | Promote reviewed immutable images in stages with restricted access, administrative MFA, alerting and verified recovery. Hosting pending |

Separate liveness from readiness. Monitor dependency health without restarting healthy processes on provider outages. Apply provider deadlines, bounded safe retries and circuit breakers where appropriate. Degrade optional features while denying unverifiable protected actions.

Use backward-compatible expand and contract migrations. Roll out compatible consumers before publishers. Check readiness, smoke tests, latency and queue lag at each step. Halt on regression and revert to prior compatible images. For incompatible data changes use a reviewed forward fix or coordinated recovery. Encrypt and isolate database backups and version private objects. Rehearse isolated restores, revoke lost sessions, reconcile outboxes and payments before reopening writes, rebuild projections and measure data loss and elapsed recovery time.

## 5.11 Technology, testing and observability

AD-011 approves candidates only. At applicable initialization verify support, Spring release train compatibility and runtime requirements. Pin exact dependency patches, lockfiles and container image versions. Report unsupported or incompatible choices and recommend replacements before changing the baseline.

| Area | Candidate baseline |
|---|---|
| Backend | Java 21 LTS, Spring Boot 4.0.11, Spring Cloud 2025.1.6 including Gateway, Boot-managed compatible Spring Security and Hibernate, Spring Data JPA, Flyway, Maven Wrapper with compatible Maven 3.9.x |
| Browser builds | Node.js 24 LTS, npm, React 19.x, compatible stable TypeScript and Vite, libraries in 5.4 |
| Infrastructure | MySQL 8.4 LTS, supported RabbitMQ 4.x, supported compatible Redis, Docker Compose and S3-compatible storage |

AD-012 defines verification for future builds.

- JUnit and Mockito cover domain rules and negative authorization. Testcontainers exercises real migrations, concurrent reservations, broker redelivery and crash recovery. Test REST and event contracts on both sides. Inject provider outages, forged callbacks and duplicates with mocks and approved sandboxes.
- Vitest and React Testing Library cover portal state. Playwright checks end-to-end role isolation and workflows UC-01 through UC-14. Combine automated accessibility checks with keyboard, contrast and screen-reader review.
- CI verifies reproducible builds, dependency and security scans, paginated query plans and release gates. Use k6 on a documented environment to measure proposed internal API p95 at or below 500 ms with 50 simulated concurrent users, excluding external provider calls and large exports.
- Restrict Spring Boot Actuator endpoints. Collect Micrometer metrics with Prometheus, Grafana dashboards, OpenTelemetry traces and redacted structured logs. Propagate correlation IDs across HTTP and RabbitMQ. Alert on error rates, latency, outbox age, dead letters, projection lag and unresolved captures.

WCAG 2.2 AA, backup RPO of 24 hours, recovery RTO of 4 hours and the latency threshold are proposed acceptance targets. No measurement or production SLA is claimed.

## 5.12 Delivery and change control

AD-013 consolidates planning while preserving incremental delivery. Follow the [development plan](DEVELOPMENT_PLAN.md) through data and contract design, identity and gateway foundations, portals, integration and successive domain slices. Deliver security, administration, event compatibility, monitoring and failure tests with each slice.

Open items include provider and hosting selection, AI models, languages and vector store, maps and routing, factor datasets, retention, moderation, assignment parameters, SLA thresholds, reward funding, financial policies and provider eligibility. Resolve relevant items before implementation. Record rationale, affected requirements, compatibility, data migration, security, operational cost, rollback and test impact in the decision history. Require explicit owner approval before changing architecture and retain superseded decisions.
