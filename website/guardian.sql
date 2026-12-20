CREATE TABLE IF NOT EXISTS reports (
  id TEXT PRIMARY KEY, event TEXT NOT NULL, agency TEXT NOT NULL, area TEXT NOT NULL,
  kind TEXT NOT NULL, severity TEXT NOT NULL, issued INTEGER NOT NULL,
  expires INTEGER, received INTEGER NOT NULL, raw TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS by_time ON reports(issued DESC, id);
CREATE TABLE IF NOT EXISTS supersedes (
  successor TEXT REFERENCES reports(id), previous TEXT NOT NULL,
  PRIMARY KEY(successor, previous)
);
CREATE INDEX IF NOT EXISTS by_previous ON supersedes(previous);
CREATE TABLE IF NOT EXISTS reviews (
  seq INTEGER PRIMARY KEY, report TEXT REFERENCES reports(id), actor TEXT NOT NULL,
  at INTEGER NOT NULL, verdict TEXT NOT NULL, note TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS by_report ON reviews(report,seq DESC);
CREATE TABLE IF NOT EXISTS polls (
  at INTEGER PRIMARY KEY, success INTEGER NOT NULL, scanned INTEGER NOT NULL,
  added INTEGER NOT NULL, rejected INTEGER NOT NULL, problem TEXT
);

-- One push decision per original NWS identifier. An empty zone means no routable target.
CREATE TABLE IF NOT EXISTS push_checks (
  report TEXT NOT NULL REFERENCES reports(id), zone TEXT NOT NULL,
  mode TEXT NOT NULL, outcome TEXT NOT NULL, checked INTEGER NOT NULL,
  deadline INTEGER, PRIMARY KEY(report,zone,mode)
);
CREATE INDEX IF NOT EXISTS push_recent ON push_checks(checked DESC);

-- Separate dispatch process; provider acceptance never implies handset receipt.
CREATE TABLE IF NOT EXISTS push_deliveries (
  report TEXT NOT NULL REFERENCES reports(id), zone TEXT NOT NULL,
  state TEXT NOT NULL, attempts INTEGER NOT NULL DEFAULT 0,
  next_attempt INTEGER NOT NULL, lease_until INTEGER, attempt_id TEXT,
  provider_id TEXT, last_status INTEGER, last_outcome TEXT,
  checked INTEGER NOT NULL, deadline INTEGER NOT NULL,
  PRIMARY KEY(report,zone)
);
CREATE INDEX IF NOT EXISTS push_dispatch_due ON push_deliveries(state,next_attempt);
CREATE INDEX IF NOT EXISTS push_dispatch_expiry ON push_deliveries(deadline);

-- Count repeated source IDs without rewriting the official record or its first receipt.
CREATE TABLE IF NOT EXISTS duplicate_reports (
  report TEXT PRIMARY KEY REFERENCES reports(id), repeats INTEGER NOT NULL, last_seen INTEGER NOT NULL
);
CREATE TRIGGER IF NOT EXISTS track_duplicate BEFORE INSERT ON reports
WHEN EXISTS(SELECT 1 FROM reports WHERE id=NEW.id)
BEGIN
  INSERT INTO duplicate_reports VALUES(NEW.id,1,NEW.received)
  ON CONFLICT(report) DO UPDATE SET repeats=repeats+1,last_seen=max(last_seen,excluded.last_seen);
END;
