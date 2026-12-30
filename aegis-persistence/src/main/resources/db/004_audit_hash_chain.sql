-- AEGIS v4 additive migration: SHA-256 hash-chain columns on audit_events.
-- Existing legacy rows remain NULL so upgraded DBs do not violate 003 triggers;
-- new partial-metadata inserts are always blocked, and unchained inserts are
-- blocked once the hash-chain has started.
ALTER TABLE audit_events ADD COLUMN seq_no INTEGER;
ALTER TABLE audit_events ADD COLUMN prev_hash TEXT;
ALTER TABLE audit_events ADD COLUMN entry_hash TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS idx_audit_events_seq_no ON audit_events(seq_no);

CREATE TRIGGER IF NOT EXISTS audit_events_no_partial_chain
BEFORE INSERT ON audit_events
WHEN (NEW.seq_no IS NULL) != (NEW.prev_hash IS NULL)
  OR (NEW.seq_no IS NULL) != (NEW.entry_hash IS NULL)
BEGIN SELECT RAISE(ABORT, 'audit_events partial hash-chain metadata is forbidden'); END;

CREATE TRIGGER IF NOT EXISTS audit_events_no_unchained_after_start
BEFORE INSERT ON audit_events
WHEN NEW.seq_no IS NULL
  AND EXISTS (SELECT 1 FROM audit_events WHERE seq_no IS NOT NULL)
BEGIN SELECT RAISE(ABORT, 'audit_events unchained insert forbidden once hash-chain started'); END;
