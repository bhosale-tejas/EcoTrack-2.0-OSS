# Database design · Phase 6

Owner approved D1–D3 in [Decisions](DECISIONS.md). Logical MySQL 8.4 design. Identity, Civic and the Marketplace subset of Commerce have local Flyway migrations.

## Ownership

```mermaid
flowchart LR
  S0["identity-service"] --> D0[(ecotrack_identity)]
  S1["civic-service"] --> D1[(ecotrack_civic)]
  S2["commerce-service"] --> D2[(ecotrack_commerce)]
  S3["ecomate-service"] --> D3[(ecotrack_ecomate)]
  S4["carbon-service"] --> D4[(ecotrack_carbon)]
  S5["reward-service"] --> D5[(ecotrack_rewards)]
  S6["community-service"] --> D6[(ecotrack_community)]
  S7["notification-service"] --> D7[(ecotrack_notifications)]
  S8["admin-analytics-service"] --> D8[(ecotrack_analytics)]
```

## Data dictionary conventions

Every table includes id BINARY(16) PRIMARY KEY (immutable application UUID), state VARCHAR(40), version BIGINT UNSIGNED, created_at DATETIME(6), updated_at DATETIME(6), created_by BINARY(16), updated_by BINARY(16) and INDEX(state,created_at). Use UTC, authenticated actor or system principal, utf8mb4, InnoDB and NOT NULL unless NULL is shown. Enforce CHECK(version >= 1) and nonempty state. Names are logical, quote identifiers in Flyway. All local FKs are indexed with RESTRICT deletion. Each references one parent unless nullable (zero or one), each parent has zero to many children subject to listed unique keys. Self-replies must belong to the same post. All other UUIDs are immutable references validated through owner contracts, never remote joins or constraints.

Use third normal form. Deliberate exceptions are immutable checkout and invoice snapshots, derived balances, reporting summaries and schema-validated JSON for versioned configuration, filters, events and structured external details. Store object keys only. State ARCHIVED with updated_at and an audit entry provides soft deletion for products and content. Never soft-delete ledger lines to reverse them.

## Private operational tables in every database

Each owner has independent copies. No shared account or schema.

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| audit_record | actor BINARY(16), action VARCHAR(191), resource BINARY(16), reason VARCHAR(191) NULL, correlation_id VARCHAR(191), safe_before JSON NULL, safe_after JSON NULL | INDEX(resource,created_at) |
| request_key | actor BINARY(16), operation VARCHAR(191), key_hash VARCHAR(191), request_hash VARCHAR(191), result_ref BINARY(16) NULL, expires DATETIME(6) | UNIQUE(actor,operation,key_hash) |
| outbox | event_id BINARY(16), aggregate_ref BINARY(16), sequence_no INT UNSIGNED, event_type VARCHAR(191), payload JSON, correlation_id VARCHAR(191), attempts INT UNSIGNED, retry_at DATETIME(6) | UNIQUE(event_id); UNIQUE(aggregate_ref,sequence_no); INDEX(state,retry_at) |
| inbox | consumer VARCHAR(191), event_id BINARY(16), received DATETIME(6) | UNIQUE(consumer,event_id) |
| configuration | setting VARCHAR(191), revision INT UNSIGNED, value_json JSON, actor BINARY(16), reason VARCHAR(191) | UNIQUE(setting,revision) |

## identity-service · ecotrack_identity

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| account | email VARCHAR(191), password_hash VARCHAR(191), verified DATETIME(6) NULL, display_name VARCHAR(191) | UNIQUE(email) |
| address | account_id BINARY(16), address_data JSON | FK(account_id) → account.id |
| role_grant | account_id BINARY(16), role VARCHAR(191), granted_by BINARY(16) | FK(account_id) → account.id; UNIQUE(account_id,role) |
| permission_grant | role_grant_id BINARY(16), permission VARCHAR(191) | FK(role_grant_id) → role_grant.id; UNIQUE(role_grant_id,permission) |
| account_limit | account_id BINARY(16), reason VARCHAR(191), expires DATETIME(6) NULL | FK(account_id) → account.id |
| invitation | email VARCHAR(191), role VARCHAR(191), digest VARCHAR(191), expires DATETIME(6), used DATETIME(6) NULL | UNIQUE(digest) |
| seller_request | account_id BINARY(16), document_key VARCHAR(191), reviewer BINARY(16) NULL, reason VARCHAR(191) NULL | FK(account_id) → account.id |
| challenge | account_id BINARY(16), purpose VARCHAR(191), digest VARCHAR(191), expires DATETIME(6), used DATETIME(6) NULL | FK(account_id) → account.id; UNIQUE(digest) |
| oauth_client | client_key VARCHAR(191), secret_hash VARCHAR(191), redirect_uris JSON, scopes JSON | UNIQUE(client_key) |
| authorization | account_id BINARY(16), oauth_client_id BINARY(16), scopes JSON, code_hash VARCHAR(191) NULL, pkce VARCHAR(191) NULL, access_hash VARCHAR(191) NULL, refresh_hash VARCHAR(191) NULL, expires DATETIME(6), revoked DATETIME(6) NULL | FK(account_id) → account.id; FK(oauth_client_id) → oauth_client.id; INDEX(access_hash); INDEX(refresh_hash) |
| session_ref | authorization_id BINARY(16), session_hash VARCHAR(191), expires DATETIME(6) | FK(authorization_id) → authorization.id; UNIQUE(session_hash) |
| mfa_factor | account_id BINARY(16), encrypted_factor VARCHAR(191) | FK(account_id) → account.id |

