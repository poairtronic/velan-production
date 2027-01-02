-- Two-step "Release Work" assignment for in-house jobs (Q1=A, Q2=A, Q4=A).
-- 1. Add release tracking columns to daily_priority_entries.
--    Existing rows are treated as released (rule 7) by adding is_released with DEFAULT TRUE
--    and backfilling released_by/released_at, then switching the default to FALSE for new inserts.

ALTER TABLE daily_priority_entries
    ADD COLUMN is_released BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN released_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN released_at TIMESTAMPTZ NULL;

UPDATE daily_priority_entries
   SET released_by = created_by,
       released_at = created_at
 WHERE is_released = TRUE
   AND released_at IS NULL;

ALTER TABLE daily_priority_entries
    ALTER COLUMN is_released SET DEFAULT FALSE;

-- 2. Scope uniqueness of active rank/step to released entries only so unreleased
--    assignments do not collide with released entries on the same date/operator/step.
DROP INDEX IF EXISTS uq_dpe_active_date_operator_rank;
CREATE UNIQUE INDEX uq_dpe_active_date_operator_rank
    ON daily_priority_entries (priority_date, operator_id, priority_rank)
    WHERE status = 'ACTIVE' AND is_released = TRUE;

DROP INDEX IF EXISTS uq_dpe_active_date_operator_step;
CREATE UNIQUE INDEX uq_dpe_active_date_operator_step
    ON daily_priority_entries (priority_date, operator_id, sc_product_id, snapshot_step_id)
    WHERE status = 'ACTIVE' AND is_released = TRUE;

-- 3. Enforce uniqueness for unreleased entries per (operator, product, step) so
--    multiple unreleased assignments for the same user + step merge cleanly (Q2=A).
CREATE UNIQUE INDEX uq_dpe_unreleased_operator_step
    ON daily_priority_entries (operator_id, sc_product_id, snapshot_step_id)
    WHERE status = 'ACTIVE' AND is_released = FALSE;

-- 4. Index for the Assign Work "Unreleased" tab and age/count badge.
CREATE INDEX idx_dpe_unreleased_operator_created
    ON daily_priority_entries (operator_id, created_at)
    WHERE status = 'ACTIVE' AND is_released = FALSE;

CREATE INDEX idx_dpe_released_date_operator_status
    ON daily_priority_entries (priority_date, operator_id, status)
    WHERE is_released = TRUE;

-- 5. Seed WORK_RELEASE permission for ADMIN only (PM does NOT have it by default).
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000100'::uuid,
    r.id,
    'WORK_RELEASE'
FROM roles r
WHERE r.name = 'ADMIN'
ON CONFLICT DO NOTHING;
