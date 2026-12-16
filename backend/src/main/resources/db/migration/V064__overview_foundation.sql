-- Overview S1: Data Foundation
-- 1. piece_operations.waiting_room_entered_at + trigger on entry into WAITING
-- 2. operations.target_days (calendar days, 1..365 or NULL)
-- 3. DASHBOARD_APP_VIEW permission seeded for ADMIN, PM, MANAGEMENT

ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS waiting_room_entered_at TIMESTAMPTZ NULL;

ALTER TABLE operations
    ADD COLUMN IF NOT EXISTS target_days INTEGER NULL;

ALTER TABLE operations
    DROP CONSTRAINT IF EXISTS chk_operations_target_days;

ALTER TABLE operations
    ADD CONSTRAINT chk_operations_target_days
        CHECK (target_days IS NULL OR (target_days >= 1 AND target_days <= 365));

CREATE OR REPLACE FUNCTION fn_piece_operations_set_waiting_room_entered_at()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status = 'WAITING' AND NEW.waiting_room_entered_at IS NULL THEN
            NEW.waiting_room_entered_at := NOW();
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF NEW.status = 'WAITING' AND OLD.status IS DISTINCT FROM 'WAITING' THEN
            NEW.waiting_room_entered_at := NOW();
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_piece_operations_waiting_room_entered_at ON piece_operations;

CREATE TRIGGER trg_piece_operations_waiting_room_entered_at
    BEFORE INSERT OR UPDATE ON piece_operations
    FOR EACH ROW
    EXECUTE FUNCTION fn_piece_operations_set_waiting_room_entered_at();

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000064'::uuid,
    r.id,
    'DASHBOARD_APP_VIEW'
FROM roles r
WHERE r.name = 'ADMIN'
ON CONFLICT (role_id, permission) DO NOTHING;

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000065'::uuid,
    r.id,
    'DASHBOARD_APP_VIEW'
FROM roles r
WHERE r.name = 'PM'
ON CONFLICT (role_id, permission) DO NOTHING;

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000066'::uuid,
    r.id,
    'DASHBOARD_APP_VIEW'
FROM roles r
WHERE r.name = 'MANAGEMENT'
ON CONFLICT (role_id, permission) DO NOTHING;
