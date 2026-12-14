INSERT INTO notification_policy_rules (id, event_type, role_code, enabled, default_priority, updated_at)
VALUES
    (gen_random_uuid(), 'DAILY_REPORT_READY', 'ADMIN', TRUE, 'NORMAL', NOW()),
    (gen_random_uuid(), 'DAILY_REPORT_READY', 'MANAGEMENT', TRUE, 'NORMAL', NOW())
ON CONFLICT (event_type, role_code) DO NOTHING;

ALTER TABLE email_outbox
    ADD COLUMN IF NOT EXISTS attachment_storage_key VARCHAR(512),
    ADD COLUMN IF NOT EXISTS attachment_filename VARCHAR(255),
    ADD COLUMN IF NOT EXISTS report_date DATE;

CREATE UNIQUE INDEX IF NOT EXISTS uq_email_outbox_report_recipient
    ON email_outbox (report_date, to_email)
    WHERE report_date IS NOT NULL;