```mermaid
erDiagram
  account
  address
  role_grant
  permission_grant
  account_limit
  invitation
  seller_request
  challenge
  oauth_client
  authorization
  session_ref
  mfa_factor
  account ||--o{ address : account_id
  account ||--o{ role_grant : account_id
  role_grant ||--o{ permission_grant : role_grant_id
  account ||--o{ account_limit : account_id
  account ||--o{ seller_request : account_id
  account ||--o{ challenge : account_id
  account ||--o{ authorization : account_id
  oauth_client ||--o{ authorization : oauth_client_id
  authorization ||--o{ session_ref : authorization_id
  account ||--o{ mfa_factor : account_id
```

## civic-service · ecotrack_civic

[Physical migrations](../services/civic-service/src/main/resources/db/migration) implement local operations. V1 adds a database dispatch mutex, active-slot uniqueness, bounded counters, transition and audit logs, replay keys, queue deadlines and an outbox. Worker ID is its immutable account reference. SLA revisions are per category and priority. Evidence can remain unattached until claimed. V2 moves temporary synthetic blobs to private quarantine keys during startup and adds audit correlation. The nullable legacy field remains for migration only. Civic currently consumes no broker messages. See [Civic](CIVIC.md) for local limits.

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| complaint | citizen BINARY(16), reference VARCHAR(191), title VARCHAR(191), description TEXT, category VARCHAR(191), priority VARCHAR(191), latitude DECIMAL(22,9), longitude DECIMAL(22,9), due DATETIME(6) NULL | UNIQUE(reference); INDEX(citizen,created_at); INDEX(state,due) |
| evidence | complaint_id BINARY(16), actor BINARY(16), kind VARCHAR(191), object_key VARCHAR(191), digest VARCHAR(191) | FK(complaint_id) → complaint.id; UNIQUE(object_key) |
| transition_log | complaint_id BINARY(16), actor BINARY(16), previous_state VARCHAR(191), next_state VARCHAR(191), reason VARCHAR(191) NULL | FK(complaint_id) → complaint.id |
| sla_policy | category VARCHAR(191), revision INT UNSIGNED, duration_seconds INT UNSIGNED | UNIQUE(category,revision) |
| escalation | complaint_id BINARY(16), stage INT UNSIGNED | FK(complaint_id) → complaint.id; UNIQUE(complaint_id,stage) |
| worker | account_ref BINARY(16), available BOOLEAN, capacity INT UNSIGNED, active_count INT UNSIGNED, latitude DECIMAL(22,9) NULL, longitude DECIMAL(22,9) NULL, located DATETIME(6) NULL, area VARCHAR(191) | UNIQUE(account_ref); INDEX(available,located) |
| skill | worker_id BINARY(16), category VARCHAR(191) | FK(worker_id) → worker.id; UNIQUE(worker_id,category) |
| assignment | complaint_id BINARY(16), worker_id BINARY(16), assigned_by BINARY(16) NULL, reason VARCHAR(191) NULL, active_slot INT UNSIGNED NULL | FK(complaint_id) → complaint.id; FK(worker_id) → worker.id; UNIQUE(complaint_id,active_slot); INDEX(worker_id,state) |
| resolution | assignment_id BINARY(16), summary TEXT, verify_by DATETIME(6) NULL | FK(assignment_id) → assignment.id |
| review_case | complaint_id BINARY(16), kind VARCHAR(191), reporter BINARY(16), evidence_key VARCHAR(191) NULL, decision VARCHAR(191) NULL, reviewer BINARY(16) NULL | FK(complaint_id) → complaint.id |

