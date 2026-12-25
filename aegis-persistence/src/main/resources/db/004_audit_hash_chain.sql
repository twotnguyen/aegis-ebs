-- AEGIS v4 additive migration: SHA-256 hash-chain columns on audit_events.
-- Existing legacy rows remain NULL so upgraded DBs do not violate 003 triggers.
ALTER TABLE audit_events ADD COLUMN seq_no INTEGER;
ALTER TABLE audit_events ADD COLUMN prev_hash TEXT;
ALTER TABLE audit_events ADD COLUMN entry_hash TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS idx_audit_events_seq_no ON audit_events(seq_no);
