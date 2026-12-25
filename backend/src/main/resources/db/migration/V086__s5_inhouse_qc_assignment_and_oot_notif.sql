-- S5: In-house QC assignment columns and QC_PASSED_OPERATOR_OOT notification event type.

-- 1. Optional QC assignment on piece_operations (never restricts other QC users of the section)
ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS qc_assigned_to UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS qc_assigned_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS qc_assigned_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT;

CREATE INDEX IF NOT EXISTS idx_piece_operations_qc_assigned_to
    ON piece_operations (qc_assigned_to)
    WHERE qc_assigned_to IS NOT NULL;

-- 2. Extend notification event_type CHECK constraints with QC_PASSED_OPERATOR_OOT
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS chk_notifications_event_type;

ALTER TABLE notifications
    ADD CONSTRAINT chk_notifications_event_type CHECK (event_type IN (
        'QC_PENDING_DISPOSITION',
        'MATERIAL_READY',
        'MATERIAL_REDUCED',
        'VENDOR_DC_ATTENTION',
        'ECR_DELIVERY_FAILED',
        'REPLACEMENT_AWAITING_RELEASE',
        'SC_DELIVERED',
        'DAILY_PRIORITY_ASSIGNED',
        'DAILY_REPORT_READY',
        'QC_PASSED_OPERATOR_OOT'
    ));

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
        'DAILY_REPORT_READY',
        'QC_PASSED_OPERATOR_OOT'
    ));

ALTER TABLE user_notification_overrides
    DROP CONSTRAINT IF EXISTS chk_user_notification_overrides_event_type;

ALTER TABLE user_notification_overrides
    ADD CONSTRAINT chk_user_notification_overrides_event_type CHECK (event_type IN (
        'QC_PENDING_DISPOSITION',
        'MATERIAL_READY',
        'MATERIAL_REDUCED',
        'VENDOR_DC_ATTENTION',
        'ECR_DELIVERY_FAILED',
        'REPLACEMENT_AWAITING_RELEASE',
        'SC_DELIVERED',
        'DAILY_PRIORITY_ASSIGNED',
        'DAILY_REPORT_READY',
        'QC_PASSED_OPERATOR_OOT'
    ));

ALTER TABLE email_event_settings
    DROP CONSTRAINT IF EXISTS chk_email_event_settings_event_type;

ALTER TABLE email_event_settings
    ADD CONSTRAINT chk_email_event_settings_event_type CHECK (event_type IN (
        'QC_PENDING_DISPOSITION',
        'MATERIAL_READY',
        'MATERIAL_REDUCED',
        'VENDOR_DC_ATTENTION',
        'ECR_DELIVERY_FAILED',
        'REPLACEMENT_AWAITING_RELEASE',
        'SC_DELIVERED',
        'DAILY_PRIORITY_ASSIGNED',
        'DAILY_REPORT_READY',
        'QC_PASSED_OPERATOR_OOT'
    ));

-- 3. Seed ADMIN-only in-app reminder policy rule (email disabled)
INSERT INTO notification_policy_rules (id, event_type, role_code, enabled, default_priority, updated_at)
VALUES (gen_random_uuid(), 'QC_PASSED_OPERATOR_OOT', 'ADMIN', TRUE, 'HIGH', NOW())
ON CONFLICT (event_type, role_code) DO NOTHING;

INSERT INTO email_event_settings (event_type, enabled)
VALUES ('QC_PASSED_OPERATOR_OOT', FALSE)
ON CONFLICT (event_type) DO NOTHING;
