CREATE TABLE daily_report_runs (
    id              UUID PRIMARY KEY,
    report_date     DATE NOT NULL UNIQUE,
    status          VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'GENERATED', 'FAILED')),
    attempt_count   INT NOT NULL DEFAULT 0,
    last_error      TEXT,
    storage_key     VARCHAR(500),
    generated_at    TIMESTAMPTZ,
    file_deleted_at TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_daily_report_runs_status ON daily_report_runs (status);
