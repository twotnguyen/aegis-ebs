-- AEGIS v4 additive migration for PostgreSQL: SHA-256 hash-chain columns on audit_events.
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS seq_no BIGINT;
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS prev_hash TEXT;
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS entry_hash TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS idx_audit_events_seq_no ON audit_events(seq_no);

CREATE OR REPLACE FUNCTION aegis_audit_events_require_chain()
RETURNS trigger AS $$
BEGIN
  IF (NEW.seq_no IS NULL) <> (NEW.prev_hash IS NULL)
     OR (NEW.seq_no IS NULL) <> (NEW.entry_hash IS NULL) THEN
    RAISE EXCEPTION 'audit_events partial hash-chain metadata is forbidden';
  END IF;
  IF NEW.seq_no IS NULL
     AND EXISTS (SELECT 1 FROM audit_events WHERE seq_no IS NOT NULL) THEN
    RAISE EXCEPTION 'audit_events unchained insert forbidden once hash-chain started';
  END IF;
  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS audit_events_require_chain ON audit_events;
CREATE TRIGGER audit_events_require_chain
  BEFORE INSERT ON audit_events
  FOR EACH ROW EXECUTE FUNCTION aegis_audit_events_require_chain();
