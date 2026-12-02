-- Phase 18.2: RM SC intake foundation
-- (preflight on sc_headers.rm_sc_ref, unique rm_sc_ref & RM metadata, sc_products.rm_item_id + set_half,
--  rm_sync_cursors.baseline_completed_at, rm_sc_registry, rm_intake_attention, sc_revisions extensions)

-- 1. Preflight checks: fail loudly with offending values if existing sc_headers.rm_sc_ref data violates new constraints
DO $$
DECLARE
    v_offenders TEXT;
BEGIN
    SELECT string_agg(id::text, ', ' ORDER BY id)
    INTO v_offenders
    FROM (
        SELECT id
        FROM sc_headers
        WHERE rm_sc_ref IS NOT NULL AND btrim(rm_sc_ref) = ''
        LIMIT 10
    ) blank_refs;
    IF v_offenders IS NOT NULL THEN
        RAISE EXCEPTION 'V026 preflight failed: blank sc_headers.rm_sc_ref values on row(s): %', v_offenders;
    END IF;

    SELECT string_agg(rm_sc_ref, ', ' ORDER BY rm_sc_ref)
    INTO v_offenders
    FROM (
        SELECT rm_sc_ref
        FROM sc_headers
        WHERE rm_sc_ref IS NOT NULL
        GROUP BY rm_sc_ref
        HAVING COUNT(*) > 1
        LIMIT 10
    ) dup_refs;
    IF v_offenders IS NOT NULL THEN
        RAISE EXCEPTION 'V026 preflight failed: duplicate sc_headers.rm_sc_ref values: %', v_offenders;
    END IF;
END $$;

-- 2. Extend sc_headers with RM content hash, revision number, status, non-blank CHECK, and partial unique index on rm_sc_ref
ALTER TABLE sc_headers
    ADD COLUMN rm_content_hash CHAR(64) NULL,
    ADD COLUMN rm_revision_no  INT NULL,
    ADD COLUMN rm_status       VARCHAR(32) NULL;

ALTER TABLE sc_headers
    ADD CONSTRAINT chk_sc_headers_rm_sc_ref_nonblank
        CHECK (rm_sc_ref IS NULL OR btrim(rm_sc_ref) <> ''),
    ADD CONSTRAINT chk_sc_headers_rm_content_hash_len
        CHECK (rm_content_hash IS NULL OR char_length(rm_content_hash) = 64),
    ADD CONSTRAINT chk_sc_headers_rm_revision_no_nonneg
        CHECK (rm_revision_no IS NULL OR rm_revision_no >= 0);

CREATE UNIQUE INDEX uq_sc_headers_rm_sc_ref
    ON sc_headers (rm_sc_ref)
    WHERE rm_sc_ref IS NOT NULL;

-- 3. Extend sc_products with rm_item_id and set_half ('HM' | 'LM' | NULL)
ALTER TABLE sc_products
    ADD COLUMN rm_item_id VARCHAR(128) NULL,
    ADD COLUMN set_half   VARCHAR(8) NULL;

ALTER TABLE sc_products
    ADD CONSTRAINT chk_sc_products_rm_item_id_nonblank
        CHECK (rm_item_id IS NULL OR btrim(rm_item_id) <> ''),
    ADD CONSTRAINT chk_sc_products_set_half
        CHECK (set_half IS NULL OR set_half IN ('HM', 'LM')),
    ADD CONSTRAINT chk_sc_products_set_half_requires_rm_item
        CHECK (set_half IS NULL OR rm_item_id IS NOT NULL);

CREATE UNIQUE INDEX uq_sc_products_sc_rm_item_half
    ON sc_products (sc_id, rm_item_id, COALESCE(set_half, ''))
    WHERE rm_item_id IS NOT NULL;

-- 4. Add baseline_completed_at to rm_sync_cursors (set atomically on complete, successful baseline poll)
ALTER TABLE rm_sync_cursors
    ADD COLUMN baseline_completed_at TIMESTAMPTZ NULL;

-- 5. Create rm_sc_registry (tracks baseline & post-baseline RM SCs; no CHECK on external rm_status)
CREATE TABLE rm_sc_registry (
    rm_sc_id          VARCHAR(128) PRIMARY KEY,
    sc_number         VARCHAR(64) NOT NULL,
    po_number         VARCHAR(64) NOT NULL,
    rm_status         VARCHAR(32) NOT NULL,
    rm_version        BIGINT NULL,
    rm_updated_at     TIMESTAMPTZ NULL,
    first_seen_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    is_baseline       BOOLEAN NOT NULL DEFAULT FALSE,
    imported_sc_id    UUID NULL REFERENCES sc_headers(id) ON DELETE SET NULL,
    last_payload_hash CHAR(64) NOT NULL,
    last_seen_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_rm_sc_registry_id_nonblank
        CHECK (btrim(rm_sc_id) <> ''),
    CONSTRAINT chk_rm_sc_registry_hash_len
        CHECK (char_length(last_payload_hash) = 64)
);

