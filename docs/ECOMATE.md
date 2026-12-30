# EcoMate · MOD-07 local checkpoint

The default configuration uses deterministic mocks and local retrieval. The optional provider configuration below was verified with simulated responses only. Its answers demonstrate retrieval and classification. They do not establish local disposal rules.

## Local setup

1. Follow the [Identity setup](IDENTITY.md). On loopback MySQL 8.4 port 13306 create ecotrack_ecomate with utf8mb4 and a dedicated ecomate_dev account restricted to that database. Provide ECOMATE_DB_PASSWORD only to EcoMate. Use UTC. [Flyway](../services/ecomate-service/src/main/resources/db/migration) applies V1 through V4 on startup.
2. Build Gateway, Identity and EcoMate using the repository wrapper and Java 21. Start the three application jars locally and run the React client. EcoMate listens on 8084 with health on 9084. Browser traffic goes through the authenticated BFF on 8080. All writes require CSRF and Idempotency-Key. EcoMate introspects the actor through Identity on every request.
3. A new local bootstrap operator receives ai.manage. An existing synthetic permission administrator can use BOOTSTRAP_ACCOUNT_ID and -Diam.upgradeAI=true for one Identity startup. Remove both afterwards. Administrative requests require ADMIN plus ai.manage. Citizen conversations, message history, classification and feedback are ownership scoped. Administrators receive aggregate metrics without other users' conversations.
4. Choose Citizen or Administrator and open EcoMate. A citizen can create or resume a thread, ask about a material, try “more” or “why?”, rate answers, or identify items. The latest category supplies bounded follow-up context. Locale is fixed per thread. Synthetic classification creates a separate history entry. Admins can publish the next reviewed paper edition, version a prompt, run a fixture and set quotas for new daily periods.

## Materials

The following two local glossary editions describe this application’s classification convention. Hindi and Marathi use translated summaries.

1. Paper and cardboard belong to the PAPER group in EcoMate.
2. EcoMate groups paper and cardboard together. Classification alone cannot determine local recycling eligibility.

Battery classification remains available. The preview includes no third-party battery guidance. With no matching approved local knowledge, EcoMate must return its missing-guidance response without a citation.

The local retriever matches material and locale, selects the latest published revision, checks its SHA-256 digest and records evidence IDs on the reply. A deterministic formatter combines only validated categories, retrieved text and a missing-local-evidence notice. Empty results include no fabricated source. A replaceable vector adapter accepts an encoder and nearest-neighbor index and intersects candidate IDs with current curated evidence. Vector integration was tested with synthetic HTTP responses.

## Mock and safety boundaries

- English text uses the text mock first. The multilingual vision mock supports English, Hindi and Marathi, image markers and text fallback. Each eligible provider gets at most two attempts for transient failures. Invalid structure, unknown labels and out-of-range confidence cannot supply free-form advice. Low confidence below 0.70 prompts clarification. A database lock serializes reservation and final writes. Inference and retrieval run between transactions.
- Text supports paper, glass, plastic, organic material and batteries, separated by commas or supported conjunctions. Input is normalized and capped at 500 characters. Common contact details, prompt overrides, URLs and controls are rejected. This heuristic cannot remove all personal information. Use synthetic text only. No tools or arbitrary model-generated links are executed.
- The [shared upload guard](MEDIA.md) applies without persistent image storage. Upload PNG or JPEG up to 5 MiB, 4096 pixels per dimension and four million pixels in total. Decoder type must match MIME. Use at most three owner-bound tokens per classification and six outstanding tokens per account. Tokens expire after ten minutes and are purged on upload. Raw files and metadata are not persisted by the service. Test swatches use exact opaque RGB values 129ade for paper, 38b972 for glass and de8512 for plastic. Each distinct swatch yields a class. In mock mode ordinary images return uncertainty. No real image recognition or object counting was evaluated.
- The default quota is 20 reserved inference requests per account per UTC day, including evaluations. New period ceilings accept 1–100. Reserve before invoking the provider. Invalid input rolls back before dispatch. Once reserved, uncertain calls retain the quota unit. Replays reuse the committed response. Prompt revisions are recorded and supplied as input. Mocks do not interpret arbitrary template instructions. Mock token counts are estimates with zero cost. The four fixed fixtures measure category agreement only.
- Messages, receipts, audit records and metrics remain in the disposable database. No scheduled retention purge is enabled. The test harness changes the global quota temporarily, publishes reviewed content and records prompt revisions. Run it only on an isolated stack with a fresh operator quota.

