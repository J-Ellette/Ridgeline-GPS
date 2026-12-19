-- Aggregate model attempts only. Failures still count against the cost ceiling.
CREATE TABLE IF NOT EXISTS attempts (
  day TEXT PRIMARY KEY,
  used INTEGER NOT NULL CHECK (used > 0)
);
