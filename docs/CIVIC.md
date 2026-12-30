# Phase 11 · Local Civic operations

MOD-02, MOD-03 and MOD-04 share the Civic database. Only synthetic reports, images and coordinates are suitable. This is a local development implementation with no emergency dispatch or municipal connection.

## Start a local stack

1. Follow the [Identity setup](../README.md) for infrastructure and build. Generate independent random values for CIVIC_SECRET, CIVIC_DB_PASSWORD and CIVIC_BROKER_PASSWORD outside source control. Provide only CIVIC_SECRET to Identity in addition to its existing settings. A first bootstrap includes four Civic permissions. For an existing synthetic operator holding permission.write, restart Identity once with BOOTSTRAP_ACCOUNT_ID set to that operator and JVM option -Diam.upgradeCivic=true. The upgrade audits the additional rights. Remove both options afterwards. Restart invalidates login sessions.
2. In the local MySQL instance provision an empty ecotrack_civic database and civic_dev user with schema and data rights confined to that database. Use the generated database credential. In RabbitMQ create a separate civic_dev user with the generated broker credential. Limit configure, write and read permissions in foundation to the regular expression `^civic\.(events|local-probe)$`. Do not give Civic Identity database access.
3. Use Java 21 on Linux, UTC and host processes. Export the three Civic secrets above, CIVIC_RELAY_ENABLED=true and CIVIC_QUARANTINE pointing to a private directory outside the web root and source tree. Run `./mvnw -pl services/civic-service verify` then `java -jar services/civic-service/target/civic-service-0.1.0-SNAPSHOT.jar`. The defaults use loopback 13306 for MySQL, 15673 for RabbitMQ, 8081 for Identity, 8082 for Civic and 9082 for its management probe. Use the BFF at localhost:8080 through Vite at localhost:5173. See [Identity limits](IDENTITY.md).
4. Select CITIZEN, WORKER or ADMIN in the profile. Invite a worker in Identity. Copy the worker dashboard UUID into the administrator profile form, choose skills and area, and submit revision 1. The synthetic grid uses floor(latitude),floor(longitude), for example 18,73. Reconfiguration increments the revision, requires zero active tasks and clears availability. Supply a simulated browser geolocation inside this area. The MapLibre map uses local GeoJSON streets, no external tiles or geocoding. Numeric coordinates work without WebGL.

## Lifecycle

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED
    SUBMITTED --> CANCELLED : owner gives reason
    SUBMITTED --> ASSIGNED : reserve
    ASSIGNED --> IN_PROGRESS : before photo
    IN_PROGRESS --> RESOLUTION_SUBMITTED : after photo and summary
    RESOLUTION_SUBMITTED --> CLOSED : confirm or eligible timeout
    RESOLUTION_SUBMITTED --> ADMIN_REVIEW : dispute
    ASSIGNED --> ADMIN_REVIEW : evidence flag
    IN_PROGRESS --> ADMIN_REVIEW : evidence flag
    ADMIN_REVIEW --> SUBMITTED : reopen
    ADMIN_REVIEW --> ASSIGNED : reassign
    ADMIN_REVIEW --> CLOSED : unverified decision
    ASSIGNED --> ASSIGNED : reassign
    IN_PROGRESS --> ASSIGNED : reassign
```

Local choices include cancellation only before assignment, the one-degree area grid, reserving capacity until review finishes and no self-assignment by a worker reporting as a citizen. A flag opens a case without a citizen penalty. An administrative close resolves a case without verified credit. Reopening retires the old assignment and requires a new evidence cycle. Only a pending resolution with both photographs on its current assignment can close as verified. Performance counts current reservations and verified resolutions. Only verified closure emits the event for a future rewards consumer.

## Dispatch and time

[Policy settings](../services/civic-service/src/main/resources/application.properties) use the civic.policy prefix. Increment revision when changing them, restart and reconcile worker capacity by profile revision. The audit stores the policy revision. [Owner defaults](DECISIONS.md) apply locally. Citizen priority is initially effective. Staff can change it with a reason. Warning and deadline run from registration. Stages 1 and 2 are unique per complaint. Scheduling includes submission, assigned work, work in progress and administrative review. Pending verification pauses escalation checks. The scheduler polls every five seconds. Retry deadlines, verification deadlines and location expiry use server time. Expiration and SLA delivery are subject to poll and outage delays.

```mermaid
flowchart LR
    Q[Due submission] --> L[Lock dispatch row]
    L --> F[Filter candidates and check Identity]
    F --> D{Eligible worker}
    D -->|No| R[Persist next retry]
    R --> Q
    D -->|Yes| S[Rank and reserve]
    S --> A[Commit assignment and outbox]
