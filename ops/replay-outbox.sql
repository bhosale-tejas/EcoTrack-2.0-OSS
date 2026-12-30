-- Run on one publisher only after independent review. Bind @event_id (UUID), @operator_id
-- (UUID), @ticket (incident ID) and @expected_attempts. Missing inputs authorize nothing.
-- Provision this append-only journal once with the migration principal.
CREATE TABLE IF NOT EXISTS outbox_recovery (
 replay_id BINARY(16) PRIMARY KEY, event_id BINARY(16) NOT NULL, operator_id BINARY(16) NOT NULL,
 ticket VARCHAR(64) NOT NULL, previous_attempts INT NOT NULL,
 recorded DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), UNIQUE(event_id,ticket)
);
START TRANSACTION;
SET @replay_id=UUID_TO_BIN(UUID());
INSERT INTO outbox_recovery(replay_id,event_id,operator_id,ticket,previous_attempts)
SELECT @replay_id,id,UUID_TO_BIN(@operator_id),@ticket,attempts FROM outbox
WHERE id=UUID_TO_BIN(@event_id) AND sent_at IS NULL AND attempts>=5 AND attempts=@expected_attempts
AND @ticket REGEXP '^[A-Za-z0-9_-]{4,64}$' AND IS_UUID(@operator_id)=1 FOR UPDATE;
UPDATE outbox o JOIN outbox_recovery r ON r.event_id=o.id AND r.replay_id=@replay_id
SET o.retry_at=UTC_TIMESTAMP(6),o.attempts=0 WHERE o.sent_at IS NULL AND o.attempts=r.previous_attempts;
COMMIT;
