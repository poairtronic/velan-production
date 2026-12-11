-- Phase 33.2: Operation Control permission for PM (V038)
-- Written only; not applied to any database in 33.2.
-- Note: piece_events.event_type (V007:79) and audit_logs.action (V001:24) have no CHECK constraints.

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000040'::uuid,
    r.id,
    'OPERATION_CONTROL'
FROM roles r
WHERE r.name = 'PM'
ON CONFLICT DO NOTHING;
