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
