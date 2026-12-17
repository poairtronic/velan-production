-- Phase S1: Engineering & Design permissions alignment
-- 1. Revoke TEMPLATE_MANAGE from DESIGNER (only ADMIN and PM create/edit templates)
DELETE FROM role_permissions rp
USING roles r
WHERE rp.role_id = r.id
  AND r.name = 'DESIGNER'
  AND rp.permission = 'TEMPLATE_MANAGE';

-- 2. Grant MASTER_DATA_VIEW to all 6 roles
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    ('22222222-2222-4222-9223-' || lpad(to_hex(row_number() OVER (ORDER BY r.name)), 12, '0'))::uuid,
    r.id,
    'MASTER_DATA_VIEW'
FROM roles r
WHERE r.name IN ('ADMIN', 'PM', 'DESIGNER', 'OPERATOR', 'QC', 'MANAGEMENT')
ON CONFLICT DO NOTHING;

-- 3. Grant MASTER_DATA_MANAGE to ADMIN and PM only; revoke from other roles
DELETE FROM role_permissions rp
USING roles r
WHERE rp.role_id = r.id
  AND r.name NOT IN ('ADMIN', 'PM')
  AND rp.permission = 'MASTER_DATA_MANAGE';

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    ('22222222-2222-4222-9224-' || lpad(to_hex(row_number() OVER (ORDER BY r.name)), 12, '0'))::uuid,
    r.id,
    'MASTER_DATA_MANAGE'
FROM roles r
WHERE r.name IN ('ADMIN', 'PM')
ON CONFLICT DO NOTHING;
