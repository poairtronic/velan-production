-- S6: Attention and rework foundation
-- 1. Grant QC_DISPOSITION_DECIDE and REPLACEMENT_PIECE_RELEASE to ADMIN (no manual override needed)
INSERT INTO role_permissions (id, role_id, permission)
SELECT gen_random_uuid(), r.id, p.perm
FROM roles r
JOIN (VALUES
    ('ADMIN', 'QC_DISPOSITION_DECIDE'),
    ('ADMIN', 'REPLACEMENT_PIECE_RELEASE')
) AS p(role_name, perm) ON p.role_name = r.name
ON CONFLICT DO NOTHING;

-- 2. Add return_mode on qc_exceptions for A4 Return modes (a/b/c)
ALTER TABLE qc_exceptions
    ADD COLUMN IF NOT EXISTS return_mode VARCHAR(24) NULL;

ALTER TABLE qc_exceptions
    DROP CONSTRAINT IF EXISTS chk_qc_exceptions_return_mode;

ALTER TABLE qc_exceptions
    ADD CONSTRAINT chk_qc_exceptions_return_mode
        CHECK (return_mode IS NULL OR return_mode IN ('RANGE', 'SINGLE_SKIP', 'SINGLE_PLUS_FAILED'));

-- 3. Extend piece_operations status check with RESOLVED_BY_RETURN (A4 mode b)
ALTER TABLE piece_operations
    DROP CONSTRAINT IF EXISTS chk_piece_operations_status,
    DROP CONSTRAINT IF EXISTS piece_operations_status_check;

ALTER TABLE piece_operations
    ADD CONSTRAINT chk_piece_operations_status CHECK (status IN (
        'PENDING',
        'WAITING',
        'READY',
        'OPENED',
        'QC_PENDING',
        'QC_IN_PROGRESS',
        'PASSED',
        'FAILED',
        'CONCESSION_ACCEPTED',
        'BYPASSED',
        'SUPERSEDED',
        'RESOLVED_BY_EXTRA',
        'RESOLVED_BY_RETURN',
        'CANCELLED'
    ));
