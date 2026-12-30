# Third-party notices and redistribution scope

This page identifies works used by EcoTrack. Each retains its own terms. The [MIT licence](LICENSE) applies to original owner-controlled EcoTrack work. The preview is source only. Do not bundle application archives, compiled JavaScript, container images, dependency caches, datasets or generated credentials.

## Code and visual assets

* Maven Wrapper 3.3.4 scripts carry Apache Software Foundation headers under [Apache 2.0](docs/notices/Apache-2.0.txt). Keep the headers. Include applicable licence text and preserve relevant notices in any redistribution. Maven itself is downloaded separately.
* Retain the bundled notices for [React and React DOM](docs/notices/react.txt), [React Router and React Router DOM](docs/notices/react-router.txt), [Lucide icons including Feather-derived icons](docs/notices/lucide-react.txt) and [MapLibre GL including earlier Mapbox and other components](docs/notices/maplibre-gl.txt). The lockfile's ISC label alone does not describe all Lucide artwork. Before distributing a browser bundle, collect the applicable transitive notices as well.
* The home illustration is inline SVG. The Civic map uses generated GeoJSON. No external tile set is included. Adding a tile service requires its own privacy, usage and attribution review. User uploads, synthetic screenshots and provider branding are outside any proposed code licence.

## Java, JavaScript and infrastructure

The [inventory](docs/DEPENDENCY_INVENTORY.md) covers packaged third-party Java libraries and npm lock entries. It excludes a complete build-plugin, CI action, operating system and container bill of materials. Metadata can omit embedded works. Preserve upstream copyright, patent, licence, modification and NOTICE obligations.

* Spring and many Java dependencies declare Apache 2.0. Review Logback's EPL/LGPL alternatives, Jakarta and Angus terms, RabbitMQ client alternatives and Bouncy Castle separately. Check MPL 2.0 obligations for Lightning CSS if redistributing it or modifications.
* MySQL Connector/J 26.10.0 declares GPLv2 with the [Universal FOSS Exception](https://oss.oracle.com/licenses/universal-foss-exception/). Confirm the intended combination and distribution qualify before shipping any linked or packaged artifact. MIT alone cannot relicense the connector.
* Compose references MySQL 8.4, RabbitMQ 4, Redis 7.4, Temurin and Node images. Users obtain those separately. Redis 7.4 uses RSALv2 or SSPLv1, neither OSI approved. Describe the default dependency accurately. See [Redis licensing](https://redis.io/legal/licenses/). An entirely OSI-licensed runtime would require a separately approved and tested alternative. Check image contents, distribution terms and Docker Desktop eligibility independently.

## Data and source material

* The preview excludes the corpus-derived password screening list. The [source notice](services/identity-service/src/main/resources/NOTICE.txt) and [associated terms](services/identity-service/src/main/resources/THIRD_PARTY_LICENSES.txt) are retained for historical attribution. The shipped screening examples are independently generated synthetic test data.
* No ADEME coefficients, Base Empreinte or Ecobalyse extracts are distributed. The [Nos Gestes Climat notice](docs/NOTICE_NGC.txt) is retained for attribution to earlier research. Both regional catalogues are synthetic fixtures.
* The preview excludes the Leeds article summaries and their translations. EcoMate retains the original project glossary and missing-guidance behavior.
* Provider names identify integrations. No sponsorship or trademark permission is implied. Review provider terms before enabling any remote integration.

The legacy Flutter application, private Git history and external datasets are outside this distribution. See [release scope](docs/OPEN_SOURCE_READINESS.md).
