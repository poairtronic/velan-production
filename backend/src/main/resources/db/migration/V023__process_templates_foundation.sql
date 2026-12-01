-- Phase 15.2: Process templates foundation (status, version, unique name/code, snapshot step link, apply reports, permissions)

-- 1. Extend process_templates with lifecycle status, optimistic-lock version, and case-insensitive unique indexes
ALTER TABLE process_templates
    ADD COLUMN status  VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

UPDATE process_templates
SET status = CASE WHEN active THEN 'ACTIVE' ELSE 'INACTIVE' END;

ALTER TABLE process_templates
    ADD CONSTRAINT chk_process_templates_status
        CHECK (status IN ('DRAFT', 'ACTIVE', 'INACTIVE')),
    ADD CONSTRAINT chk_process_templates_active_status_sync
        CHECK (active = (status = 'ACTIVE'));

CREATE UNIQUE INDEX uq_process_templates_name_lower
    ON process_templates (LOWER(TRIM(name)));

CREATE UNIQUE INDEX uq_process_templates_code_lower
    ON process_templates (LOWER(code));

-- 2. Link sc_product_template_steps back to originating process_template_steps (nullable for survival on master step edits)
ALTER TABLE sc_product_template_steps
    ADD COLUMN source_template_step_id UUID NULL REFERENCES process_template_steps(id) ON DELETE SET NULL;

CREATE INDEX idx_sc_pts_source_template_step_id
    ON sc_product_template_steps (source_template_step_id)
    WHERE source_template_step_id IS NOT NULL;

-- 3. Dedicated template-apply report tables (Option B: persisted for PM/Admin review and idempotent re-run)
CREATE TABLE template_apply_reports (
    id               UUID PRIMARY KEY,
    template_id      UUID NOT NULL REFERENCES process_templates(id) ON DELETE RESTRICT,
    template_version BIGINT NOT NULL,
    preview_token    VARCHAR(128) NOT NULL,
    applied_by       UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    applied_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    total_count      INT NOT NULL DEFAULT 0 CHECK (total_count >= 0),
    updated_count    INT NOT NULL DEFAULT 0 CHECK (updated_count >= 0),
    skipped_count    INT NOT NULL DEFAULT 0 CHECK (skipped_count >= 0),
    failed_count     INT NOT NULL DEFAULT 0 CHECK (failed_count >= 0),
    CONSTRAINT uq_template_apply_reports_token UNIQUE (template_id, preview_token)
);

CREATE INDEX idx_template_apply_reports_template_applied
    ON template_apply_reports (template_id, applied_at DESC);

CREATE INDEX idx_template_apply_reports_applied_by
    ON template_apply_reports (applied_by);

CREATE TABLE template_apply_report_items (
    id                     UUID PRIMARY KEY,
    report_id              UUID NOT NULL REFERENCES template_apply_reports(id) ON DELETE RESTRICT,
    sc_id                  UUID NOT NULL REFERENCES sc_headers(id) ON DELETE RESTRICT,
    sc_number              VARCHAR(64) NOT NULL,
    sc_product_id          UUID NOT NULL,
    product_id             UUID NOT NULL REFERENCES products(id) ON DELETE RESTRICT,
    product_name           VARCHAR(150) NOT NULL,
    outcome                VARCHAR(16) NOT NULL,
    max_started_step_order INT NULL,
    reason                 TEXT NULL,
    CONSTRAINT chk_tari_outcome CHECK (outcome IN ('UPDATED', 'SKIPPED', 'FAILED')),
    CONSTRAINT fk_tari_sc_product_sc FOREIGN KEY (sc_product_id, sc_id) REFERENCES sc_products(id, sc_id) ON DELETE RESTRICT,
    CONSTRAINT uq_tari_report_product UNIQUE (report_id, sc_product_id)
);

CREATE INDEX idx_tari_report_id ON template_apply_report_items (report_id);
CREATE INDEX idx_tari_sc_product_id ON template_apply_report_items (sc_product_id);

-- 4. Seed process template permissions in role_permissions
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    ('22222222-2222-4222-b222-' || lpad(to_hex(row_number() OVER (ORDER BY r.name, p.perm)), 12, '0'))::uuid,
    r.id,
    p.perm
FROM roles r
JOIN (VALUES
    ('ADMIN', 'TEMPLATE_VIEW'),
    ('ADMIN', 'TEMPLATE_MANAGE'),
    ('ADMIN', 'TEMPLATE_DEACTIVATE'),
    ('PM', 'TEMPLATE_VIEW'),
    ('PM', 'TEMPLATE_MANAGE'),
    ('DESIGNER', 'TEMPLATE_VIEW'),
    ('OPERATOR', 'TEMPLATE_VIEW'),
    ('QC', 'TEMPLATE_VIEW'),
    ('MANAGEMENT', 'TEMPLATE_VIEW')
) AS p(role_name, perm) ON p.role_name = r.name
ON CONFLICT (role_id, permission) DO NOTHING;