## Verification

Run the following from the repository root with the Identity browser-test environment, Chromium, a synthetic administrator, the services and Vite running.

```sh
./mvnw -o -am -pl services/ecomate-service,services/identity-service,services/api-gateway,services/commerce-service verify
(cd frontend && npm run build && npm test)
node scripts/check-design.mjs
python3 scripts/check-ecomate.py
```

Offline Maven requires the previously populated dependency cache. The first integration pass exercised 14 successful operations. Replays after the last available publication exercise 13 successful operations plus rejection of the already published revision. The browser checks use two citizens and one administrator. They cover CSRF, account isolation, replay, grounded history, missing evidence, invalid files, image token theft, all three languages, quota exhaustion before another call, mobile chat, classification and admin evaluation. Full Civic, Orders and Marketplace browser suites were not rerun for this checkpoint.

## Pending owner decisions

| Area | Recommendation for evaluation only |
|---|---|
| Inference | Compare a small multimodal OpenAI model and Google Gemini Flash on reviewed multilingual and hazardous examples. Require regional processing, no training on customer data, approved costs and explicit fallback consent. |
| Embeddings and retrieval | Benchmark a self-hosted multilingual E5 encoder and a private Qdrant collection. Keep MySQL authoritative for publication and deletion. Confirm architecture and hosting before adding infrastructure. |
| Limits | Start a pilot at 20 requests daily per account, five image requests daily and a separate administrator evaluation budget. Set a hard spend cap and per-minute abuse limits before any paid use. |
| Retention | Discard raw images after processing. Propose 30 days for chat, feedback and request receipts, 90 days for pseudonymous usage and one year for privileged audit. Confirm consent, export, deletion, backups and applicable legal obligations first. |
| Evidence | Approve jurisdiction-specific sources, translations, review ownership, refresh intervals and measurable safety thresholds before real guidance. |

The final four-service Maven run passed 24 tests with none skipped, including eight EcoMate tests. The production frontend build passed with module directive warnings and nine frontend tests passed. The design checker counted 158 operations and 68 requirements. MySQL required a table-level quota constraint during initial setup. The empty partial schema was isolated under eco7_failed_initial before the corrected V1 and V2 were verified.

## Synthetic provider integration

This checkpoint did not activate an external service. The following configuration describes the server boundary for a future authorized synthetic test. Keep credentials in the server environment only. Leave all settings unset for local mock mode. Production pricing, models, retention and hosting are pending decisions.

| Environment variable | Meaning |
|---|---|
| ECOMATE_PROVIDERS | Default mock. For explicit routing use openai or gemini, or an ordered comma-separated pair without spaces. No implicit cross-provider or mock fallback. |
| ECOMATE_SYNTHETIC_ONLY | Must be true for remote inference or vector retrieval. Never supply customer data. |
| ECOMATE_FIXTURE_SHA256 | Comma-separated SHA-256 digests of preapproved synthetic examples only. Hash normalized UTF-8 text or prompt templates and exact image bytes. Four built-in evaluation texts and two original templates are permitted without additional digests. |
| ECOMATE_OPENAI_KEY, ECOMATE_OPENAI_MODEL | Server credential and multimodal Chat Completions model supporting JSON object output. Storage disabled in request. |
| ECOMATE_GEMINI_KEY, ECOMATE_GEMINI_MODEL | Server credential and bare model ID for generateContent with JSON response MIME. |
| ECOMATE_VECTOR | Default false. True requires both private services. |
| ECOMATE_EMBED_URL, ECOMATE_EMBED_KEY, ECOMATE_EMBED_MODEL, ECOMATE_EMBED_DIMENSIONS | Private HTTPS origin using an IPv4 loopback or RFC 1918 literal, bearer credential, served multilingual embedding alias and dimension from 1 to 4096. The server must implement /v1/embeddings and report total tokens. |
| ECOMATE_QDRANT_URL, ECOMATE_QDRANT_KEY, ECOMATE_QDRANT_COLLECTION | Private HTTPS origin under the same restrictions, read-only API key and pre-indexed collection. Use trusted certificates valid for the configured IP. |
| ECOMATE_OPENAI_INPUT_PER_MILLION, ECOMATE_OPENAI_OUTPUT_PER_MILLION | Required nonnegative USD prices per million tokens for that route. Gemini uses the same suffixes with ECOMATE_GEMINI. Embeddings use ECOMATE_EMBED_INPUT_PER_MILLION. |

