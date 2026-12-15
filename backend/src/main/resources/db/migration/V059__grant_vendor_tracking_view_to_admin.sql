-- Phase 43A (A3): Grant VENDOR_TRACKING_VIEW to ADMIN role
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-00000000005f'::uuid,
    r.id,
    'VENDOR_TRACKING_VIEW'
FROM roles r
WHERE r.name = 'ADMIN'
ON CONFLICT DO NOTHING;
