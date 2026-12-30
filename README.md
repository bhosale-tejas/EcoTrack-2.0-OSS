# EcoTrack 2.0

EcoTrack is a local development platform for reporting civic problems, coordinating field work and tracking environmental actions. A citizen can submit a complaint, a worker can document its resolution, and a verified closure can trigger a simulated reward and an inbox update.

**v0.1.0 development preview · source only.** Original EcoTrack code is licensed under [MIT](LICENSE). Third-party materials retain [their own terms](THIRD_PARTY_NOTICES.md). Use synthetic data only. No paid credentials are needed.

Start with new local databases, volumes and credentials. This source snapshot has its own initial data. Never apply it to another EcoTrack installation. See the [release notes](docs/RELEASE_NOTES.md) before setup.

## Explore the four portals

| Portal | Example workflows |
|---|---|
| Citizen | Track complaints, shop, ask EcoMate, estimate emissions and join campaigns |
| Worker | Set availability, review assignments and submit evidence |
| Seller | Manage products, inventory, fulfillment and sales reports |
| Administrator | Review cases, moderate content, manage policies and export scoped reports |

React and TypeScript share a Spring Boot API Gateway. Identity, Civic, Commerce, EcoMate, Carbon, Rewards, Community, Notifications and Admin Analytics own separate MySQL schemas. Redis stores gateway sessions and shared request counters. RabbitMQ carries versioned events between services. See the [architecture](docs/ARCHITECTURE.md), [API contracts](docs/API_CONTRACTS.md) and [12 modules and 68 requirements](docs/TRACEABILITY.md).

## Start locally on Windows

From a checkout containing this README, use PowerShell with Git, JDK 21, Node 24, npm 11 and Docker Desktop running Linux containers with Compose v2. Review the [Windows guide](docs/LOCAL_SETUP_WINDOWS.md) for ports, credential storage and troubleshooting. First setup downloads dependencies and creates private development settings.

~~~powershell
.\scripts\local.ps1 setup
.\scripts\local.ps1 start
.\scripts\local.ps1 status
Start-Process 'http://localhost:5173'
~~~

Use localhost consistently. Create a synthetic citizen and verify it using the private local mailbox. Follow the Windows guide for the first administrator, MFA enrollment, worker invitations and seller approval. Stop with `.\scripts\local.ps1 stop`. Preserve the local state directory. Native Windows validation is pending.

For a smaller Linux environment see [standalone Identity](docs/IDENTITY_QUICKSTART.md). To check the design and launcher without starting services, run these commands at the root.

~~~sh
node scripts/check-design.mjs
node --test scripts/windows/stack.test.mjs
~~~

## What has been verified

[Earlier system testing](docs/FINAL_ACCEPTANCE.md) recorded successful business responses on 196 of 199 operations. Private seller documents and Civic evidence require a trusted scanner. Fresh EcoMate knowledge publication still needs an isolated HTTP fixture. Payments, inference, delivery and incentives use development substitutes. Indian carbon factors are synthetic. The France catalogue contains synthetic regional test cases. Production activation remains blocked.

Read the [preview notes](docs/RELEASE_NOTES.md), [readiness review](docs/OPEN_SOURCE_READINESS.md), [third-party notices](THIRD_PARTY_NOTICES.md), [contribution guide](CONTRIBUTING.md), [conduct policy](CODE_OF_CONDUCT.md) and [security policy](SECURITY.md). No affiliation, adoption or program acceptance is implied.
