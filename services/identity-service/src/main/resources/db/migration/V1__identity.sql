CREATE TABLE account (
 id BINARY(16) PRIMARY KEY, email VARCHAR(191) NOT NULL UNIQUE,
 password_hash VARCHAR(191) NOT NULL, display_name VARCHAR(191) NOT NULL,
 verified DATETIME(6), version BIGINT NOT NULL DEFAULT 1,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
CREATE TABLE role_grant (
 id BINARY(16) PRIMARY KEY, account_id BINARY(16) NOT NULL,
 role_name VARCHAR(24) NOT NULL, granted_by BINARY(16) NOT NULL,
 UNIQUE(account_id,role_name), FOREIGN KEY(account_id) REFERENCES account(id),
 CHECK(role_name IN ('CITIZEN','ADMIN','WORKER','SELLER'))
);
CREATE TABLE permission_grant (
 id BINARY(16) PRIMARY KEY, role_grant_id BINARY(16) NOT NULL, permission VARCHAR(96) NOT NULL,
 UNIQUE(role_grant_id,permission), FOREIGN KEY(role_grant_id) REFERENCES role_grant(id)
);
CREATE TABLE address (
 id BINARY(16) PRIMARY KEY, account_id BINARY(16) NOT NULL, address_data VARCHAR(500) NOT NULL,
 FOREIGN KEY(account_id) REFERENCES account(id)
);
CREATE TABLE account_limit (
 id BINARY(16) PRIMARY KEY, account_id BINARY(16) NOT NULL, reason VARCHAR(191) NOT NULL,
 expires DATETIME(6) NOT NULL, FOREIGN KEY(account_id) REFERENCES account(id)
);
CREATE TABLE challenge (
 id BINARY(16) PRIMARY KEY, account_id BINARY(16), email VARCHAR(191) NOT NULL,
 purpose VARCHAR(16) NOT NULL, digest CHAR(64) NOT NULL UNIQUE,
 expires DATETIME(6) NOT NULL, used_at DATETIME(6),
 FOREIGN KEY(account_id) REFERENCES account(id)
);
CREATE TABLE quarantine (
 id BINARY(16) PRIMARY KEY, owner_id BINARY(16) NOT NULL, mime VARCHAR(40) NOT NULL,
 content LONGBLOB NOT NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(owner_id) REFERENCES account(id)
);
CREATE TABLE seller_request (
 id BINARY(16) PRIMARY KEY, account_id BINARY(16) NOT NULL, document_id BINARY(16) NOT NULL UNIQUE,
 reviewer BINARY(16), reason VARCHAR(191), state VARCHAR(20) NOT NULL,
 version BIGINT NOT NULL DEFAULT 1, pending_account BINARY(16) UNIQUE,
 FOREIGN KEY(account_id) REFERENCES account(id), FOREIGN KEY(document_id) REFERENCES quarantine(id)
);
CREATE TABLE audit_record (
 id BINARY(16) PRIMARY KEY, actor BINARY(16) NOT NULL, action_name VARCHAR(96) NOT NULL,
 resource_id BINARY(16) NOT NULL, reason VARCHAR(191), correlation_id VARCHAR(64) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
CREATE TABLE outbox (
 id BINARY(16) PRIMARY KEY, aggregate_ref BINARY(16) NOT NULL, sequence_no BIGINT NOT NULL,
 event_type VARCHAR(96) NOT NULL, payload TEXT NOT NULL, correlation_id VARCHAR(64) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), sent_at DATETIME(6),
 UNIQUE(aggregate_ref,sequence_no)
);
CREATE TABLE request_key (
 id BINARY(16) PRIMARY KEY, actor BINARY(16) NOT NULL, operation VARCHAR(191) NOT NULL,
 key_hash CHAR(64) NOT NULL, request_hash CHAR(64) NOT NULL, result_json TEXT,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), UNIQUE(actor,operation,key_hash)
);
CREATE TABLE login_delay (
 bucket CHAR(64) PRIMARY KEY, failures INT NOT NULL, retry_at DATETIME(6) NOT NULL
);
