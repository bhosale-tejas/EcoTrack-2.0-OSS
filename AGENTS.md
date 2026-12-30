# EcoTrack 2.0 — Repository instructions

## Scope and authority
- Work only in EcoTrack-2.0. Never modify the legacy repository.
- Read docs/REQUIREMENTS.md, DECISIONS.md, DEVELOPMENT_PLAN.md and PROGRESS.md before work; consult architecture, database and API documents for affected areas.
- Approved decisions and explicit owner instructions govern scope. Proposed defaults and TBD policies are not approvals. Report conflicts and request clarification before consequential changes.
- Execute only the assigned task; do not initialize application code before the relevant phase is authorized. Do not invent requirements, provider credentials or test results.

## Environment and stack
Java 21, Spring Boot, Spring Security, Spring Data JPA/Hibernate, MySQL, React/Vite, Maven Wrapper and npm. Follow [Phase 5 architecture](docs/ARCHITECTURE.md) and AD-001 through AD-013. Verify support and compatibility before pinning versions at initialization. Report incompatible candidates and recommend replacements before changing them. Check tool versions before use. In the Codex cloud environment, if needed, activate the previously verified toolchain:
```bash
export JAVA_HOME=/workspace/.ecotrack/toolchains/temurin-21.0.13.1+2
export PATH="$JAVA_HOME/bin:$PATH"
java -version
javac -version
```
If unavailable, report the blocker; do not silently change JDK or download unverified binaries. Use repository wrappers once created. Keep lockfiles; do not add dependencies without a task-related justification.

## Engineering standards
- Organize by business capability; respect module boundaries and public contracts. Avoid circular dependencies. Build and deploy each service independently in the monorepo. Separate API, application, domain, infrastructure and configuration within features. Use Flyway per owning database. Never share entities or repositories, access another service’s database, join across services or add cross-service foreign keys. Use immutable IDs and public contracts. Use synthetic development data only.
- Route React/TypeScript requests and SSE through the gateway BFF. Keep OAuth tokens server-side. Protect cookie sessions against CSRF. Introspect opaque tokens and enforce live restrictions, permissions and ownership at each service. Fail closed. Require administrative MFA before production.
- Use bounded REST calls and replaceable adapters. Publish versioned RabbitMQ events through local transactional outboxes with confirms. Deduplicate in a durable inbox before acknowledging committed effects. Bound retries and audit replay. Test duplicates, timeouts and compensations.
- Route administrative commands to the owning service for validation and audit. Analytics owns projections only. Test with mocks or approved sandboxes, including Razorpay Test Mode.
- Use descriptive names, constructor injection, explicit DTOs and validation, focused services and consistent errors. Do not expose persistence entities directly in public APIs.
- Use database constraints, versioned migrations, explicit transaction boundaries, concurrency controls and idempotency for critical operations. Use BigDecimal for money and UTC instants for persisted timestamps. Never assume external calls participate in local ACID transactions.
- Frontend: accessible responsive layouts, semantic HTML, loading/error/empty states, server-authoritative permissions and prices. Do not store secrets in browser code.
- Security: deny by default; enforce roles, permissions and resource ownership server-side. Never trust client-supplied payment status, reward amounts, identity or role. Validate uploads and external responses. Keep secrets outside source and logs; use placeholders only. Do not disable security to make tests pass.
- Verify payment signatures, amounts, currency and gateway state; handle duplicate and late events. Use verified domain events for rewards. Treat AI outputs as untrusted and protect personal data.

## Workflow and testing
1. Inspect current branch, working tree and relevant documents. Preserve unrelated changes.
2. State task scope, assumptions and intended checks. Resolve material ambiguities before implementation.
3. Make minimal coherent changes. Add relevant unit, integration and negative security tests; use mocks/sandboxes for external providers.
4. Run applicable checks; report exact commands, results and skipped checks with reasons. Do not claim tests passed if not run.
5. Review diff for secrets, unrelated changes and regressions. Update affected documentation and progress with actual status.
6. Return summary, changed files, tests, blockers, assumptions and suggested next step. Do not push, merge, deploy or alter remote settings unless explicitly authorized. Prefer reviewed pull requests; never force push.

## Documentation and change control
Use Phase, Subphase, Task, Milestone and Module terminology. Record proposed changes, impact, owner approval and affected requirements before implementing scope changes. Require impact analysis and explicit owner approval before architecture changes. Preserve requirement IDs and decision history. Mark future documents as pending, not completed. Never claim production readiness from a planning document.
