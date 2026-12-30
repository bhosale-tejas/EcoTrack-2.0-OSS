-- Read-only generator. Review the emitted statements after Flyway. Runtime roles start empty.
SELECT CONCAT('GRANT ',
 CASE
 WHEN table_name REGEXP 'audit|ledger|policy_history|transition_log|invoice|_history$' THEN 'SELECT, INSERT'
 WHEN table_name IN ('grant_family','oauth2_authorization','retired_refresh','login_delay','challenge',
 'auth_budget','mfa_factor','recovery_code','permission_grant','quarantine','evidence','product_image','media',
 'subscription','cart_item','wishlist','membership','reaction','bookmark','follow_ref') THEN 'SELECT, INSERT, UPDATE, DELETE'
 ELSE 'SELECT, INSERT, UPDATE' END,
 ' ON `',table_schema,'`.`',table_name,'` TO ''',table_schema,'_runtime'';') AS reviewed_grant
FROM information_schema.tables
WHERE table_schema IN ('ecotrack_identity','ecotrack_civic','ecotrack_commerce','ecotrack_ecomate',
 'ecotrack_carbon','ecotrack_rewards','ecotrack_community','ecotrack_notifications','ecotrack_analytics')
 AND table_type='BASE TABLE' AND table_name REGEXP '^[a-z0-9_]+$'
 AND table_name <> 'flyway_schema_history'
ORDER BY table_schema,table_name;
