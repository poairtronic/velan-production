-- Overview S5: Reports Catalog & User Report Preferences
CREATE TABLE IF NOT EXISTS report_catalog (
    key                 VARCHAR(64) PRIMARY KEY,
    name                VARCHAR(120) NOT NULL,
    description         TEXT NOT NULL DEFAULT '',
    module              VARCHAR(64) NOT NULL,
    required_permission VARCHAR(64) NOT NULL,
    enabled             BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order          INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS user_report_preferences (
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    report_key  VARCHAR(64) NOT NULL REFERENCES report_catalog(key) ON DELETE CASCADE,
    enabled     BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, report_key)
);

INSERT INTO report_catalog (key, name, description, module, required_permission, enabled, sort_order)
VALUES
  ('CONSOLIDATED_DAILY', 'Consolidated Daily Report', 'Existing 9 AM IST consolidated production workbook.', 'report', 'REPORT_EXPORT', true, 1),
  ('SC_PROGRESS', 'SC Progress', 'Active and completed Size Card progress, piece counts, and delayed status.', 'dashboard', 'DASHBOARD_APP_VIEW', true, 2),
  ('DELAYED_SCS', 'Delayed SCs', 'Open and completed-late operations with target days and days over.', 'execution', 'PLANNING_VIEW', true, 3),
  ('WAITING_HALL', 'Waiting Hall by Stage', 'Pieces currently in WAITING status grouped by in-house stage (-I).', 'execution', 'DASHBOARD_APP_VIEW', true, 4),
  ('REJECTIONS_REWORK', 'Rejections & Rework', 'QC inspections with operator attribution, decision, and remarks.', 'quality', 'QC_INSPECT', true, 5),
  ('VENDOR_DCS', 'Vendor DCs & Returns', 'Open and received vendor DCs with days open and overdue flag.', 'vendor', 'VENDOR_TRACKING_VIEW', true, 6)
ON CONFLICT (key) DO NOTHING;
