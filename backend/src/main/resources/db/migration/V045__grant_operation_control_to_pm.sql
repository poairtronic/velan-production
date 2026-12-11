-- Phase 36 / CI Repair: Grant OPERATION_CONTROL to PM with a non-colliding UUID.
-- V038 used 22222222-2222-4222-8222-000000000040 which collided with V014's row 64 (QC, VIEW_APP_DATA)
-- and was silently skipped by ON CONFLICT DO NOTHING.

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000045'::uuid,
    r.id,
    'OPERATION_CONTROL'
FROM roles r
WHERE r.name = 'PM'
ON CONFLICT DO NOTHING;
