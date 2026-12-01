-- Phase 16.2: Manual SC/PO intake foundation (preflight checks, PO cancel/version, SC/sc_product version, stricter unique indexes, qty <= 150, SC_EDIT & SC_START permissions)

-- 1. Preflight checks: fail loudly with offending values if existing data violates new constraints/indexes
DO $$
DECLARE
    v_offenders TEXT;
BEGIN
    SELECT string_agg(norm_name, ', ' ORDER BY norm_name)
    INTO v_offenders
    FROM (
        SELECT LOWER(REGEXP_REPLACE(name, '\s+', '', 'g')) AS norm_name
        FROM products
        GROUP BY LOWER(REGEXP_REPLACE(name, '\s+', '', 'g'))
        HAVING COUNT(*) > 1
        LIMIT 10
    ) dup;
    IF v_offenders IS NOT NULL THEN
        RAISE EXCEPTION 'V024 preflight failed: duplicate normalized product names (case/space-insensitive): %', v_offenders;
    END IF;

    SELECT string_agg(norm_po, ', ' ORDER BY norm_po)
    INTO v_offenders
    FROM (
        SELECT LOWER(TRIM(po_number)) AS norm_po
        FROM purchase_orders
        GROUP BY LOWER(TRIM(po_number))
        HAVING COUNT(*) > 1
        LIMIT 10
    ) dup;
    IF v_offenders IS NOT NULL THEN
        RAISE EXCEPTION 'V024 preflight failed: duplicate normalized po_number values: %', v_offenders;
    END IF;

    SELECT string_agg(norm_sc, ', ' ORDER BY norm_sc)
    INTO v_offenders
    FROM (
        SELECT LOWER(TRIM(sc_number)) AS norm_sc
        FROM sc_headers
        GROUP BY LOWER(TRIM(sc_number))
        HAVING COUNT(*) > 1
        LIMIT 10
    ) dup;
    IF v_offenders IS NOT NULL THEN
        RAISE EXCEPTION 'V024 preflight failed: duplicate normalized sc_number values: %', v_offenders;
    END IF;

    SELECT string_agg(id::text || '(qty=' || quantity::text || ')', ', ' ORDER BY id)
    INTO v_offenders
    FROM (
        SELECT id, quantity
        FROM sc_products
        WHERE quantity > 150
        LIMIT 10
    ) bad;
    IF v_offenders IS NOT NULL THEN
        RAISE EXCEPTION 'V024 preflight failed: sc_products rows exceed max quantity 150: %', v_offenders;
    END IF;
END $$;

-- 2. Extend purchase_orders with lifecycle status, cancellation metadata, optimistic-lock version, and case/trim-insensitive unique index
ALTER TABLE purchase_orders
    ADD COLUMN status        VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN cancel_reason TEXT NULL,
    ADD COLUMN cancelled_by  UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN cancelled_at  TIMESTAMPTZ NULL,
    ADD COLUMN version       BIGINT NOT NULL DEFAULT 0;

ALTER TABLE purchase_orders
    ADD CONSTRAINT chk_purchase_orders_status
        CHECK (status IN ('ACTIVE', 'CANCELLED')),
    ADD CONSTRAINT chk_purchase_orders_cancelled
        CHECK (
            (status = 'ACTIVE' AND cancel_reason IS NULL AND cancelled_by IS NULL AND cancelled_at IS NULL)
            OR (
                status = 'CANCELLED'
                AND cancel_reason IS NOT NULL
                AND char_length(trim(cancel_reason)) > 10
                AND cancelled_by IS NOT NULL
                AND cancelled_at IS NOT NULL
            )
        );

CREATE INDEX idx_purchase_orders_cancelled_by
    ON purchase_orders (cancelled_by)
    WHERE cancelled_by IS NOT NULL;

CREATE UNIQUE INDEX uq_purchase_orders_po_number_lower
    ON purchase_orders (LOWER(TRIM(po_number)));

-- 3. Add optimistic-lock version to sc_headers and case/trim-insensitive unique index on sc_number
ALTER TABLE sc_headers
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

CREATE UNIQUE INDEX uq_sc_headers_sc_number_lower
    ON sc_headers (LOWER(TRIM(sc_number)));

-- 4. Add optimistic-lock version and max quantity <= 150 check to sc_products
ALTER TABLE sc_products
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE sc_products
    ADD CONSTRAINT chk_sc_products_quantity_max
        CHECK (quantity <= 150);

-- 5. Replace products name index with case- and all-whitespace-insensitive unique index
DROP INDEX uq_products_name_norm;

CREATE UNIQUE INDEX uq_products_name_norm
    ON products (LOWER(REGEXP_REPLACE(name, '\s+', '', 'g')));

-- 6. Seed SC_EDIT (ADMIN, PM) and SC_START (PM only) permissions in role_permissions
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    ('22222222-2222-4222-c222-' || lpad(to_hex(row_number() OVER (ORDER BY r.name, p.perm)), 12, '0'))::uuid,
    r.id,
    p.perm
FROM roles r
JOIN (VALUES
    ('ADMIN', 'SC_EDIT'),
    ('PM', 'SC_EDIT'),
    ('PM', 'SC_START')
) AS p(role_name, perm) ON p.role_name = r.name
ON CONFLICT (role_id, permission) DO NOTHING;
