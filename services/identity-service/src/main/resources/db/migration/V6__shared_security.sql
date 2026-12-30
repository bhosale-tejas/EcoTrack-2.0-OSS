-- Spring Authorization Server JDBC column contract. Credential values are digest references.
CREATE TABLE oauth2_authorization (
 id VARCHAR(100) PRIMARY KEY, registered_client_id VARCHAR(100) NOT NULL, principal_name VARCHAR(200) NOT NULL,
 authorization_grant_type VARCHAR(100) NOT NULL, authorized_scopes VARCHAR(1000), attributes MEDIUMBLOB, state VARCHAR(500),
 authorization_code_value VARCHAR(80), authorization_code_issued_at DATETIME(6), authorization_code_expires_at DATETIME(6), authorization_code_metadata BLOB,
 access_token_value VARCHAR(80), access_token_issued_at DATETIME(6), access_token_expires_at DATETIME(6), access_token_metadata BLOB,
 access_token_type VARCHAR(100), access_token_scopes VARCHAR(1000),
 oidc_id_token_value VARCHAR(80), oidc_id_token_issued_at DATETIME(6), oidc_id_token_expires_at DATETIME(6), oidc_id_token_metadata BLOB,
 refresh_token_value VARCHAR(80), refresh_token_issued_at DATETIME(6), refresh_token_expires_at DATETIME(6), refresh_token_metadata BLOB,
 user_code_value VARCHAR(80), user_code_issued_at DATETIME(6), user_code_expires_at DATETIME(6), user_code_metadata BLOB,
 device_code_value VARCHAR(80), device_code_issued_at DATETIME(6), device_code_expires_at DATETIME(6), device_code_metadata BLOB
);
CREATE UNIQUE INDEX access_digest ON oauth2_authorization(access_token_value);
CREATE UNIQUE INDEX refresh_digest ON oauth2_authorization(refresh_token_value);
CREATE UNIQUE INDEX code_digest ON oauth2_authorization(authorization_code_value);
CREATE TABLE grant_family(
 id VARCHAR(100) PRIMARY KEY, subject_hash CHAR(64) NOT NULL, started DATETIME(6) NOT NULL,
 deadline DATETIME(6) NOT NULL, touched DATETIME(6) NOT NULL, selected VARCHAR(24),
 verified_at DATETIME(6), revoked BOOLEAN NOT NULL DEFAULT FALSE, revision INT NOT NULL
);
CREATE INDEX family_subject ON grant_family(subject_hash);
CREATE INDEX family_expiry ON grant_family(deadline);
CREATE TABLE retired_refresh(digest CHAR(64) PRIMARY KEY, family VARCHAR(100) NOT NULL,
 FOREIGN KEY(family) REFERENCES grant_family(id) ON DELETE CASCADE);
CREATE TABLE mfa_factor(account_id BINARY(16) PRIMARY KEY, encrypted_factor VARCHAR(191) NOT NULL,
 confirmed BOOLEAN NOT NULL, last_step BIGINT NOT NULL, enrolled DATETIME(6) NOT NULL,
 pending_session CHAR(64), FOREIGN KEY(account_id) REFERENCES account(id));
CREATE TABLE recovery_code(account_id BINARY(16) NOT NULL, digest CHAR(64) NOT NULL,
 PRIMARY KEY(account_id,digest), FOREIGN KEY(account_id) REFERENCES mfa_factor(account_id) ON DELETE CASCADE);
CREATE TABLE auth_budget(bucket CHAR(64) PRIMARY KEY, attempts INT NOT NULL, expires DATETIME(6) NOT NULL);
