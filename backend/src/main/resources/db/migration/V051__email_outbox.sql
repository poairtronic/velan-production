-- Phase 38: Email notifications outbox and per-event-type toggle settings.

CREATE TABLE email_event_settings (
    event_type  VARCHAR(64) PRIMARY KEY,
    enabled     BOOLEAN NOT NULL DEFAULT FALSE,
    updated_by  UUID REFERENCES users(id),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_email_event_settings_event_type CHECK (event_type IN (
        'QC_PENDING_DISPOSITION', 'MATERIAL_READY', 'MATERIAL_REDUCED', 'VENDOR_DC_ATTENTION',
        'ECR_DELIVERY_FAILED', 'REPLACEMENT_AWAITING_RELEASE', 'SC_DELIVERED', 'DAILY_PRIORITY_ASSIGNED'
    ))
);

INSERT INTO email_event_settings (event_type, enabled)
VALUES
    ('QC_PENDING_DISPOSITION', FALSE),
    ('MATERIAL_READY', FALSE),
    ('MATERIAL_REDUCED', FALSE),
    ('VENDOR_DC_ATTENTION', FALSE),
    ('ECR_DELIVERY_FAILED', FALSE),
    ('REPLACEMENT_AWAITING_RELEASE', FALSE),
    ('SC_DELIVERED', FALSE),
    ('DAILY_PRIORITY_ASSIGNED', FALSE)
ON CONFLICT (event_type) DO NOTHING;

CREATE TABLE email_outbox (
    id                UUID PRIMARY KEY,
    notification_id   UUID NOT NULL REFERENCES notifications(id) ON DELETE CASCADE,
    recipient_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    to_email          VARCHAR(255) NOT NULL,
    subject           VARCHAR(200) NOT NULL,
    body              TEXT NOT NULL,
    status            VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    attempts          INT NOT NULL DEFAULT 0,
    next_attempt_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_error        VARCHAR(500),
    sent_at           TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_email_outbox_notif_recipient UNIQUE (notification_id, recipient_user_id),
    CONSTRAINT chk_email_outbox_status CHECK (status IN (
        'PENDING', 'IN_FLIGHT', 'SENT', 'RETRYABLE_FAILURE', 'DEAD_LETTER', 'AMBIGUOUS'
    ))
);

CREATE INDEX idx_email_outbox_claim
    ON email_outbox (status, next_attempt_at)
    WHERE status IN ('PENDING', 'RETRYABLE_FAILURE');

CREATE INDEX idx_email_outbox_stale_in_flight
    ON email_outbox (updated_at)
    WHERE status = 'IN_FLIGHT';

CREATE INDEX idx_email_outbox_created_at
    ON email_outbox (created_at);