```mermaid
erDiagram
  complaint
  evidence
  transition_log
  sla_policy
  escalation
  worker
  skill
  assignment
  resolution
  review_case
  complaint ||--o{ evidence : complaint_id
  complaint ||--o{ transition_log : complaint_id
  complaint ||--o{ escalation : complaint_id
  worker ||--o{ skill : worker_id
  complaint ||--o{ assignment : complaint_id
  worker ||--o{ assignment : worker_id
  assignment ||--o{ resolution : assignment_id
  complaint ||--o{ review_case : complaint_id
```

## commerce-service · ecotrack_commerce

[Marketplace V1](../services/commerce-service/src/main/resources/db/migration/V1__market.sql) scopes label uniqueness to the owning seller and stores soft archive flags, product versions, threshold, private image keys and temporal offers. A unique buyer, kind and product key separates cart from wishlist. [Orders V2](../services/commerce-service/src/main/resources/db/migration/V2__orders.sql) implements split purchases, line reservations, mock charges, payment callbacks, refund and settlement records, financial entries, invoice snapshots, history and an outbox. The delivered_sale view joins verified_line to captured purchases and delivered seller orders. Unrelated legacy fixtures cannot qualify. See [Orders](ORDERS.md) for transaction boundaries.

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| category | label VARCHAR(191) | UNIQUE(label) |
| product | category_id BINARY(16), seller BINARY(16), title VARCHAR(191), description TEXT, price DECIMAL(19,2), stock INT UNSIGNED, reserved INT UNSIGNED | FK(category_id) → category.id; INDEX(seller,state); INDEX(category_id,state) |
| product_image | product_id BINARY(16), object_key VARCHAR(191) | FK(product_id) → product.id; UNIQUE(object_key) |
| offer | product_id BINARY(16), discount DECIMAL(19,2), starts DATETIME(6), ends DATETIME(6) | FK(product_id) → product.id |
| basket_item | product_id BINARY(16), buyer BINARY(16), kind VARCHAR(191), quantity INT UNSIGNED | FK(product_id) → product.id; UNIQUE(buyer,kind,product_id) |
| purchase | buyer BINARY(16), address_snapshot JSON, total DECIMAL(19,2), currency VARCHAR(191) | INDEX(buyer,created_at) |
| seller_order | purchase_id BINARY(16), seller BINARY(16), subtotal DECIMAL(19,2), commission DECIMAL(19,2), tracking VARCHAR(191) NULL | FK(purchase_id) → purchase.id; UNIQUE(purchase_id,seller) |
| order_line | seller_order_id BINARY(16), product_id BINARY(16), quantity INT UNSIGNED, unit_price DECIMAL(19,2), title_snapshot VARCHAR(191), discount DECIMAL(19,2), tax DECIMAL(19,2) | FK(seller_order_id) → seller_order.id; FK(product_id) → product.id |
| reservation | order_line_id BINARY(16), quantity INT UNSIGNED, expires DATETIME(6) | FK(order_line_id) → order_line.id; INDEX(state,expires) |
| product_review | order_line_id BINARY(16), buyer BINARY(16), rating INT UNSIGNED, comment TEXT | FK(order_line_id) → order_line.id; UNIQUE(order_line_id,buyer) |
| payment | purchase_id BINARY(16), gateway_order VARCHAR(191), gateway_payment VARCHAR(191) NULL, amount DECIMAL(19,2), currency VARCHAR(191), captured DATETIME(6) NULL | FK(purchase_id) → purchase.id; UNIQUE(gateway_order); UNIQUE(gateway_payment) |
| callback | provider_event VARCHAR(191), digest VARCHAR(191), received DATETIME(6) | UNIQUE(provider_event) |
| return_request | order_line_id BINARY(16), quantity INT UNSIGNED, reason VARCHAR(191) | FK(order_line_id) → order_line.id |
| refund | payment_id BINARY(16), seller_order_id BINARY(16), amount DECIMAL(19,2), gateway_ref VARCHAR(191) NULL | FK(payment_id) → payment.id; FK(seller_order_id) → seller_order.id; UNIQUE(gateway_ref) |
| settlement | seller_order_id BINARY(16), amount DECIMAL(19,2), provider_ref VARCHAR(191) NULL | FK(seller_order_id) → seller_order.id; UNIQUE(provider_ref) |
| invoice | seller_order_id BINARY(16), number VARCHAR(191), snapshot JSON | FK(seller_order_id) → seller_order.id; UNIQUE(number) |
| financial_entry | seller_order_id BINARY(16), source_key VARCHAR(191), kind VARCHAR(191), debit DECIMAL(19,2), credit DECIMAL(19,2) | FK(seller_order_id) → seller_order.id; UNIQUE(source_key) |

