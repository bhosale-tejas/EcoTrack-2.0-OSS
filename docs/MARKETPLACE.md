# Green Marketplace · MOD-05

## Local setup

Use the [local stack](../README.md), Java 21, UTC, MySQL 8.4 and synthetic accounts. In the existing loopback MySQL instance create an empty ecotrack_commerce database and a commerce_dev user with schema and data privileges limited to it. Generate a new secret outside the repository. Export COMMERCE_DB_PASSWORD in the Commerce process only. The JDBC default uses port 13306. Point MARKET_IMAGES at a persistent private directory outside the web root. The default under target is disposable.

Configure the [Commerce mock keys and broker](ORDERS.md) before launch. Build the updated Identity and Gateway alongside Commerce. Restart Identity and Gateway. The first local operator receives market.moderate. To extend an existing synthetic permission administrator once, set BOOTSTRAP_ACCOUNT_ID to its UUID and pass -Diam.upgradeMarket=true before -jar on that Identity launch only. Remove the bootstrap settings on subsequent launches. The operation preserves existing grants and writes an audit record.

```sh
./mvnw -am -pl services/identity-service,services/api-gateway,services/commerce-service verify
java -jar services/commerce-service/target/commerce-service-0.1.0-SNAPSHOT.jar
```

Check localhost:9083/actuator/health. The BFF reaches Commerce on 8083. Use http://localhost:5173 and choose a role from the profile. A seller needs an approved Identity application. Use synthetic images only.

## Workflows and guarantees

| Requirement | Behavior |
|---|---|
| FR-05-01 | Sellers manage their own categories, product details, up to eight ordered previews, price, physical stock and low-stock threshold. Active products prevent category archival. A product edit can send version to reject stale changes. The UI sends it. |
| FR-05-02 | Citizens browse active listings. Search title, description and category. Combine category, effective INR range and available or on-offer filters. Sort by creation or price with UUID tie-breaking. Product details include available stock, ratings and eligible review lines. |
| FR-05-03 | Cart and wishlist use separate persistent buyer and product keys. Writes validate active products. Cart quantity must fit current unreserved inventory. Wishlist can retain sold-out items. Reads recalculate current prices and show invalid lines. No stock is reserved. MOD-06 revalidates at checkout. |
| FR-05-04 | Sellers schedule or cancel fixed discounts. Intervals include start and exclude end, use UTC and cannot overlap. Positive INR discount cannot exceed base price. Reviews require an eligible delivered line for the same buyer and product, exclude self-review and permit one rating from 1 to 5 per line. Set market.reviews-enabled=false to stop submissions. Only approved reviews contribute to the public rating inside the authenticated catalog. |
| FR-05-05 | Seller inventory flags available quantities at or below the seller threshold, initially five. Alerts appear on the dashboard. Monthly INR totals sum non-revoked delivered line amounts and show units and line counts for that seller only. They do not compute tax, payment or settlement. |

Commerce validates live role and permission through the Identity internal actor endpoint, which introspects the bearer. The browser sends the gateway session and CSRF header. Account and seller IDs come from the authenticated actor. Moderation requires market.moderate, a reason and separation from the author and seller. Writes lock a local database row and record transactional idempotency receipts plus audit entries. This simple development lock limits throughput. No Marketplace broker event is defined in the approved catalog. MOD-06 owns order and payment events.

Uploads are limited to 5 MiB. The local adapter checks JPEG or PNG content and dimensions, discards the original and re-encodes a preview of at most 1024 pixels per side. Only the owner can read unattached previews. Citizens may access previews attached to active listings. The [media journal](MEDIA.md) supports rollback cleanup and optional unattached expiry. Production storage and scanning validation remain open. API and UI use local/test profiles only.

## Verification and boundaries

Run `python3 scripts/check-market.py` using the same environment as [Identity](IDENTITY.md). on disposable data. The suite checks out, captures a mock payment, delivers the item and verifies review eligibility and sales before and after return and refund.

Owner review remains open for operational discount rules, review timing and refund eligibility, moderation and appeals, stock notification channels, media controls and sales reporting conventions. Checkout, reservations, tax, payment, fulfillment, settlement and the live delivery feed remain outside MOD-05.

## Local verification · 2026-12-23

- `./mvnw -o -pl services/commerce-service verify` packaged Commerce. After adding focused tests, `./mvnw -o -pl services/commerce-service,services/api-gateway,services/identity-service,services/civic-service test` passed 18 tests (Commerce 5, Gateway 1, Identity 7, Civic 5). MySQL initially rejected a column-level cross-column stock check. The final table-level constraint and Flyway V1 succeeded on MySQL and H2.
- `npm run build` and `npm test` from frontend passed with seven tests. The build still warns about bundle size and library directives.
- `python3 scripts/check-market.py` exercised all 26 Marketplace operations through Chromium. JSON request and success response schemas were checked where applicable, including nullable cursor handling. The preview check read PNG bytes. Negative cases checked HTTP status. Two approved sellers and a citizen exercised isolation, price and stock validation, stale versions, replay, revocation of delivered facts, moderation, monthly analytics and soft archive. A new browser context recovered cart and wishlist. Rendered checks covered category and product creation with an image, low-stock alert, mobile search, product detail, quantity, subtotal and removal. A form timing issue was addressed by preventing overlapping actions while saving.
- Identity browser and OAuth checks passed. After a Vite reload interrupted an earlier Civic run, the final unchanged frontend passed all 23 operations in `python3 scripts/check-civic.py` including MySQL races. `node scripts/check-design.mjs` and Swagger Parser validated the design and specification with 150 operations. All existing operations outside FR-05 retained their schemas. Database checks found no stock violations, cross-seller image links, mismatched review buyers or duplicate basket keys.
- No live purchases, payment integrations, production scanning, external notification delivery, load tests or deployment were exercised.
