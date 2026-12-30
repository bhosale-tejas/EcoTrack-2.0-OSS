CREATE TABLE dispatch_lock (id INT PRIMARY KEY);
INSERT INTO dispatch_lock VALUES(1);
CREATE TABLE complaint (
 id BINARY(16) PRIMARY KEY, citizen BINARY(16) NOT NULL, reference VARCHAR(64) UNIQUE NOT NULL,
 title VARCHAR(191) NOT NULL, description TEXT NOT NULL, category VARCHAR(32) NOT NULL,
 requested VARCHAR(12) NOT NULL, priority VARCHAR(12) NOT NULL,
 latitude DECIMAL(22,9) NOT NULL CHECK(latitude BETWEEN -90 AND 90),
 longitude DECIMAL(22,9) NOT NULL CHECK(longitude BETWEEN -180 AND 180),
 state VARCHAR(32) NOT NULL, created_at DATETIME(6) NOT NULL, warning_at DATETIME(6) NOT NULL,
 due DATETIME(6) NOT NULL, retry_at DATETIME(6) NOT NULL, version BIGINT DEFAULT 0 NOT NULL
);
CREATE INDEX queue_scan ON complaint(state,retry_at);
CREATE INDEX owner_list ON complaint(citizen,created_at);
CREATE TABLE worker (
 id BINARY(16) PRIMARY KEY, account_ref BINARY(16) NOT NULL UNIQUE, available BOOLEAN NOT NULL,
 capacity INT NOT NULL, active_count INT NOT NULL DEFAULT 0, CHECK(active_count BETWEEN 0 AND capacity),
 latitude DECIMAL(22,9), longitude DECIMAL(22,9), located DATETIME(6), area VARCHAR(32) NOT NULL
);
CREATE TABLE skill(worker_id BINARY(16) NOT NULL,category VARCHAR(32) NOT NULL,
 PRIMARY KEY(worker_id,category), FOREIGN KEY(worker_id) REFERENCES worker(id));
CREATE TABLE assignment (
 id BINARY(16) PRIMARY KEY, complaint_id BINARY(16) NOT NULL, worker_id BINARY(16) NOT NULL,
 assigned_by BINARY(16), reason VARCHAR(191), active_slot INT CHECK(active_slot IS NULL OR active_slot=1),
 created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6), UNIQUE(complaint_id,active_slot),
 FOREIGN KEY(complaint_id) REFERENCES complaint(id), FOREIGN KEY(worker_id) REFERENCES worker(id)
);
CREATE INDEX workload ON assignment(worker_id,active_slot);
CREATE TABLE resolution(id BINARY(16) PRIMARY KEY,assignment_id BINARY(16) NOT NULL UNIQUE,
 summary TEXT NOT NULL,verify_by DATETIME(6) NOT NULL, state VARCHAR(32) NOT NULL,
 FOREIGN KEY(assignment_id) REFERENCES assignment(id));
CREATE TABLE review_case(id BINARY(16) PRIMARY KEY, complaint_id BINARY(16) NOT NULL,kind VARCHAR(32) NOT NULL,
 reporter BINARY(16) NOT NULL,reason VARCHAR(191),decision VARCHAR(32),reviewer BINARY(16),
 FOREIGN KEY(complaint_id) REFERENCES complaint(id));
CREATE TABLE evidence(id BINARY(16) PRIMARY KEY,complaint_id BINARY(16),assignment_id BINARY(16),
 actor BINARY(16) NOT NULL,kind VARCHAR(32) NOT NULL,digest CHAR(64) NOT NULL,media VARCHAR(32) NOT NULL,
 quarantine MEDIUMBLOB NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(complaint_id) REFERENCES complaint(id),FOREIGN KEY(assignment_id) REFERENCES assignment(id));
CREATE TABLE transition_log(id BIGINT AUTO_INCREMENT PRIMARY KEY,complaint_id BINARY(16) NOT NULL,
 actor BINARY(16) NOT NULL,previous_state VARCHAR(32),next_state VARCHAR(32) NOT NULL,reason VARCHAR(191),
 created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),FOREIGN KEY(complaint_id) REFERENCES complaint(id));
CREATE TABLE escalation(id BINARY(16) PRIMARY KEY,complaint_id BINARY(16) NOT NULL,stage INT NOT NULL,
 UNIQUE(complaint_id,stage),FOREIGN KEY(complaint_id) REFERENCES complaint(id));
CREATE TABLE sla_policy(id BINARY(16) PRIMARY KEY,category VARCHAR(32) NOT NULL,priority VARCHAR(12) NOT NULL,
 revision INT NOT NULL,duration_seconds INT NOT NULL,UNIQUE(category,priority,revision));
CREATE TABLE audit_log(id BIGINT AUTO_INCREMENT PRIMARY KEY,actor BINARY(16) NOT NULL,operation VARCHAR(191) NOT NULL,
 target BINARY(16) NOT NULL,reason VARCHAR(191),revision INT NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6));
CREATE TABLE request_key(actor BINARY(16) NOT NULL,operation VARCHAR(191) NOT NULL,key_hash CHAR(64) NOT NULL,
 request_hash CHAR(64) NOT NULL,result_json TEXT NOT NULL,PRIMARY KEY(actor,operation,key_hash));
CREATE TABLE outbox(id BINARY(16) PRIMARY KEY,aggregate_ref BINARY(16) NOT NULL,sequence_no BIGINT NOT NULL,
 event_type VARCHAR(96) NOT NULL,payload TEXT NOT NULL,correlation_id VARCHAR(64) NOT NULL,
 created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),sent_at DATETIME(6),attempts INT DEFAULT 0 NOT NULL,
 retry_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),UNIQUE(aggregate_ref,sequence_no));