```mermaid
erDiagram
  category
  product
  product_image
  offer
  basket_item
  purchase
  seller_order
  order_line
  reservation
  product_review
  payment
  callback
  return_request
  refund
  settlement
  invoice
  financial_entry
  category ||--o{ product : category_id
  product ||--o{ product_image : product_id
  product ||--o{ offer : product_id
  product ||--o{ basket_item : product_id
  purchase ||--o{ seller_order : purchase_id
  seller_order ||--o{ order_line : seller_order_id
  product ||--o{ order_line : product_id
  order_line ||--o{ reservation : order_line_id
  order_line ||--o{ product_review : order_line_id
  purchase ||--o{ payment : purchase_id
  order_line ||--o{ return_request : order_line_id
  payment ||--o{ refund : payment_id
  seller_order ||--o{ refund : seller_order_id
  seller_order ||--o{ settlement : seller_order_id
  seller_order ||--o{ invoice : seller_order_id
  seller_order ||--o{ financial_entry : seller_order_id
```

## ecomate-service · ecotrack_ecomate

[EcoMate migrations](../services/ecomate-service/src/main/resources/db/migration) use binary UUIDs, an ordered message sequence, append-only prompt and configuration revisions, UTC daily quotas, normalized fixture IDs and category results, one-use image marker tokens, a write lock, receipts and privileged audit. V2 scopes checksum-protected knowledge by locale and topic. V4 adds inference_job with a unique active thread and expiring reservation. Remote provider_call attempts record job, outcome, model, token counts and estimated USD cost. Unknown costs remain null. Provider calls for evaluations have no citizen message. See [local limits](ECOMATE.md).

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| conversation | owner_ref BINARY(16), locale VARCHAR(191) | INDEX(owner_ref,created_at) |
| message | conversation_id BINARY(16), speaker VARCHAR(191), content TEXT, media_key VARCHAR(191) NULL | FK(conversation_id) → conversation.id |
| prompt_revision | capability VARCHAR(191), revision INT UNSIGNED, template TEXT | UNIQUE(capability,revision) |
| knowledge | source_uri TEXT, revision INT UNSIGNED, body TEXT, checksum VARCHAR(191), published DATETIME(6) NULL | UNIQUE(checksum) |
| retrieval | message_id BINARY(16), knowledge_id BINARY(16), score DECIMAL(22,9) | FK(message_id) → message.id; FK(knowledge_id) → knowledge.id |
| classification | message_id BINARY(16), item VARCHAR(191), category VARCHAR(191), confidence DECIMAL(22,9) | FK(message_id) → message.id |
| provider_call | message_id BINARY(16), prompt_revision_id BINARY(16), provider VARCHAR(191), model VARCHAR(191), tokens INT UNSIGNED, cost DECIMAL(22,9), duration_ms INT UNSIGNED | FK(message_id) → message.id; FK(prompt_revision_id) → prompt_revision.id |
| quota | owner_ref BINARY(16), period VARCHAR(191), ceiling INT UNSIGNED, consumed INT UNSIGNED | UNIQUE(owner_ref,period) |
| feedback | message_id BINARY(16), rating INT UNSIGNED, detail VARCHAR(191) NULL | FK(message_id) → message.id |
| evaluation | prompt_revision_id BINARY(16), fixture JSON, expected JSON, observed JSON, score DECIMAL(22,9) | FK(prompt_revision_id) → prompt_revision.id |

```mermaid
erDiagram
  conversation
  message
  prompt_revision
  knowledge
  retrieval
  classification
  provider_call
  quota
  feedback
  evaluation
  conversation ||--o{ message : conversation_id
  message ||--o{ retrieval : message_id
  knowledge ||--o{ retrieval : knowledge_id
  message ||--o{ classification : message_id
  message ||--o{ provider_call : message_id
  prompt_revision ||--o{ provider_call : prompt_revision_id
  message ||--o{ feedback : message_id
  prompt_revision ||--o{ evaluation : prompt_revision_id
```

## carbon-service · ecotrack_carbon

[Carbon V1](../services/carbon-service/src/main/resources/db/migration/V1__carbon.sql) uses UTC calendar month dates and exact decimal quantities. Nullable assessment references permit drafts. Generated actual_start keys isolate scenarios while enforcing one actual per citizen and month and one monthly aggregate per activity. Each entry references an immutable factor revision. Eligibility has a unique citizen/month key, integer policy version and a transactional outbox. Local writes serialize on carbon_lock with request receipts. See [Carbon](CARBON.md) for evidence limits.

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| factor | source VARCHAR(191), region VARCHAR(191), unit VARCHAR(191), activity VARCHAR(191), revision INT UNSIGNED, coefficient DECIMAL(22,9), effective DATETIME(6) | UNIQUE(region,unit,activity,revision) |
| assessment | citizen BINARY(16), starts DATETIME(6), ends DATETIME(6), total DECIMAL(22,9), kind VARCHAR(191) | INDEX(citizen,created_at) |
| activity_entry | assessment_id BINARY(16), factor_id BINARY(16), quantity DECIMAL(22,9), unit VARCHAR(191), co2e DECIMAL(22,9) | FK(assessment_id) → assessment.id; FK(factor_id) → factor.id |
| goal | citizen BINARY(16), target DECIMAL(22,9), deadline DATETIME(6) | base |
| recommendation | assessment_id BINARY(16), detail TEXT | FK(assessment_id) → assessment.id |
| eligibility | assessment_id BINARY(16), policy_version VARCHAR(191), source_key VARCHAR(191) | FK(assessment_id) → assessment.id; UNIQUE(source_key) |

