-- Phase 22.2: Material-issued gate foundation (Q22-8: lazy sc_product_material table; no columns on sc_products)

CREATE TABLE sc_product_material (
    id              UUID PRIMARY KEY,
    sc_product_id   UUID NOT NULL UNIQUE,
    sc_id           UUID NOT NULL REFERENCES sc_headers(id) ON DELETE RESTRICT,
    status          VARCHAR(24) NOT NULL DEFAULT 'NOT_ISSUED',
    source          VARCHAR(16) NOT NULL,
    rm_issue_ref    VARCHAR(128) NULL,
    issued_qty      NUMERIC(14,3) NULL,
    requested_qty   NUMERIC(14,3) NULL,
    issued_at       TIMESTAMPTZ NULL,
    last_checked_at TIMESTAMPTZ NULL,
    override_by     UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    override_reason TEXT NULL,
    revoked_by      UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    revoked_reason  TEXT NULL,
    revoked_at      TIMESTAMPTZ NULL,
    version         BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_sc_pm_product_sc FOREIGN KEY (sc_product_id, sc_id)
        REFERENCES sc_products(id, sc_id) ON DELETE RESTRICT,
    CONSTRAINT chk_sc_pm_status CHECK (status IN ('NOT_ISSUED', 'PARTIALLY_ISSUED', 'ISSUED')),
    CONSTRAINT chk_sc_pm_source CHECK (source IN ('RM', 'MANUAL')),
    CONSTRAINT chk_sc_pm_issued_qty_non_neg CHECK (issued_qty IS NULL OR issued_qty >= 0),
    CONSTRAINT chk_sc_pm_requested_qty_pos CHECK (requested_qty IS NULL OR requested_qty > 0),
    CONSTRAINT chk_sc_pm_issued_requires_issued_at CHECK (status <> 'ISSUED' OR issued_at IS NOT NULL),
    CONSTRAINT chk_sc_pm_manual_requires_override CHECK (
        source <> 'MANUAL'
        OR (override_by IS NOT NULL AND override_reason IS NOT NULL AND char_length(btrim(override_reason)) > 10)
    ),
    CONSTRAINT chk_sc_pm_revoke_all_or_none CHECK (
        (revoked_by IS NULL AND revoked_reason IS NULL AND revoked_at IS NULL)
        OR (revoked_by IS NOT NULL
            AND revoked_reason IS NOT NULL
            AND char_length(btrim(revoked_reason)) > 10
            AND revoked_at IS NOT NULL)
    )
);

CREATE INDEX idx_sc_pm_status_sc_id ON sc_product_material (status, sc_id);
CREATE INDEX idx_sc_pm_sc_id ON sc_product_material (sc_id);
CREATE INDEX idx_sc_pm_override_by ON sc_product_material (override_by) WHERE override_by IS NOT NULL;
CREATE INDEX idx_sc_pm_revoked_by ON sc_product_material (revoked_by) WHERE revoked_by IS NOT NULL;

CREATE OR REPLACE FUNCTION purge_sc(p_sc_id UUID)
RETURNS TABLE(table_name TEXT, deleted_count BIGINT) AS $$
DECLARE
    v_sc_status      VARCHAR(16);
    v_summary_id     UUID;
    v_summary_status VARCHAR(16);
    v_approved_by    UUID;
    v_approved_at    TIMESTAMPTZ;
    v_cnt            BIGINT;
    v_counts         JSONB := '{}'::jsonb;
BEGIN
    SELECT status INTO v_sc_status FROM sc_headers WHERE id = p_sc_id;
    IF v_sc_status IS NULL OR v_sc_status <> 'ARCHIVED' THEN
        RAISE EXCEPTION 'Cannot purge SC %: sc_headers.status must be ARCHIVED (actual: %)', p_sc_id, v_sc_status;
    END IF;

    SELECT id, status, approved_by, approved_at
      INTO v_summary_id, v_summary_status, v_approved_by, v_approved_at
      FROM sc_archive_summary
     WHERE sc_id = p_sc_id
     ORDER BY archived_at DESC
     LIMIT 1;

    IF v_summary_id IS NULL OR v_summary_status <> 'PURGE_APPROVED' OR v_approved_by IS NULL OR v_approved_at IS NULL THEN
        RAISE EXCEPTION 'Cannot purge SC %: approved sc_archive_summary with status PURGE_APPROVED required', p_sc_id;
    END IF;

    PERFORM set_config('velan.purge_active', 'true', true);

    INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, status, sc_id)
    SELECT
        gen_random_uuid(),
        'FILE',
        f.id::text,
        'STORAGE_DELETE',
        jsonb_build_object('file_id', f.id, 'storage_key', f.storage_key),
        'PENDING',
        p_sc_id
    FROM files f
    WHERE f.sc_id = p_sc_id;

    DELETE FROM measurement_values WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'measurement_values'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM qc_inspections WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'qc_inspections'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM pm_dispositions WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'pm_dispositions'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM piece_replacement_lineage WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'piece_replacement_lineage'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM qc_exceptions WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'qc_exceptions'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM operator_values WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'operator_values'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM piece_events WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'piece_events'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM piece_operations WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'piece_operations'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    UPDATE sc_product_template_steps SET scoped_piece_id = NULL WHERE sc_id = p_sc_id AND scoped_piece_id IS NOT NULL;

    DELETE FROM pieces WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'pieces'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM sc_product_dynamic_values WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'sc_product_dynamic_values'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM sc_product_step_parameters WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'sc_product_step_parameters'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM sc_product_node_statuses WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'sc_product_node_statuses'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM sc_product_template_steps WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'sc_product_template_steps'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM drawing_documents WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'drawing_documents'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM vendor_dc_trackers WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'vendor_dc_trackers'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM sc_revisions WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'sc_revisions'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM import_records WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'import_records'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM sc_product_material WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'sc_product_material'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM sc_products WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'sc_products'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM files WHERE sc_id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'files'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    DELETE FROM sc_headers WHERE id = p_sc_id; GET DIAGNOSTICS v_cnt = ROW_COUNT;
    table_name := 'sc_headers'; deleted_count := v_cnt; v_counts := v_counts || jsonb_build_object(table_name, v_cnt); RETURN NEXT;

    INSERT INTO audit_logs (id, sc_id, actor_id, action, entity_type, entity_id, details)
    VALUES (gen_random_uuid(), p_sc_id, v_approved_by, 'SC_PURGED', 'SC_HEADER', p_sc_id::text, v_counts);

    UPDATE sc_archive_summary
       SET status = 'PURGED',
           purged_at = NOW()
     WHERE id = v_summary_id;
END;
$$ LANGUAGE plpgsql;
