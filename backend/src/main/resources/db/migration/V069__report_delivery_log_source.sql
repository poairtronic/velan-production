-- Overview S6: allow multiple SEND_NOW rows per day; enforce uniqueness only for SCHEDULED
ALTER TABLE report_delivery_log
    DROP CONSTRAINT IF EXISTS report_delivery_log_user_id_report_date_key;

ALTER TABLE report_delivery_log
    ADD COLUMN IF NOT EXISTS source VARCHAR(16) NOT NULL DEFAULT 'SEND_NOW';

CREATE UNIQUE INDEX IF NOT EXISTS uq_report_delivery_scheduled
    ON report_delivery_log (user_id, report_date)
    WHERE source = 'SCHEDULED';
