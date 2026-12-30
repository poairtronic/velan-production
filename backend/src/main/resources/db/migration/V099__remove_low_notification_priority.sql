-- Keep only 3 notification priority levels: CRITICAL, HIGH, NORMAL.
UPDATE notifications
SET priority = 'NORMAL'
WHERE priority = 'LOW';

UPDATE notification_policy_rules
SET default_priority = 'NORMAL'
WHERE default_priority = 'LOW';

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS chk_notifications_priority;

ALTER TABLE notifications
    ADD CONSTRAINT chk_notifications_priority
    CHECK (priority IN ('CRITICAL', 'HIGH', 'NORMAL'));

ALTER TABLE notification_policy_rules
    DROP CONSTRAINT IF EXISTS chk_notification_policy_priority;

ALTER TABLE notification_policy_rules
    ADD CONSTRAINT chk_notification_policy_priority
    CHECK (default_priority IN ('CRITICAL', 'HIGH', 'NORMAL'));