```mermaid
erDiagram
  factor
  assessment
  activity_entry
  goal
  recommendation
  eligibility
  assessment ||--o{ activity_entry : assessment_id
  factor ||--o{ activity_entry : factor_id
  assessment ||--o{ recommendation : assessment_id
  assessment ||--o{ eligibility : assessment_id
```

## reward-service · ecotrack_rewards

[Rewards V1](../services/reward-service/src/main/resources/db/migration/V1__rewards.sql) uses typed policy fields, a durable inbox, immutable application ledger, lot balances, debit allocations, command receipts and transactional outbox. A local write mutex serializes point and inventory updates. Progress is derived from ledger timestamps and achievement definitions. Free reveal coupons reference earning entries. Catalog fulfillment references remain on redemptions. See [Rewards](REWARDS.md) for local funding, privacy and reversal rules.

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| wallet | citizen BINARY(16), balance INT UNSIGNED, lifetime_xp INT UNSIGNED | UNIQUE(citizen) |
| policy | rule_key VARCHAR(191), revision INT UNSIGNED, parameters JSON | UNIQUE(rule_key,revision) |
| ledger | wallet_id BINARY(16), policy_id BINARY(16), source_key VARCHAR(191), points BIGINT, xp BIGINT, expires DATETIME(6) NULL | FK(wallet_id) → wallet.id; FK(policy_id) → policy.id; UNIQUE(source_key); INDEX(wallet_id,created_at) |
| achievement | policy_id BINARY(16), kind VARCHAR(191), title VARCHAR(191), threshold INT UNSIGNED | FK(policy_id) → policy.id |
| progress_record | wallet_id BINARY(16), achievement_id BINARY(16), value INT UNSIGNED, period VARCHAR(191) | FK(wallet_id) → wallet.id; FK(achievement_id) → achievement.id; UNIQUE(wallet_id,achievement_id,period) |
| reward_item | title VARCHAR(191), cost INT UNSIGNED, stock INT UNSIGNED, funding DECIMAL(19,2) | base |
| redemption | wallet_id BINARY(16), reward_item_id BINARY(16), ledger_id BINARY(16), quantity INT UNSIGNED, fulfillment_ref VARCHAR(191) NULL | FK(wallet_id) → wallet.id; FK(reward_item_id) → reward_item.id; FK(ledger_id) → ledger.id; UNIQUE(ledger_id) |
| coupon | redemption_id BINARY(16), digest VARCHAR(191), expires DATETIME(6), revealed DATETIME(6) NULL | FK(redemption_id) → redemption.id; UNIQUE(digest) |
| fraud_case | wallet_id BINARY(16), reason VARCHAR(191), reviewer BINARY(16) NULL, decision VARCHAR(191) NULL | FK(wallet_id) → wallet.id |

```mermaid
erDiagram
  wallet
  policy
  ledger
  achievement
  progress_record
  reward_item
  redemption
  coupon
  fraud_case
  wallet ||--o{ ledger : wallet_id
  policy ||--o{ ledger : policy_id
  policy ||--o{ achievement : policy_id
  wallet ||--o{ progress_record : wallet_id
  achievement ||--o{ progress_record : achievement_id
  wallet ||--o{ redemption : wallet_id
  reward_item ||--o{ redemption : reward_item_id
  ledger ||--o{ redemption : ledger_id
  redemption ||--o{ coupon : redemption_id
  wallet ||--o{ fraud_case : wallet_id
```

