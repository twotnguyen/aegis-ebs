-- AEGIS v4 additive migration for PostgreSQL: SHA-256 hash-chain columns on audit_events.
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS seq_no BIGINT;
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS prev_hash TEXT;
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS entry_hash TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS idx_audit_events_seq_no ON audit_events(seq_no);
