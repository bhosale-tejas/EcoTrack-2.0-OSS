CREATE TABLE inference_job (
 id BINARY(16) PRIMARY KEY, owner_ref BINARY(16) NOT NULL,
 active_thread BINARY(16) UNIQUE, prompt_id BINARY(16) NOT NULL,
 status VARCHAR(16) NOT NULL, expires DATETIME(6) NOT NULL,
 response TEXT, created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(prompt_id) REFERENCES prompt_revision(id)
);
CREATE INDEX job_recovery ON inference_job(status,expires);
ALTER TABLE provider_call ADD COLUMN job_id BINARY(16);
ALTER TABLE provider_call ADD COLUMN attempt_id BINARY(16) UNIQUE;
ALTER TABLE provider_call ADD COLUMN outcome VARCHAR(16) DEFAULT 'COMPLETED';
ALTER TABLE provider_call ADD COLUMN input_tokens INT;
ALTER TABLE provider_call ADD COLUMN output_tokens INT;
CREATE INDEX job_usage ON provider_call(job_id);