## community-service · ecotrack_community

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| community_group | owner_ref BINARY(16), name VARCHAR(191), visibility VARCHAR(191) | base |
| membership | community_group_id BINARY(16), member_ref BINARY(16), role VARCHAR(191) | FK(community_group_id) → community_group.id; UNIQUE(community_group_id,member_ref) |
| post | community_group_id BINARY(16) NULL, author BINARY(16), body TEXT, region VARCHAR(191), visibility VARCHAR(191), permalink VARCHAR(191) | FK(community_group_id) → community_group.id; UNIQUE(permalink); INDEX(author,created_at); INDEX(region,created_at) |
| media | post_id BINARY(16), object_key VARCHAR(191) | FK(post_id) → post.id; UNIQUE(object_key) |
| post_tag | post_id BINARY(16), tag VARCHAR(191) | FK(post_id) → post.id; UNIQUE(post_id,tag) |
| mention | post_id BINARY(16), account_ref BINARY(16) | FK(post_id) → post.id; UNIQUE(post_id,account_ref) |
| reply | post_id BINARY(16), reply_id BINARY(16) NULL, author BINARY(16), body TEXT | FK(post_id) → post.id; FK(reply_id) → reply.id |
| reaction | post_id BINARY(16), actor BINARY(16), kind VARCHAR(191) | FK(post_id) → post.id; UNIQUE(post_id,actor,kind) |
| bookmark | post_id BINARY(16), actor BINARY(16) | FK(post_id) → post.id; UNIQUE(post_id,actor) |
| follow | actor BINARY(16), target BINARY(16) | UNIQUE(actor,target) |
| campaign | organizer BINARY(16), title VARCHAR(191), starts DATETIME(6), ends DATETIME(6) | base |
| participant | campaign_id BINARY(16), citizen BINARY(16), verified_by BINARY(16) NULL | FK(campaign_id) → campaign.id; UNIQUE(campaign_id,citizen) |
| article_revision | article_ref BINARY(16), revision INT UNSIGNED, author BINARY(16), source_uri TEXT, body TEXT, publish_at DATETIME(6) | UNIQUE(article_ref,revision) |
| moderation_case | resource BINARY(16), reporter BINARY(16), reason VARCHAR(191), ai_signal VARCHAR(191) NULL, decision VARCHAR(191) NULL, moderator BINARY(16) NULL | base |
| appeal | moderation_case_id BINARY(16), citizen BINARY(16), reason VARCHAR(191), decision VARCHAR(191) NULL | FK(moderation_case_id) → moderation_case.id |

```mermaid
erDiagram
  community_group
  membership
  post
  media
  post_tag
  mention
  reply
  reaction
  bookmark
  follow
  campaign
  participant
  article_revision
  moderation_case
  appeal
  community_group ||--o{ membership : community_group_id
  community_group |o--o{ post : community_group_id
  post ||--o{ media : post_id
  post ||--o{ post_tag : post_id
  post ||--o{ mention : post_id
  post ||--o{ reply : post_id
  reply |o--o{ reply : reply_id
  post ||--o{ reaction : post_id
  post ||--o{ bookmark : post_id
  campaign ||--o{ participant : campaign_id
  moderation_case ||--o{ appeal : moderation_case_id
```

## notification-service · ecotrack_notifications

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| notification | recipient BINARY(16), event_ref BINARY(16), title VARCHAR(191), body TEXT, read_at DATETIME(6) NULL | UNIQUE(recipient,event_ref); INDEX(recipient,created_at) |
| subscription | recipient BINARY(16), endpoint_hash VARCHAR(191), encrypted_details TEXT | UNIQUE(endpoint_hash) |
| preference | recipient BINARY(16), channel VARCHAR(191), enabled BOOLEAN, quiet_hours JSON | UNIQUE(recipient,channel) |
| template_revision | kind VARCHAR(191), locale VARCHAR(191), revision INT UNSIGNED, content TEXT | UNIQUE(kind,locale,revision) |
| delivery | notification_id BINARY(16), template_revision_id BINARY(16), channel VARCHAR(191), next_attempt DATETIME(6) NULL | FK(notification_id) → notification.id; FK(template_revision_id) → template_revision.id; UNIQUE(notification_id,channel); INDEX(state,next_attempt) |
| attempt | delivery_id BINARY(16), ordinal INT UNSIGNED, result VARCHAR(191), provider_ref VARCHAR(191) NULL | FK(delivery_id) → delivery.id; UNIQUE(delivery_id,ordinal) |
| broadcast | actor BINARY(16), audience JSON, schedule DATETIME(6), content TEXT | base |
| reminder | recipient BINARY(16), schedule DATETIME(6), kind VARCHAR(191) | base |

```mermaid
erDiagram
  notification
  subscription
  preference
  template_revision
  delivery
  attempt
  broadcast
  reminder
  notification ||--o{ delivery : notification_id
  template_revision ||--o{ delivery : template_revision_id
  delivery ||--o{ attempt : delivery_id
```

## admin-analytics-service · ecotrack_analytics

