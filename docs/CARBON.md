# Carbon management · MOD-08

Both the IN and FR regions use synthetic data. France is a separate regional test case. Never use these estimates for official reporting, credits or financial decisions.

## Local setup

Use the [Identity stack](IDENTITY.md), Java 21 and UTC. Create ecotrack_carbon in the disposable loopback MySQL 8.4 instance and restrict carbon_dev to that database. Set CARBON_DB_PASSWORD in Carbon only. The default port for MySQL is 13306. [Flyway V1](../services/carbon-service/src/main/resources/db/migration/V1__carbon.sql) initializes the ledger and six test factors.

Build Identity, Gateway and Carbon. For an existing synthetic permission administrator, set BOOTSTRAP_ACCOUNT_ID and pass -Diam.upgradeCarbon=true on one Identity launch. Remove the flag and bootstrap ID afterwards. New bootstrap administrators receive carbon.manage. Use the same BFF session, opaque introspection, write CSRF token and per-command Idempotency-Key as Identity.

Carbon defaults to loopback 8085 and management 9085. If 8085 is occupied, start Carbon with -Dserver.port=18085 and Gateway with -Dcarbon.port=18085. Only the loopback port changes. Use Open Carbon from the Citizen or Administrator dashboard.

To verify local delivery set CARBON_RELAY_ENABLED=true and CARBON_BROKER_PASSWORD for a separate carbon_dev RabbitMQ account on foundation at loopback 15673. Limit all three permissions to `^carbon\.(events|local-probe)$`. The relay uses mandatory persistent messages, publisher confirms and five attempts with backoff. Check unsent outbox rows before manual intervention. The probe queue is evidence of routing only. Delivery is at least once. [Rewards](REWARDS.md) deduplicates by event ID and assessment ID and awards XP only.

## Unit and source register

All Indian V1 fixtures use region IN, effective 2000-01-01, source Synthetic fixture v1 and direct multiplication. The date supports historical testing and does not represent a publication date. A factor is kg CO₂e per input unit.

| Activity | Input | Synthetic V1 | Required review |
|---|---|---:|---|
| Transport | km | 0.15 | Vehicle, mode, passenger occupancy and fuel boundary |
| Electricity | kWh | 0.70 | Grid region, reporting year, delivered energy losses and gas coverage |
| Cooking | kg LPG | 3 | Fuel composition, calorific basis and combustion gases |
| Food | meal | 1.5 | Diet mix, portions and lifecycle boundaries |
| Shopping | INR | 0.01 | India-specific spend model, price year and exclusions |
| Waste | kg | 0.4 | Composition and treatment pathway |

