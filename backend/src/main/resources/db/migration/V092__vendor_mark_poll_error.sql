-- S1: Persist last poll error per vendor DC request so poll/processing failures surface in anomalies.

ALTER TABLE vendor_marks
    ADD COLUMN IF NOT EXISTS last_poll_error    TEXT NULL,
    ADD COLUMN IF NOT EXISTS last_poll_error_at TIMESTAMPTZ NULL;
