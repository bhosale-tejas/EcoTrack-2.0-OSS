# Development plan
| Phase | Deliverable |
|---|---|
| 0 | Environment setup |
| 1 | Original project analysis |
| 2 | Feature selection and improvements |
| 3 | SRS |
| 4 | Codex guidelines and documentation |
| 5 | System architecture |
| 6 | Database design |
| 7 | REST API contracts |
| 8 | Spring Boot initialization |
| 9 | React initialization |
| 10 | Application integration |
| 11 onwards | Incremental module implementation, testing and deployment |

Implementation order: foundation/identity; shared services; civic operations; commerce/payments; AI; carbon; rewards; community; advanced notifications/admin; production readiness. Introduce security, tests, basic administration and relevant event contracts early. Complete scope is retained; detailed estimates and implementation milestones remain pending.

Definition of done: requirements and acceptance criteria satisfied, applicable authorization and validation enforced, migrations and APIs verified, relevant tests run, limitations disclosed, documentation updated and changes reviewed before merge.

## Delivery gates under AD-013

- Phase 5 consolidates [architecture](ARCHITECTURE.md) for review. Obtain separate authorization before each subsequent phase.
- Phase 6 designs nine independent MySQL databases, local constraints, migrations, inboxes and outboxes. Reference other owners by immutable ID. Phase 7 defines gateway and service REST contracts, authorization, errors, SSE, versioned RabbitMQ schemas and webhook verification.
- Phase 8 verifies compatible backend versions and pins dependencies and images. Establish independent builds, gateway, identity, selective Compose startup, telemetry and CI. Phase 9 verifies and pins the frontend stack and establishes the four accessible portals.
- Phase 10 verifies a first authenticated client-to-service path, including denial and outage behavior. From Phase 11 deliver vertical slices in the order above. Add service-owned administration alongside each capability and reporting projections as producers become available.
- For each slice verify migrations and rollback compatibility, contract evolution, idempotency, authorization, accessibility and recovery before expanding. Use synthetic fixtures and approved sandboxes. Apply the SRS release gates before deployment.