CREATE INDEX idx_rm_sc_registry_imported_sc_id
    ON rm_sc_registry (imported_sc_id)
    WHERE imported_sc_id IS NOT NULL;

CREATE INDEX idx_rm_sc_registry_available
    ON rm_sc_registry (rm_status, is_baseline)
    WHERE imported_sc_id IS NULL;

CREATE INDEX idx_rm_sc_registry_sc_number_lower
    ON rm_sc_registry (LOWER(TRIM(sc_number)));

-- 6. Create rm_intake_attention (PM/Admin attention queue; reason_code has no DB CHECK)
CREATE TABLE rm_intake_attention (
    id              UUID PRIMARY KEY,
    reason_code     VARCHAR(64) NOT NULL,
    severity        VARCHAR(16) NOT NULL,
    rm_sc_id        VARCHAR(128) NULL,
    sc_id           UUID NULL REFERENCES sc_headers(id) ON DELETE SET NULL,
    rm_item_id      VARCHAR(128) NULL,
    sc_number       VARCHAR(64) NULL,
    detail_json     JSONB NOT NULL,
    fingerprint     CHAR(64) NOT NULL,
    status          VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_by     UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    resolved_at     TIMESTAMPTZ NULL,
    resolution_note TEXT NULL,
    CONSTRAINT chk_rm_intake_attention_severity
        CHECK (severity IN ('ERROR', 'WARN')),
    CONSTRAINT chk_rm_intake_attention_status
        CHECK (status IN ('OPEN', 'RESOLVED', 'DISMISSED')),
    CONSTRAINT chk_rm_intake_attention_fingerprint_len
        CHECK (char_length(fingerprint) = 64),
    CONSTRAINT chk_rm_intake_attention_resolved_meta
        CHECK (
            (status = 'OPEN' AND resolved_by IS NULL AND resolved_at IS NULL)
            OR (status IN ('RESOLVED', 'DISMISSED') AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL)
        )
);

CREATE UNIQUE INDEX uq_rm_intake_attention_active_fp
    ON rm_intake_attention (COALESCE(rm_sc_id, ''), reason_code, fingerprint)
    WHERE status IN ('OPEN', 'DISMISSED');

CREATE INDEX idx_rm_intake_attention_status_created
    ON rm_intake_attention (status, created_at DESC);

CREATE INDEX idx_rm_intake_attention_sc_id
    ON rm_intake_attention (sc_id)
    WHERE sc_id IS NOT NULL;

CREATE INDEX idx_rm_intake_attention_rm_sc_id
    ON rm_intake_attention (rm_sc_id)
    WHERE rm_sc_id IS NOT NULL;

-- 7. Extend sc_revisions for diff-based RM proposals and applied/dismissed audit history
ALTER TABLE sc_revisions
    ADD COLUMN rm_version BIGINT NULL,
    ADD COLUMN source     VARCHAR(16) NULL,
    ADD COLUMN status     VARCHAR(16) NULL,
    ADD COLUMN diff_json  JSONB NULL,
    ADD COLUMN applied_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN applied_at TIMESTAMPTZ NULL;

UPDATE sc_revisions
   SET source = 'MANUAL',
       status = 'APPLIED'
 WHERE source IS NULL OR status IS NULL;

ALTER TABLE sc_revisions
    ALTER COLUMN source SET NOT NULL,
    ALTER COLUMN status SET NOT NULL,
    ALTER COLUMN created_by DROP NOT NULL;

ALTER TABLE sc_revisions
    ADD CONSTRAINT chk_sc_revisions_source
        CHECK (source IN ('RM', 'MANUAL')),
    ADD CONSTRAINT chk_sc_revisions_status
        CHECK (status IN ('PROPOSED', 'APPLIED', 'DISMISSED')),
    ADD CONSTRAINT chk_sc_revisions_manual_created_by
        CHECK (source <> 'MANUAL' OR created_by IS NOT NULL),
    ADD CONSTRAINT chk_sc_revisions_proposed_no_applied
        CHECK (status <> 'PROPOSED' OR (applied_by IS NULL AND applied_at IS NULL));

CREATE INDEX idx_sc_revisions_sc_status
    ON sc_revisions (sc_id, status);
