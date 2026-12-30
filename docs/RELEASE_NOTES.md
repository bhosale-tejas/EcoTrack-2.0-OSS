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

Private previews remain blocked without a clean scan. Payments, AI, vector retrieval, rewards and outbound delivery use mocks, simulations or disabled adapters. No real payouts, certified carbon accounting or external delivery are promised. Native Windows verification, Java advisory clearance, hosted CI, provider interoperability, privacy review and recovery drills remain open.

See [security reporting](../SECURITY.md) for confidential disclosures.