| Table | Additional columns | Additional keys and indexes |
|---|---|---|
| metric_definition | name VARCHAR(191), revision INT UNSIGNED, expression_key VARCHAR(191) | UNIQUE(name,revision) |
| projection | metric_definition_id BINARY(16), bucket DATETIME(6), dimension_hash VARCHAR(191), dimensions JSON, value DECIMAL(22,9), as_of DATETIME(6) | FK(metric_definition_id) → metric_definition.id; UNIQUE(metric_definition_id,bucket,dimension_hash) |
| checkpoint | stream_key VARCHAR(191), last_event BINARY(16), position_no INT UNSIGNED | UNIQUE(stream_key) |
| report | metric_definition_id BINARY(16), requester BINARY(16), filters JSON, field_scope JSON | FK(metric_definition_id) → metric_definition.id |
| export_job | report_id BINARY(16), object_key VARCHAR(191) NULL, expires DATETIME(6) | FK(report_id) → report.id; INDEX(state,expires) |

```mermaid
erDiagram
  metric_definition
  projection
  checkpoint
  report
  export_job
  metric_definition ||--o{ projection : metric_definition_id
  metric_definition ||--o{ report : metric_definition_id
  report ||--o{ export_job : report_id
```

## Checks and local units of work

Apply the following CHECK predicates wherever fields occur. Enforce cross-row invariants in the same transaction under locks. Use an expected version predicate for ordinary edits, reject stale writes and acquire pessimistic locks in stable ID order for scarce resources.

- Identity normalizes email before unique insertion. Lock the challenge or invitation, require unused and unexpired, then consume and grant once. Revoke grants and sessions on restriction. Keep only adaptive password hashes and token digests. Encrypt MFA factors.
- Civic checks latitude BETWEEN -90 AND 90, longitude BETWEEN -180 AND 180, active_count <= capacity and active_slot IS NULL OR active_slot = 1. Only live assignments carry slot 1. Lock complaint and both workers to exchange capacity. Persist queued submissions even without a match. Verify undisputed closure and history under lock.
- Commerce checks quantity > 0, reserved <= stock, rating BETWEEN 1 AND 5, and all monetary fields >= 0. Require exactly one positive side per financial entry. Reserve products in ID order, snapshot totals in INR and reconcile seller totals to parent. Under a payment lock verify capture once and bound pending plus settled refunds by capture and seller allocation. Balance entries per operation before commit. Never infer capture from a callback alone. Expiry races require reconciliation before fulfillment or compensation.
- EcoMate checks confidence BETWEEN 0 AND 1 and consumed <= ceiling. Reserve quota before calls, reconcile actual usage afterwards and isolate conversation ownership.
- Carbon checks quantity >= 0, coefficient >= 0, ends > starts. Freeze the factor revision with the activity. Only verified actual assessments may emit eligibility.
- Rewards lock wallet and funded inventory together. Check balance >= 0 and cost > 0. Commit a unique policy/source credit or redemption debit with stock. Keep XP separate and reverse via new entries.
- Community checks actor <> target on follows and ends > starts. Lock membership for private changes and participant for single verification. Review serious flags manually.
- Notifications checks ordinal > 0. Insert one inbox item per recipient/event and independent channel jobs atomically. Lock due jobs before recording attempts.
- Analytics advances each checkpoint with its bucket changes. Rebuild missing ranges through authorized event replay. Scope exports to current permissions.

## Recovery, lifecycle and migrations

Within one local commit reserve request_key by actor and operation, reject mismatched hashes, persist result reference, append redacted audit and outbox. Return prior result for identical retries. Publish after commit with confirms. Consumers insert inbox and effects atomically before ack. Never hold locks across external calls. Reconcile ambiguous gateway results by stable reference. Retain deduplication keys beyond replay and refund windows.

Minimize location and AI context, encrypt sensitive fields and backups and restrict financial/audit reads. Purge expired sessions, private objects, exports and associated caches. Anonymize eligible personal references without rewriting financial history. Retention windows, legal holds and deletion evidence require D3 approval.

After approval each service uses a separate Flyway history, scoped migration account and immutable numbered migrations. Expand, backfill in bounded batches, verify counts and constraints, switch readers, then contract after rollback window. Test empty and upgraded databases and restore from verified backups before destructive changes. Use isolated local/test fixtures with deterministic synthetic UUIDs, fictitious addresses and provider mocks only. Never import legacy users.

## SRS traceability

Each row covers every listed requirement via the named owner tables plus its operational records. MOD-12 writes route to the corresponding domain tables.

