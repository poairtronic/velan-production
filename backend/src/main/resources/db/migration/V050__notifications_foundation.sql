-- Phase 37.2: Notifications foundation (tables, indexes, policy matrix, default policy seeds).
-- No FK to sc_headers or any SC data (C3): purge_sc never touches notifications; 30-day retention sweep cleans them.

CREATE TABLE notifications (
    id              UUID PRIMARY KEY,
    event_type      VARCHAR(64) NOT NULL,
    priority        VARCHAR(16) NOT NULL,
    title           VARCHAR(200) NOT NULL,
    body            TEXT NOT NULL,
    link_type       VARCHAR(40),
    link_target_id  UUID,
    dedupe_key      VARCHAR(160),
    metadata_json   JSONB,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ,
    CONSTRAINT chk_notifications_priority CHECK (priority IN ('CRITICAL', 'HIGH', 'NORMAL', 'LOW')),
    CONSTRAINT chk_notifications_event_type CHECK (event_type IN (
        'QC_PENDING_DISPOSITION', 'MATERIAL_READY', 'MATERIAL_REDUCED', 'VENDOR_DC_ATTENTION',
        'ECR_DELIVERY_FAILED', 'REPLACEMENT_AWAITING_RELEASE', 'SC_DELIVERED', 'DAILY_PRIORITY_ASSIGNED'
    ))
);

CREATE INDEX idx_notifications_expires_at
    ON notifications (expires_at)
    WHERE expires_at IS NOT NULL;

CREATE TABLE notification_recipients (
    id              UUID PRIMARY KEY,
    notification_id UUID NOT NULL REFERENCES notifications(id) ON DELETE CASCADE,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    dedupe_key      VARCHAR(160),
    is_read         BOOLEAN NOT NULL DEFAULT FALSE,
    read_at         TIMESTAMPTZ,
    is_dismissed    BOOLEAN NOT NULL DEFAULT FALSE,
    dismissed_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_notification_recipients_notif_user UNIQUE (notification_id, user_id)
);

CREATE INDEX idx_notification_recipients_inbox
    ON notification_recipients (user_id, is_dismissed, created_at DESC);

CREATE INDEX idx_notification_recipients_unread
    ON notification_recipients (user_id, is_read)
    WHERE is_dismissed = FALSE;

CREATE UNIQUE INDEX uq_notification_recipients_user_dedupe
    ON notification_recipients (user_id, dedupe_key)
    WHERE dedupe_key IS NOT NULL;

CREATE TABLE notification_policy_rules (
    id               UUID PRIMARY KEY,
    event_type       VARCHAR(64) NOT NULL,
    role_code        VARCHAR(32) NOT NULL,
    enabled          BOOLEAN NOT NULL DEFAULT TRUE,
    default_priority VARCHAR(16) NOT NULL,
    updated_by       UUID REFERENCES users(id),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_notification_policy_event_role UNIQUE (event_type, role_code),
    CONSTRAINT chk_notification_policy_priority CHECK (default_priority IN ('CRITICAL', 'HIGH', 'NORMAL', 'LOW')),
    CONSTRAINT chk_notification_policy_event_type CHECK (event_type IN (
        'QC_PENDING_DISPOSITION', 'MATERIAL_READY', 'MATERIAL_REDUCED', 'VENDOR_DC_ATTENTION',
        'ECR_DELIVERY_FAILED', 'REPLACEMENT_AWAITING_RELEASE', 'SC_DELIVERED', 'DAILY_PRIORITY_ASSIGNED'
    ))
);

CREATE TABLE user_notification_overrides (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    event_type  VARCHAR(64) NOT NULL,
    enabled     BOOLEAN NOT NULL,
    updated_by  UUID NOT NULL REFERENCES users(id),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_user_notification_overrides_user_event UNIQUE (user_id, event_type),
    CONSTRAINT chk_user_notification_overrides_event_type CHECK (event_type IN (
        'QC_PENDING_DISPOSITION', 'MATERIAL_READY', 'MATERIAL_REDUCED', 'VENDOR_DC_ATTENTION',
        'ECR_DELIVERY_FAILED', 'REPLACEMENT_AWAITING_RELEASE', 'SC_DELIVERED', 'DAILY_PRIORITY_ASSIGNED'
    ))
);

-- Default policy matrix seeds (8 v1 event types x relevant roles).
INSERT INTO notification_policy_rules (id, event_type, role_code, enabled, default_priority)
VALUES
    ('00000000-0000-0050-0001-000000000001'::uuid, 'QC_PENDING_DISPOSITION',      'PM',         TRUE,  'HIGH'),
    ('00000000-0000-0050-0001-000000000002'::uuid, 'MATERIAL_READY',              'PM',         TRUE,  'NORMAL'),
    ('00000000-0000-0050-0001-000000000003'::uuid, 'MATERIAL_REDUCED',            'PM',         TRUE,  'CRITICAL'),
    ('00000000-0000-0050-0001-000000000004'::uuid, 'VENDOR_DC_ATTENTION',         'PM',         TRUE,  'HIGH'),
    ('00000000-0000-0050-0001-000000000005'::uuid, 'VENDOR_DC_ATTENTION',         'QC',         TRUE,  'NORMAL'),
    ('00000000-0000-0050-0001-000000000006'::uuid, 'ECR_DELIVERY_FAILED',         'PM',         TRUE,  'CRITICAL'),
    ('00000000-0000-0050-0001-000000000007'::uuid, 'ECR_DELIVERY_FAILED',         'ADMIN',      TRUE,  'CRITICAL'),
    ('00000000-0000-0050-0001-000000000008'::uuid, 'REPLACEMENT_AWAITING_RELEASE','PM',         TRUE,  'HIGH'),
    ('00000000-0000-0050-0001-000000000009'::uuid, 'SC_DELIVERED',                'PM',         TRUE,  'NORMAL'),
    ('00000000-0000-0050-0001-000000000010'::uuid, 'SC_DELIVERED',                'MANAGEMENT', TRUE,  'NORMAL'),
    ('00000000-0000-0050-0001-000000000011'::uuid, 'DAILY_PRIORITY_ASSIGNED',     'OPERATOR',   TRUE,  'NORMAL')
ON CONFLICT (event_type, role_code) DO NOTHING;
