# Rewards · MOD-09 local checkpoint

This development service consumes eligible Civic, Carbon and [Community](COMMUNITY.md) events. All offers, budgets and codes are simulated. There is no withdrawal, paid scratch access, cash conversion, or third-party fulfillment.

## Setup

1. Reuse the [Identity stack](IDENTITY.md), UTC, Java 21 and MySQL 8.4. Create ecotrack_rewards on loopback port 13306 with reward_dev restricted to that database. Supply REWARD_DB_PASSWORD to Rewards. [Flyway V1](../services/reward-service/src/main/resources/db/migration/V1__rewards.sql) creates the wallet, policy, ledger, point lots, allocations, offers, coupons, review, audit, inbox and outbox records.
2. Generate an independent REWARD_SECRET outside Git. Pass it to Identity and Rewards only. The reward-reader OAuth client uses identity.reward for the internal recipient check. A verified citizen role without an active account restriction is required. UI access uses BFF sessions, live Identity introspection, CSRF and command keys. Existing synthetic permission administrators can receive reward.manage via BOOTSTRAP_ACCOUNT_ID and -Diam.upgradeReward=true for one Identity start. Remove bootstrap settings afterwards. ADMIN plus reward.manage is required for operations.
3. Use separate [Civic](CIVIC.md) and [Carbon](CARBON.md) publishers. Provision their durable topic exchanges civic.events and carbon.events on foundation first. Configure reward_dev on loopback RabbitMQ port 15673. Restrict configure and write to `^reward\.(events|local-probe|verified)$` and read to `^(reward\.(events|local-probe|verified)|(carbon|civic|community)\.events)$`. Set REWARD_BROKER_PASSWORD and REWARD_RELAY_ENABLED=true in Rewards. Keep producer credentials out of Rewards.
4. Start the rebuilt services and Vite. Rewards binds loopback 8086, health 9086. Check reward.verified bindings before generating eligible events. Pre-existing producer history is not replayed automatically. Open Rewards in the Citizen or Administrator dashboard.

## Award boundaries

| Local policy v1 | XP | Redeemable points |
|---|---:|---:|
| Verified Civic closure | 50 | 10, subject to cap |
| Synthetic eligible Carbon assessment | 10 | 0 |
| Verified campaign participation | 25 | 5, subject to cap |

- The local policy caps new positive points at 50 per wallet per UTC posting day, including positive corrections. Spending and reversal never reset the cap. XP does not expire or fund redemption. New policies apply to subsequent processing and preserve previous ledger policy IDs. The current rules do not backfill skipped events.
- Trust rests on dedicated publisher ACLs. Check exchange, route, message ID, event fields, aggregate match and live citizen eligibility. A durable inbox suppresses event replays. A second key per complaint or assessment survives new event IDs, reclosure and policy changes. Unverified or held recipients receive no award. Community publishes verified events on community.events. Rewards migration V2 adds campaign XP and points to the policy. The secondary unique key pairs campaign and citizen.
- Commit before broker acknowledgement. Transient failures requeue on the polling interval. Store exhausted payloads up to 8 KiB in the restricted rejected table after five failures. Its historical count includes recovered messages. Inspect the cause, verify the original event, log operator approval and replay the original ID from the owning publisher only. Production needs formal redrive tooling and retention limits. The local relay publishes Reward.Redeemed.v1 only after successful simulated fulfillment with mandatory delivery and publisher confirmation.
- One level per 100 XP starting at level one. An initial badge, 100 XP achievement and monthly three-closure challenge derive from ledger facts. Streaks count consecutive active UTC days ending today or yesterday. Leaderboards default to private and show only opt-in random aliases and XP. Held wallets are excluded.
- Each positive Civic award grants one free seven-day scratch reveal. The service issues an opaque demo coupon after checking ownership, expiration, hold and previous reveal. The same request key can recover that response, while a different key cannot reveal twice. Demo codes are present in local replay receipts. There is no paid or randomized monetary prize.
- Citizens choose a listed offer and quantity. The server determines cost, availability, funding and outcome. One simulated funded unit covers one stock unit. Reserve stock, funding and earliest-expiring points together. Pending reservations expire at the earlier of 15 minutes or offer expiry. Staff can confirm once or reverse a pending reservation. Confirmed codes have no external use. Reversal restores original lots, immediately retiring any expired entitlement. Routine point expiry is 90 days. A scheduled sweep also releases stale reservations.
- Ledger writes are append-only in the application. Corrections require an independent operator and reason. A positive correction requires prior point-bearing Civic history and available daily headroom. Reviews can hold or release wallets. Current controls are manual, with a single local write lock, no automatic fraud scoring and no tamper-proof storage. Reconcile persisted balance, lifetime XP and available lots against the ledger.

## Verification

Run only on disposable local infrastructure. The Chromium test creates accounts and simulated offers and appends a policy revision. Use the same environment as the Identity browser suite, a synthetic reward.manage operator, and the local developer Civic publisher credential for the fixture harness only. CP9 must include the compiled fixture directory, RabbitMQ Java client, SLF4J API and Netty dependencies from the Maven build.

```sh
./mvnw -o -pl services/identity-service,services/api-gateway,services/carbon-service,services/civic-service verify
./mvnw -o -pl services/reward-service verify
(cd frontend && npm run build && npm test)
node scripts/check-design.mjs
python3 scripts/check-civic.py
python3 scripts/check-carbon.py
javac -cp "$CP9" -d /tmp scripts/RewardFixtures.java
python3 scripts/check-rewards.py
```

The Civic and Carbon suites exercised their own real local producers through MySQL and RabbitMQ. The additional Rewards suite injects synthetic broker events under test credentials for duplicate delivery, a second resolution of the same complaint, a nonexistent recipient and daily caps. Two concurrent reservations compete separately for a wallet balance and a final inventory unit. Isolated H2 tests cover expiry, campaign caps and replay. See the [Community verification](COMMUNITY.md) for live local event delivery.

Production approval is pending for reward values, eligibility and funding, expiry notices, challenge definitions, fraud appeals, leaderboard retention, coupon security and legal review, including any prize mechanism. Production AI, authoritative Carbon factors and Razorpay Test Mode remain release dependencies.

### Verification record

The final Maven runs passed 25 tests across Rewards (6), Identity (7), Gateway (1), Civic (5) and Carbon (6). The frontend build passed with module directive warnings and all 14 UI tests passed. Chromium exercised 23 Civic operations, 11 Carbon operations and 14 Rewards operations. The mobile reveal, opt-in and opt-out controls and administrator dashboard passed. Other modules’ complete regression suites were not rerun.

During setup the original event processing transaction accessed a proxied field directly. The intake recorded two affected Carbon payloads. After the access fix one retried and one was replayed locally with its original ID from the isolated failure record. Both IDs were verified against the committed inbox. Earlier integration attempts also exposed a missing Identity permission registration, corrected before the final runs.

Across all synthetic runs, including setup traffic and broker fixtures, ten wallets reconciled with 238 points and 1,520 XP. Two Carbon events contributed 20 XP and zero points. Four reclosure attempts were skipped and four ineligible recipients denied. Three reservations reversed and two fulfilled. Two outbox rows were confirmed and the probe held two messages. The intake queue was empty.
