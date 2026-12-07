-- Phase 20.2: Files and drawings foundation
-- (preflight on drawing_documents, superseded/versioning columns & partial index, DRAWING_VIEW role grants)

-- 1. Preflight check: fail loudly if any unexpected drawing_documents rows exist without valid state
DO $$
DECLARE
    v_count BIGINT;
BEGIN
    SELECT COUNT(*) INTO v_count FROM drawing_documents;
    IF v_count > 0 THEN
        RAISE EXCEPTION 'V029 preflight failed: drawing_documents must be empty before adding versioning columns (found % rows)', v_count;
    END IF;
END $$;

-- 2. Add versioning and superseding metadata to drawing_documents (Q20-8)
ALTER TABLE drawing_documents
    ADD COLUMN is_current               BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN version_no               INT NOT NULL DEFAULT 1 CHECK (version_no >= 1),
    ADD COLUMN superseded_at            TIMESTAMPTZ NULL,
    ADD COLUMN superseded_by            UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN superseded_by_drawing_id UUID NULL REFERENCES drawing_documents(id) ON DELETE SET NULL;

ALTER TABLE drawing_documents
    DROP CONSTRAINT chk_drawing_kind_sc,
    ADD CONSTRAINT chk_drawing_kind_sc
        CHECK (
            (kind = 'PRODUCT_DRAWING' AND (sc_id IS NULL OR sc_product_id IS NOT NULL))
            OR (kind IN ('SC_DRAWING', 'REVISION_DRAWING') AND sc_id IS NOT NULL)
        );

ALTER TABLE drawing_documents
    ADD CONSTRAINT chk_drawing_documents_superseded_state
        CHECK (
            (is_current = TRUE AND superseded_at IS NULL AND superseded_by IS NULL AND superseded_by_drawing_id IS NULL)
            OR (is_current = FALSE AND superseded_at IS NOT NULL)
        );

CREATE INDEX idx_drawing_documents_sc_product_current
    ON drawing_documents (sc_id, sc_product_id)
    WHERE is_current = TRUE;

CREATE INDEX idx_drawing_documents_product_current
    ON drawing_documents (product_id)
    WHERE is_current = TRUE AND product_id IS NOT NULL;

CREATE INDEX idx_drawing_documents_superseded_by
    ON drawing_documents (superseded_by_drawing_id)
    WHERE superseded_by_drawing_id IS NOT NULL;

-- 3. Seed DRAWING_VIEW for ADMIN, PM, DESIGNER, OPERATOR, QC (not MANAGEMENT; Q20-4)
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    ('22222222-2222-4222-d222-' || lpad(to_hex(row_number() OVER (ORDER BY r.name)), 12, '0'))::uuid,
    r.id,
    'DRAWING_VIEW'
FROM roles r
WHERE r.name IN ('ADMIN', 'PM', 'DESIGNER', 'OPERATOR', 'QC')
ON CONFLICT (role_id, permission) DO NOTHING;
