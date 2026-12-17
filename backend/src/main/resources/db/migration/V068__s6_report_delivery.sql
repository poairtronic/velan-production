-- Overview S6: Pre-enable CONSOLIDATED_DAILY for ADMIN/MANAGEMENT + report_delivery_log
INSERT INTO user_report_preferences (user_id, report_key, enabled, updated_at)
SELECT DISTINCT ur.user_id, 'CONSOLIDATED_DAILY', TRUE, NOW()
FROM user_roles ur
JOIN roles r ON r.id = ur.role_id
WHERE r.name IN ('ADMIN', 'MANAGEMENT')
ON CONFLICT (user_id, report_key) DO NOTHING;

CREATE TABLE IF NOT EXISTS report_delivery_log (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    report_date DATE NOT NULL,
    report_keys TEXT NOT NULL,
    status      VARCHAR(24) NOT NULL,
    attempts    INTEGER NOT NULL DEFAULT 1,
    last_error  TEXT NULL,
    sent_at     TIMESTAMPTZ NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, report_date)
);
