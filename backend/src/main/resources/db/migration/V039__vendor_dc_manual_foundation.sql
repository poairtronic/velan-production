-- Phase 34.2: Vendor DC manual tracking foundation (V039)
-- Written only; not applied to any database in 34.2.

ALTER TABLE vendor_dc_trackers
    ADD COLUMN IF NOT EXISTS sc_product_id     UUID NULL,
    ADD COLUMN IF NOT EXISTS snapshot_step_id  UUID NULL,
    ADD COLUMN IF NOT EXISTS quantity_received INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS source            VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    ADD COLUMN IF NOT EXISTS rm_dc_id          VARCHAR(128) NULL,
    ADD COLUMN IF NOT EXISTS closed_reason     TEXT NULL,
    ADD COLUMN IF NOT EXISTS closed_by         UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS closed_at         TIMESTAMPTZ NULL;

ALTER TABLE vendor_dc_trackers
    ADD CONSTRAINT fk_vendor_dc_sc_product_sc
        FOREIGN KEY (sc_product_id, sc_id) REFERENCES sc_products(id, sc_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_vendor_dc_step_sc
        FOREIGN KEY (snapshot_step_id, sc_id) REFERENCES sc_product_template_steps(id, sc_id) ON DELETE RESTRICT;

ALTER TABLE vendor_dc_trackers
    DROP CONSTRAINT IF EXISTS chk_vendor_dc_trackers_status;

ALTER TABLE vendor_dc_trackers
    ADD CONSTRAINT chk_vendor_dc_trackers_status
        CHECK (status IN ('NOT_RECEIVED', 'OPEN', 'PARTIAL', 'RECEIVED', 'SHORT_CLOSED', 'CANCELLED'));

ALTER TABLE vendor_dc_trackers
    ADD CONSTRAINT chk_vendor_dc_qty_received_non_negative
        CHECK (quantity_received >= 0),
    ADD CONSTRAINT chk_vendor_dc_qty_received_lte_sent
        CHECK (quantity_received <= quantity_sent),
    ADD CONSTRAINT chk_vendor_dc_source
        CHECK (source IN ('MANUAL', 'RM'));

CREATE UNIQUE INDEX IF NOT EXISTS uq_vendor_dc_source_rm_dc_id
    ON vendor_dc_trackers (source, rm_dc_id)
    WHERE rm_dc_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_vendor_dc_trackers_product_step
    ON vendor_dc_trackers (sc_product_id, snapshot_step_id)
    WHERE sc_product_id IS NOT NULL;

-- Permissions per Q34-7
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    v.perm_uuid,
    r.id,
    v.perm_code
FROM roles r
JOIN (VALUES
    ('PM',       '22222222-2222-4222-8222-000000000041'::uuid, 'VENDOR_DC_MANAGE'),
    ('PM',       '22222222-2222-4222-8222-000000000042'::uuid, 'VENDOR_RETURN_TAG'),
    ('QC',       '22222222-2222-4222-8222-000000000043'::uuid, 'VENDOR_RETURN_TAG'),
    ('QC',       '22222222-2222-4222-8222-000000000044'::uuid, 'VENDOR_TRACKING_VIEW')
) AS v(role_name, perm_uuid, perm_code) ON v.role_name = r.name
ON CONFLICT DO NOTHING;

-- Q34-13: Revoke VENDOR_RETURN_TAG from OPERATOR (QC + PM only)
DELETE FROM role_permissions
WHERE role_id = (SELECT id FROM roles WHERE name = 'OPERATOR')
  AND permission = 'VENDOR_RETURN_TAG';
