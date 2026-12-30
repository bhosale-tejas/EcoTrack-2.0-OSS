# Source preview scope

EcoTrack 2.0 v0.1.0 is an independent source snapshot for local evaluation. The [MIT licence](../LICENSE) covers original owner-controlled code. The original developer confirmed independent development of the earlier Flutter project. This distribution contains the web platform and no legacy application or user database. See the [third-party register](../THIRD_PARTY_NOTICES.md) and [component inventory](DEPENDENCY_INVENTORY.md).

## Distribution boundary

Only tracked source, build definitions, wrapper scripts, fixture resources, documentation and notices belong in the release. Obtain third-party libraries and infrastructure independently. No container images, dependency caches, bundled JavaScript, compiled Java archives, private keys or local state are supplied.

* Keep wrapper headers, Apache terms and applicable notices. The default dependency on Redis 7.4 has non-OSI terms. The project licence does not license Redis or Docker Desktop. Check their terms before use.
* No Connector/J binary is distributed. Before shipping a combined binary or image, review the Universal FOSS Exception, other applicable copyleft conditions, component notices and any source-offer obligations. Binary distribution has not been cleared.
* The regional catalogue uses independently generated synthetic examples. The historical external screening list and the battery article summaries are excluded. Attribution notices remain for provenance and do not indicate inclusion of those datasets.
* Start from fresh local state. The EcoMate seed migration differs from the development database. Never bypass Flyway validation or reuse an existing schema. Do not mix factor histories or assume equivalent password-list coverage.

## Evidence and limitations

The [release notes](RELEASE_NOTES.md) describe focused checks and unresolved acceptance scenarios. Earlier commit IDs in engineering records are historical references. No previous branch, tag, commit or pull request is needed to build this snapshot. Development and testing do not establish public adoption, external review or program eligibility.

Before publishing, enable and privately test [vulnerability reporting](../SECURITY.md), designate independent conduct contacts, inspect the exact source archive and verify the candidate with CI and native Windows setup. Retain the production lock. Live provider integrations, authoritative Indian factors, production security review and operational recovery remain separate release gates.

## Java dependency review after the initial snapshot

GitHub reviewed Maven advisories reproduced 16 distinct matches in the initial runtime inventory. Identity's bcprov-jdk18on 1.83 accounted for two critical, three high and one medium. RabbitMQ amqp-client 5.27.1 accounted for four high, five medium and one low. These are package matches. Application exploitability was not assessed.

Identity now uses the Gateway's existing 1.85.2 version. The Spring Boot parent property selects amqp-client 5.39.0 for all eight messaging services. The advisory API returned zero matches for each replacement. Recheck before release with a fresh build directory because incremental packaging retained stale libraries during verification. Inspect BOOT-INF/lib in the packaged applications and run the workflow's independent OSV check. This review excludes build plugins and infrastructure images.
