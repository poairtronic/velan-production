-- Phase 14.2: Extend outbox_events for ECR sender (additive columns, AMBIGUOUS_TIMEOUT status, and dispatcher/attention indexes)

ALTER TABLE outbox_events
    ALTER COLUMN status TYPE VARCHAR(24),
    ADD COLUMN last_error         TEXT         NULL,
    ADD COLUMN last_http_status   INT          NULL,
    ADD COLUMN attempt_started_at TIMESTAMPTZ  NULL,
    ADD COLUMN ecr_report_number  VARCHAR(100) NULL,
    ADD COLUMN ecr_report_id      VARCHAR(64)  NULL;

ALTER TABLE outbox_events
    DROP CONSTRAINT chk_outbox_events_status,
    ADD CONSTRAINT chk_outbox_events_status
        CHECK (status IN (
            'PENDING',
            'IN_FLIGHT',
            'PUBLISHED',
            'RETRY_SCHEDULED',
            'DEAD_LETTER',
            'AMBIGUOUS_TIMEOUT'
        ));

CREATE INDEX idx_outbox_events_attention_status
    ON outbox_events (status, created_at)
    WHERE status IN ('IN_FLIGHT', 'RETRY_SCHEDULED', 'DEAD_LETTER', 'AMBIGUOUS_TIMEOUT');

CREATE INDEX idx_outbox_events_dispatch_queue
    ON outbox_events (status, next_retry_at)
    WHERE status IN ('PENDING', 'RETRY_SCHEDULED');
