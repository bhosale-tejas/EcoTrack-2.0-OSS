# EcoTrack 2.0 v0.1.0 · development preview

Source only. The [MIT licence](../LICENSE) covers original EcoTrack code. Review [third-party terms](../THIRD_PARTY_NOTICES.md) before redistribution. This preview is intended for synthetic local evaluation. Production activation remains disabled.

## Getting started

Use a new environment with no existing EcoTrack volumes, databases, issuer keys or local settings. Follow the [Windows setup guide](LOCAL_SETUP_WINDOWS.md) for the full stack or the [standalone Identity guide](IDENTITY_QUICKSTART.md) for a smaller Linux setup. No paid API credentials are needed.

Try a citizen complaint, worker resolution and verified reward. Explore a multi-vendor mock checkout, campaign verification and administrative reporting. The React client serves four roles through one Gateway and nine business services.

## Preview data

* Both carbon regions use synthetic fixtures. FR and IN are separate. Neither provides authoritative factors or certified credits.
* EcoMate retains multilingual classification and the project glossary. It has no approved battery article in this preview. A missing source must produce no citation.
* Identity uses synthetic screening fixtures alongside the existing password policy. Supply a vetted private blocklist for stronger coverage. No breached-password corpus is included.
* The EcoMate seed migration is specific to fresh installations. Do not upgrade an earlier deployment with this archive.

## Verification and limitations

Fourteen focused Java tests across Identity, EcoMate and Carbon, five Carbon frontend tests and seven serialized Carbon API samples passed on Linux. The [historical acceptance report](FINAL_ACCEPTANCE.md) covers all 12 modules and 199 API operations before these fixture changes. The full suite was not repeated on this snapshot.

| Requirement | Remaining evidence |
|---|---|
| FR-01-05 | Authorized seller-document preview with a trusted scanner |
| FR-02-02 | Authorized Civic evidence preview with a trusted scanner |
| FR-12-05 | Fresh successful knowledge publication over HTTP in an isolated environment |

Private previews remain blocked without a clean scan. Payments, AI, vector retrieval, rewards and outbound delivery use mocks, simulations or disabled adapters. No real payouts, certified carbon accounting or external delivery are promised. Native Windows verification, provider interoperability, privacy review and recovery drills remain open.

## Dependency fixes and release checks

Identity now uses Bouncy Castle 1.85.2 and eight services use RabbitMQ Java client 5.39.0. The [dependency review](OPEN_SOURCE_READINESS.md) reproduced 16 earlier matches and found none across 146 packaged runtime coordinates after the updates. This is a point-in-time GitHub advisory check. Independent OSV verification remains pending. Build from a clean directory to avoid stale packaged libraries.

The remediation passed 78 affected service tests and four shared media tests. A separate local check with RabbitMQ 4.4.2 verified binding, publisher confirmation, delivery, requeue, flagged redelivery, acknowledgement and an empty temporary queue. Full application event replay and broker outage recovery were outside this check.

Hosted CI remains unverified because free runner usage could not be confirmed. Before distribution, verify the final archive and arrange a confidential reporting route. [GitHub private reporting](https://github.com/github/docs/blob/main/data/reusables/gated-features/private-vulnerability-reporting.md) requires a public repository. Follow the [security policy](../SECURITY.md) and withhold sensitive details until a private route is confirmed.