```

Filter by verified unrestricted worker grant, availability, specialization, area, five-minute freshness, capacity and fixed 10 km radius. Use StrictMath Haversine with Earth radius 6371 km. Lowest score wins, with lexical UUID ascending for ties. The default score is 0.60 × distance / radius + 0.40 × active / capacity. Manual selection can override ranking with a reason but cannot bypass eligibility. Registration commits before matching. A failed eligibility request defers dispatch.

At READ COMMITTED every command acquires the same MySQL dispatch row FOR UPDATE before replay lookup and mutation. The nullable unique slot protects each complaint. Conditional updates and checks bound worker counts. Reassignment releases and reserves, records history and inserts the event in one transaction. This coarse lock and synchronous bounded Identity checks are suitable for small local fixtures. They limit throughput and cannot make an external revocation atomic with a local commit. Collection reads paginate in memory. Multi-node behavior, scale, outage recovery and rollback drills remain open.

## Security and delivery

The BFF strips browser credentials and relays server-held access tokens after checking the cookie session and CSRF. Identity performs opaque introspection for Civic actor requests and checks live restrictions. The dedicated machine client checks eligible worker grants. Reads scope citizens to their reports and workers to current assignments. Exact complaint locations require access. Worker points are never returned. A foreground request is one-shot. Going offline erases the point. No trail is kept in the worker table.

Images must match PNG or JPEG decoding, fit 5 MiB and decode within 12 million pixels. Quarantine is private, with no original filenames or original downloads. Evidence IDs are actor-bound, single-use and linked to a complaint or assignment. Before and after may not reuse identical bytes. The [evidence viewer](MEDIA.md) requires complaint access and a clean scan. Development validation establishes neither authenticity nor malware safety. Production needs storage and scanner validation, incident controls and retention decisions. Location and complaint retention beyond the approved worker setting require review. Do not enable production profiles or use real uploads.

See the [REST and event catalog](API_CONTRACTS.md). Each command needs an Idempotency-Key. A matching replay returns the stored receipt and a changed payload conflicts. The local relay uses persistent mandatory publication, publisher confirms and a durable civic.local-probe queue on civic.events. Backoff starts at five seconds and stops after five failed attempts. Unsent rows remain for investigation. Delivery is at least once. No consumer, reward issuance or notification workflow is included. Future consumers must deduplicate event IDs and business keys and reconcile sequence gaps.

## Verification

Use a disposable stack. Run the [Identity checks](../README.md) first. The Civic suite needs the same Playwright, Chromium, jsonschema, local mailbox and test administrator settings. Set CIVIC_MYSQL to the local MySQL container name. The script uses its local root environment through docker exec to advance deadlines and inspect constraints in the Civic database only. It creates synthetic users and records, changes an SLA override and restores the development default as a new revision. Do not run against a shared or production system.

```sh
./mvnw -o -am -pl services/identity-service,services/api-gateway verify
./mvnw -o -am -pl services/civic-service verify
(cd frontend && npm run build && npm test)
node scripts/check-design.mjs
python3 scripts/check-identity.py
python3 scripts/check-identity-oauth.py
python3 scripts/check-civic.py
```

The local run used JDK 21 and MySQL 8.4. Maven passed seven Identity, one gateway and five Civic tests. Vite built and all seven existing React tests passed. Both Flyway versions succeeded on H2 and MySQL. Sixteen earlier synthetic objects moved to private files during the V2 startup. No production system was involved.

| Scope | Exercised locally |
|---|---|
| FR-02-01–04 | Replay and payload conflict, required coordinates and categories, user isolation, private file claims, invalid and oversized content, filters, timeline, cancellation, priority, SLA overrides and both deduplicated stages |
| FR-03-01–04 | Ineligible, stale, restricted, offline and out-of-area candidates, deterministic ties, successful queueing, scheduled retry, reasoned reassignment and capacity release. Three simultaneous commands for one complaint returned one 200 and two 409 responses. Four more commands for the remaining two worker slots returned two 200 and two 409 responses. |
| FR-04-01–05 | Simulated foreground geolocation, offline clearing, scheduled expiry, assignment ownership, missing evidence, duplicate start, photo reuse, resolution, confirmation replay, disputes, flags, administrative close and reopen, eligible timeout and exclusion from verified metrics |
| Browser | Chromium through Vite and the BFF. Rendered 360 px citizen submission with image, filtering, details and cancellation, worker location controls and administrator form visibility. Other operations exercised via authenticated browser requests. |

Clock-sensitive checks advance synthetic database timestamps. They do not wait 48 hours. No full browser matrix, accessibility certification, malware release, downstream consumption, production load, multi-node test or broker failure drill was performed. The build reported nonfatal bundler warnings. Storage constrained the run to three reused containers with host applications.

The final Chromium run passed all 23 Civic operation success schemas with negative status checks. An earlier rerun exposed stale list selection while filtering. The UI now ignores superseded refresh completion and the test waits for the filter response and selects the new reference. The design checker passed 141 operations across 68 functional requirements. Swagger Parser and both Civic Mermaid diagrams also parsed. An isolated production-profile start with migrations disabled exited 1 at the local-only guard.

Across all synthetic runs the outbox held 87 confirmed events with zero failed attempts. A temporary AMQP probe compared all 87 distinct message IDs, routing keys, correlation IDs and JSON bodies to the stored envelopes and requeued them. Counts were 34 submissions, 17 assignments, four reassignments, 12 resolution submissions, eight verified closures, four disputes and eight SLA events. All 55 evidence rows had private keys and no remaining image blobs. No worker count differed from its active slots. These totals include exploratory runs and are not expected counts for a fresh installation.