| Requirements | Primary tables |
|---|---|
| FR-01-01, FR-01-02, FR-01-03, FR-01-04, FR-01-05, FR-01-06 | account role_grant challenge invitation seller_request account_limit |
| FR-02-01, FR-02-02, FR-02-03, FR-02-04 | complaint evidence transition_log escalation |
| FR-03-01, FR-03-02, FR-03-03, FR-03-04 | worker skill assignment complaint |
| FR-04-01, FR-04-02, FR-04-03, FR-04-04, FR-04-05 | worker resolution review_case assignment |
| FR-05-01, FR-05-02, FR-05-03, FR-05-04, FR-05-05 | product category offer basket_item product_review |
| FR-06-01, FR-06-02, FR-06-03, FR-06-04, FR-06-05, FR-06-06, FR-06-07 | purchase seller_order order_line reservation payment refund settlement invoice financial_entry |
| FR-07-01, FR-07-02, FR-07-03, FR-07-04, FR-07-05, FR-07-06 | conversation message prompt_revision knowledge classification quota provider_call evaluation |
| FR-08-01, FR-08-02, FR-08-03, FR-08-04, FR-08-05 | assessment factor activity_entry goal recommendation eligibility |
| FR-09-01, FR-09-02, FR-09-03, FR-09-04, FR-09-05, FR-09-06 | wallet ledger achievement reward_item redemption fraud_case |
| FR-10-01, FR-10-02, FR-10-03, FR-10-04, FR-10-05, FR-10-06, FR-10-07 | post reply membership campaign participant article_revision moderation_case appeal |
| FR-11-01, FR-11-02, FR-11-03, FR-11-04, FR-11-05, FR-11-06 | notification delivery subscription preference template_revision broadcast reminder |
| FR-12-01, FR-12-02, FR-12-03, FR-12-04, FR-12-05, FR-12-06, FR-12-07 | projection report export_job configuration audit_record |

### Identity implementation mapping

See [media lifecycle](MEDIA.md) for the service-local journals, rollback recovery, legacy blob preservation and gated expiry. The tables above are the logical design. [Identity migrations and limits](IDENTITY.md) document the local physical subset. The challenge table represents both account challenges and invitations by purpose. Quarantine stores private bytes in the local development database. Request keys, audit and outbox records belong to Identity. Flyway V2 adds retry scheduling. Account and seller updates use local versions and row locks. Other tables use owner locks and unique constraints as applicable. OAuth registrations and grants use Spring's single-process store for development, with BFF sessions in Redis. No production persistence or MFA table rollout is claimed.

## Local Community bindings

[Community V1](../services/community-service/src/main/resources/db/migration/V1__community.sql) uses post UUIDs as permanent links, monotonic sequence numbers for ordering and a single active reaction per citizen and post. The local media UUID identifies a sanitized MySQL blob. A file can attach once to a post or attendance proof. Local writes serialize on community_lock before reading command receipts and checking membership or participation. A conditional verification update, audit row and outbox insertion commit together. No cross-service foreign keys. [Reward V2](../services/reward-service/src/main/resources/db/migration/V2__campaign_policy.sql) supplies default campaign values for existing policies. Existing entries remain unchanged.

## Local Notification bindings

[Notification V1](../services/notification-service/src/main/resources/db/migration/V1__notifications.sql) serializes local commands and delivery batches on notification_lock. Inbox event IDs, recipient/event pairs, channel jobs and attempt ordinals have distinct uniqueness constraints. The tombstone retains a deleted item's stream position and replay protection. Only its recipient may use that cursor. The simulated mailbox is separate from inbox read state. [V2](../services/notification-service/src/main/resources/db/migration/V2__delivery_context.sql) retains digest counts and announcement text independently of localized immutable templates. UTC DATETIME(6) stores instants. No foreign keys or application queries cross databases.

## Local MOD-12 implementation mapping

The logical Analytics tables above map to the [local migrations](../services/admin-analytics-service/src/main/resources/db/migration). Local V1 uses fixed metric names and one fact per event and metric, with a UTC date and constrained dimension key. Checkpoints retain both event and business keys. Aggregation happens on read. A local lock serializes writes. Freshness and rejection records track intake health. Reports retain filters and requester, with permissions evaluated on access. Small aggregate CSVs are stored inline until a retention process is approved. Expiration denies access but does not erase bytes.

Identity and Commerce keep admin_policy revisions. Identity adds nullable audit state summaries for prospective changes. The other six operational owners keep policy_history alongside their configuration transactions. Analytics keeps analytics_policy and change_log. No application credentials span owner schemas. See [operational limits](ADMINISTRATION.md).

## Identity security migration V6

V6__shared_security.sql keeps OAuth authorizations, family revisions, role selection, retired credentials, administrator factors and abuse budgets in Identity. Protect sensitive metadata and encrypted seeds. Keep keys outside the schema. See [security hardening](SECURITY_HARDENING.md) for recovery limits.
