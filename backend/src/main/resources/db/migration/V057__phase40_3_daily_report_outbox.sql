ALTER TABLE notification_policy_rules
    DROP CONSTRAINT IF EXISTS chk_notification_policy_event_type;

ALTER TABLE notification_policy_rules
    ADD CONSTRAINT chk_notification_policy_event_type CHECK (event_type IN (
        'QC_PENDING_DISPOSITION',
        'MATERIAL_READY',
        'MATERIAL_REDUCED',
        'VENDOR_DC_ATTENTION',
        'ECR_DELIVERY_FAILED',
        'REPLACEMENT_AWAITING_RELEASE',
        'SC_DELIVERED',
        'DAILY_PRIORITY_ASSIGNED',
        'DAILY_REPORT_READY'
    ));

INSERT INTO notification_policy_rules (id, event_type, role_code, enabled, default_priority, updated_at)
VALUES
    (gen_random_uuid(), 'DAILY_REPORT_READY', 'ADMIN', TRUE, 'NORMAL', NOW()),
    (gen_random_uuid(), 'DAILY_REPORT_READY', 'MANAGEMENT', TRUE, 'NORMAL', NOW())
ON CONFLICT (event_type, role_code) DO NOTHING;

ALTER TABLE email_outbox
    ALTER COLUMN notification_id DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS attachment_storage_key VARCHAR(512),
    ADD COLUMN IF NOT EXISTS attachment_filename VARCHAR(255),
    ADD COLUMN IF NOT EXISTS report_date DATE;

CREATE UNIQUE INDEX IF NOT EXISTS uq_email_outbox_report_recipient
    ON email_outbox (report_date, to_email)
    WHERE report_date IS NOT NULL;