Use an independently provisioned collection whose point IDs are the approved MySQL knowledge UUIDs. Encode reviewed passage text with the same model, dimensions and compatible passage prefix. The query uses the localized category label with the prefix “query: ”. Request three IDs per distinct known category. Rebuild the index after approved revisions. The adapter does not create infrastructure or modify the index. Stale, unrelated and wrong-language hits cannot supply evidence. Model output and Qdrant payloads never supply guidance. Citations come from the latest checksum-validated MySQL passage at finalization. Missing evidence yields the existing localized notice. Malformed vectors or an unavailable index fail closed.

### Transaction and privacy rules

1. Validate ownership, locale, inputs, prompt and synthetic eligibility. Reserve one UTC daily quota unit, consume one-use uploads and commit the actor-scoped receipt and job together. Only one active job can write a thread. Remote image mode re-encodes approved fixtures to metadata-free PNG at most 512 pixels per side. A process-local cache holds at most 24 fixtures for up to ten minutes of use. Restart requires a fresh upload.
2. Run remote calls without an active database transaction. Use a three-second connection timeout, eight-second request timeout, no redirects and at most two attempts per eligible inference provider for transient failures. Retrieval has no automatic retry. Only the latest category supplies prior context. Structured responses permit one to twelve category and confidence pairs. Refusals stop routing. Invalid structure cannot generate guidance. The local formatter owns the final answer.
3. Record remote attempts before dispatch. Report known input and output usage, including rejected structured responses when counts are available. Gemini output is total less prompt tokens. Cost uses configured rates to nine decimal places. Unknown charges remain separate from known sums. Provider invoices, cached-token discounts and model-specific rates require reconciliation before any paid use.
4. Finalize messages, classifications, citations or evaluations and the replayable result under a short lock. Same-key replays return completed results. Conflicting or incomplete requests receive 409. Expired reservations become UNCERTAIN on a one-minute sweep after a 180-second lease. Failures retain the quota unit and release the thread. Do not automatically rebill or reissue uncertain calls. Review job and attempt IDs against provider usage before resolving disputed charges. This is local accounting, without automatic external billing reconciliation.

### Focused evidence · 2026-12-29

- `./mvnw -o -pl services/ecomate-service test` passed 18 tests with no skips. Ten adapter tests used synthetic provider response bodies and H2 in MySQL mode with migrations V1–V4. Transport assertions required a committed reservation and no active transaction. Cases included duplicate requests during inference, replay after service reconstruction, orphan expiry, quota rejection, two timeouts followed by explicit fallback, unknown charges, refusal without usage, hostile JSON, image ownership, both multimodal payloads, wrong-locale candidates and admin evaluation isolation.
- From frontend, `npm test -- src/features/ecomate/EcoMate.test.tsx` passed two tests and `./node_modules/.bin/tsc --noEmit` passed. The browser script was updated for the revised confidence label but was not executed.
- `node scripts/check-design.mjs` initially rejected Markdown fragment links. File links passed traceability, local link and FK ownership checks across 196 operations.
- Still required before acceptance are MySQL migration and concurrency checks, authorized synthetic provider trials, a populated private vector collection, real multilingual quality and safety evaluations, billing comparison and owner approval of data residency, retention and budgets. No external requests, model downloads or infrastructure changes were needed for these tests.
