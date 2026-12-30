ALTER TABLE quarantine ADD COLUMN object_key VARCHAR(191) UNIQUE;
ALTER TABLE quarantine MODIFY COLUMN content LONGBLOB NULL;
CREATE TABLE media_journal (
 object_key VARCHAR(191) PRIMARY KEY, media_id CHAR(36) NOT NULL, backend VARCHAR(80) NOT NULL,
 checksum CHAR(64) NOT NULL, phase VARCHAR(12) NOT NULL, recorded DATETIME(6) NOT NULL,
 removed DATETIME(6), created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
CREATE INDEX media_cleanup ON media_journal(phase,recorded);