The [CEA baseline database](https://cea.nic.in/cdm-co2-baseline-database/?lang=en) and [IPCC 2006 Energy volume](https://www.ipcc-nggip.iges.or.jp/public/2006gl/vol2.html) returned HTTP 403 through this environment. The following is a provisional applicability review using secondary descriptions. No official coefficient was imported.

- A [CEA reference summary](https://github.com/ak9381/wattnot/blob/55f432807db760b6af61976f368ba0092dba2880/docs/SCI.md) describes the Indian weighted average in tonnes CO₂ per MWh. For location-based consumption, verify the applicable vintage and weighted average, distinguish project margins, and confirm whether conversion to delivered electricity and other gases is justified. A tonne per MWh is numerically a kilogram per kWh. CO₂ alone does not establish total CO₂e.
- An [IPCC stationary combustion implementation](https://github.com/OpenAMEE/datasets/blob/79c24242fa9d832ddc26f569423936d3db847e88/business/energy/stationaryCombustion/documentation.creole) describes Tier 1 energy-based factors. Verify net calorific values before converting fuel mass, then apply gas-specific factors and an agreed GWP horizon. Transport needs separate mobile combustion assumptions. National inventory methods alone cannot validate per-meal or per-rupee estimates. Waste needs the appropriate treatment methodology.

Access to the IPCC [Waste volume](https://www.ipcc-nggip.iges.or.jp/public/2006gl/vol5.html), India BUR4 via UNFCCC, MoSPI, PPAC, CPCB municipal waste and NITI ICED was also blocked (HTTP 403). Recheck primary editions, reuse terms and the six boundaries above before approving Indian data. Fuel statistics, national inventories and treatment shares alone cannot supply household lifecycle intensities.

## France · synthetic regional catalogue

Six preview-only coefficients use the sequence 0.1 through 0.6 in category order. They exercise unit conversion, dated publication, regional isolation and scenario arithmetic. They do not come from an external source. They are neither measurements nor recommended emission factors. The reference date is a test convention.

In Administrator → Carbon, review each candidate’s source, scope, date and coefficient. Supply a reason to publish the immutable candidate locally. Changes to a reference require a new catalogue revision and ID. Citizen → Carbon defaults to IN. Select FR only for regional fixture testing. A missing or unpublished factor blocks that category (HTTP 422 on submission of the activity). No substitution across regions. Each user can record only one region per month. FR records never trigger the IN eligibility policy.

## Assessment rules

- Record one aggregate per category per UTC calendar month from January 2000 through the current month. Use the selected regional units. Metres, watt-hours and grams convert by exact division by 1000 with matching activity qualifiers. Inputs requiring more than nine fractional places after conversion are rejected. Exclude meals, fuel, electricity and travel from shopping spend to avoid overlap. Self-reported quantities and boundaries cannot be independently verified.
- The same category and month replace a draft amount. Blank forms leave saved amounts intact. Finalization locks all recorded entries for that month, even if coverage is partial. Confirm only when complete. Earlier drafts retain the original factor until explicitly resaved. A new revision is append-only with actor, reason, source, methodology, inherited unit and region, first-of-month effective date and strictly increasing revision. Backdated revisions never rewrite saved assessments.
- Calculate quantity times the latest applicable coefficient on the first day of the activity month. Round each line once to nine decimal places with HALF_UP and sum the persisted lines. Quantity, coefficient and line amounts are nonnegative and capped at 10¹². Validate totals when reading history. The earliest actual with exactly the same region, units and category set supplies baseline quantities. Reprice those quantities at the selected month's factor revisions to isolate activity changes. The chart shows recorded totals, which may include coverage or factor changes.
- Goals specify a monthly kg CO₂e ceiling and a deadline. Recommendations address up to three largest positive contributions. Scenarios replace selected quantities using original units and factors. They persist separately, never change actuals and cannot be selected as reward sources.
- Local policy 1 verifies ownership, arithmetic, all six distinct categories, a positive total and a closed month at finalization. Only eligible actuals create Carbon.AssessmentEligible.v1. The stable citizen/month key, unique actual month, transaction lock, command receipts and transactional outbox protect against duplicate issuance. Partial, zero and current-month records are excluded. There is no automatic later eligibility reassessment. Production verification, correction windows, caps and fraud controls need approval.

## Checks

Run only on disposable data. The integration script creates synthetic users and advances a synthetic transport revision. Use the Identity browser-test environment, a carbon.manage operator, Chromium, Docker, Vite, the applications and the relay described above.

```sh
./mvnw -o -pl services/carbon-service verify
./mvnw -o -pl services/identity-service,services/api-gateway,services/ecomate-service verify
(cd frontend && npm run build && npm test)
node scripts/check-design.mjs
python3 scripts/check-carbon.py
```

The fixture for February 2001 uses 10 km, 2 kWh, 1 kg LPG, two meals, INR 100 and 3 kg waste. It totals 11.1 kg CO₂e. Replacing transport with zero yields a 9.6 kg scenario. Concurrent retries return the same assessment. The script checks ownership, invalid quantities, units, snapshots after factor revision, historical comparison, recommendations, goals, outbox confirmation and scenario exclusion.

## Regional verification

Run `./mvnw -pl services/carbon-service -am test` and then `python3 scripts/check-carbon-catalogue.py` with jsonschema installed to validate seven serialized samples. No external factor archive is needed.

## Earlier checkpoint evidence

The local run passed six Carbon, seven Identity, eight EcoMate and one Gateway Java tests. Gateway verification was repeated after adding the configurable port. The frontend build passed with module directive warnings, and all 12 frontend tests passed. Chromium exercised 11 API operations, mobile entry, saved history, the simulation and the administrator factor panel. The first history selection timed out. An explicit accessible label and a role-based selector resolved it on the full rerun.

Across local runs MySQL recorded eight actual assessments and four scenarios. Recalculation found zero mismatched lines or totals. Six complete eligible assessments produced six distinct confirmed outbox messages and six messages in carbon.local-probe. No attempts required a retry. Broker outages, production throughput and cross-service reward consumption were not tested. The full Civic, Marketplace, Orders and EcoMate browser suites were not rerun.
