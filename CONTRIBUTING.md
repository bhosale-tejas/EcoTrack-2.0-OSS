# Contributing to EcoTrack

Original code is covered by the [MIT licence](LICENSE). Check the [third-party register](THIRD_PARTY_NOTICES.md). Discuss substantive contributions with a maintainer before submitting. Contribute only material you have permission to share under the applicable terms. Use [private reporting](SECURITY.md) for security issues and follow the [conduct policy](CODE_OF_CONDUCT.md).

## Work on a change

1. Reproduce the problem using [synthetic development data](docs/LOCAL_SETUP_WINDOWS.md). Check [decisions](docs/DECISIONS.md), [requirements](docs/REQUIREMENTS.md) and [repository instructions](AGENTS.md). Identify the module and requirement IDs.
2. Branch from the maintainer-designated revision. Keep one concern per change. Discuss architecture, new dependencies, data rights and API changes first.
3. Preserve schema ownership, immutable migrations, authenticated service calls, outbox deduplication and server-side authorization. Keep external providers off. Include negative tests for affected permissions and a regression for the original failure.
4. Update contracts, traceability, progress and changelog where relevant. Record authorship and licence evidence for code, generated changes, media and data. Review assisted work yourself.
5. Check the diff and staged files for personal data and secrets. Use the PR template. Include reproducible results and limitations. Never attach raw logs, dumps or private screenshots.

## Checks

Run the applicable commands from the repository root using JDK 21 and Node 24. On Windows use mvnw.cmd and npm.cmd. Replace the module selector for another service.

~~~sh
git diff --check
node scripts/check-design.mjs
node --test scripts/windows/stack.test.mjs
./mvnw -pl services/identity-service -am verify
(cd frontend && npm ci --ignore-scripts && npm test && npm run build)
~~~

The [CI workflow](.github/workflows/security.yml) runs full Maven verification and advisory checks. Python probes need jsonschema, OpenSSL and GnuPG on Linux. The OSV check needs outbound access. A failed lookup leaves Java vulnerabilities unknown.

Browser integration tests mutate disposable fixtures. Use a separate development stack, Python Playwright, Chromium, jsonschema and a dedicated synthetic account. Supply MAIL_DIR, TEST_ADMIN_EMAIL, TEST_ADMIN_PASSWORD and TEST_ADMIN_TOTP_SECRET privately for Identity. Space authenticator checks across fresh time steps and respect rate limits. See [acceptance evidence](docs/FINAL_ACCEPTANCE.md) for the scope. Never point these scripts at shared or production data.
