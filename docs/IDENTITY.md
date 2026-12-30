# MOD-01 · Local Identity and Access Management

Use the [local setup](../README.md) with synthetic accounts and documents. No third-party mail or production authentication is enabled. This milestone covers Identity, the BFF and their React screens. Domain portals beyond account management are shells.

## Browser and service boundaries

1. React uses same-origin gateway routes under /api/v1/identity. For writes it reads GET /api/csrf and returns the supplied header and a fresh Idempotency-Key. Spring protects the login form separately. The BFF strips incoming authorization and cookies before forwarding requests to Identity.
2. GET /oauth2/authorization/eco initiates OIDC with S256 PKCE. Spring handles /login/oauth2/code/eco. The browser receives a Secure, HttpOnly, SameSite=Lax ECO_SESSION cookie. Access and refresh tokens stay server-side. Redis contains sensitive BFF session material and requires isolation.
3. Identity accepts opaque bearer access tokens for protected APIs. It uses authenticated introspection, checks current restrictions and resolves permissions and object ownership at request time. Its stateless bearer API does not trust a browser session. The identity-reader machine client has identity.check scope and cannot read user profiles.
4. A successful role change selects one granted role for that authorization. Administrator actions require explicit grants. The operator bootstraps the first verified administrator by UUID. Further grants require authorized administrative review, with separate permission delegation and no self-delegation.
5. Logout revokes the grant and invalidates the BFF session. Password reset and restriction revoke applicable authorizations. A stale browser cookie cannot restore a revoked authorization. The UI clears private data on expiry and discards late refresh responses.

## Requirement evidence

| Requirement | Local verification |
|---|---|
| FR-01-01 | Real registration and verification forms, normalized duplicate with uniform response and one message, privileged-role injection denied, unverified login denied, expired and reused codes rejected |
| FR-01-02 | Argon2id, long passphrase, bounded backoff, CSRF, login, logout, reset, expired and single-use challenges, access lifetime, S256, refresh rotation, family revocation and session timeout logic |
| FR-01-03 | Multiple grants, worker and admin selection, denied unauthorized roles, revoked permissions and stale review state |
| FR-01-04 | Controlled bootstrap, worker-only invitations, single-use acceptance, denied citizen provisioning and delegated admin grant |
| FR-01-05 | Synthetic PNG upload, invalid content and foreign document denied, one grant on approval, duplicate decision conflict and no grant on rejection. Reviewers see metadata only while content is quarantined |
| FR-01-06 | Profile ownership, address creation and retrieval, denial under live restrictions, scoped admin actions and permission revocation |

## Storage and delivery

[Migration V1](../services/identity-service/src/main/resources/db/migration/V1__identity.sql) creates the Identity tables. [Migration V2](../services/identity-service/src/main/resources/db/migration/V2__delivery.sql) adds delivery retries. Flyway applied both on MySQL 8.4.13, despite its warning about a newer server than the verified 8.1 baseline. Test runs also migrate H2 in MySQL mode. No other service database is accessed.

Role grants and restrictions append audit and outbox records in local transactions. The opt-in local relay uses persistent messages, mandatory routing and publisher confirms. After five failed attempts an event stays unsent for investigation. The durable identity.local-probe queue is a test destination. Delivery is at least once and no downstream consumer is implied. Review unsent rows before any authorized replay.

## Reproduce the checks

Run from the repository root. The browser tests require Playwright, Chromium, jsonschema, a private MAIL_DIR and disposable TEST_ADMIN_EMAIL and TEST_ADMIN_PASSWORD as described in the README. The OAuth check additionally requires Authlib with HTTPX and the BFF_SECRET belonging to the local client. Never print tokens, mailbox contents or environment values.

```sh
./mvnw -o -am -pl services/identity-service,services/api-gateway verify
(cd frontend && npm run build && npm test)
node scripts/check-design.mjs
python3 scripts/check-identity.py
python3 scripts/check-identity-oauth.py
```

Omit Maven's offline flag on a first build. The browser suite checks selected JSON requests and success responses against the OpenAPI schemas and checks negative status codes. Use --negative-only to run only the additional negative scenarios. No exhaustive validation of every error envelope, media variant or non-Identity endpoint is claimed. The separate OAuth test exercises the local confidential client with a synthetic account, then verifies that a retired refresh token invalidates the replacement family.

## Development limits and release gates

- Use HTTP only on local loopback. JDBC grants, file-backed signing keys and ADMIN step-up are described in [security hardening](SECURITY_HARDENING.md). Production remains blocked.
- Password screening combines local policy with 64 synthetic role-based test digests. No external password corpus is included. Supply IAM_BLOCKLIST for an additional private line-separated denylist. Coverage is limited. Argon2id is used for account passwords.
- Seller PDF, JPEG and PNG files are parsed and quarantined. The [private preview](MEDIA.md) requires a fresh clean scan. Original downloads stay blocked. Use only synthetic documents. Never make real approval decisions from metadata alone.
- The local file mailbox is for tests. Production mail, retention periods, legal holds, safe deletion, and a reliable delivery and recovery process need review. Development audit logs are not tamper-proof.
- Browser checks covered the running local stack. Backoff and timeout boundaries were exercised in isolated automated tests. There was no eight-hour soak, multi-node concurrency test, broker outage drill or production performance assessment.

## MOD-12 changes

Worker invitations now require a reason of 1–191 characters with non-whitespace content. The updated form and contract reject a missing reason. Identity migration V4 adds nullable prior and next state fields for subsequent invitations, role grants, permission replacement, restrictions and seller decisions. Existing history is preserved. See [Administration](ADMINISTRATION.md) for scoped directory and policy access.

## Local issuer checks

Identity validates opaque access tokens directly against live grants under AD-006. See [security checks and performance evidence](MARKETPLACE_PERFORMANCE.md).
