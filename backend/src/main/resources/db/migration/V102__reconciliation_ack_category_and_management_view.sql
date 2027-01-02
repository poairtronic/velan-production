-- Additive migration: Reconciliation acknowledgement resolution category, linked reference ID,
-- and read-only RECONCILIATION_VIEW permission for MANAGEMENT role (matches navigation.ts).

ALTER TABLE reconciliation_acknowledgements
    ADD COLUMN IF NOT EXISTS resolution_category VARCHAR(32) NOT NULL DEFAULT 'UNDER_INVESTIGATION',
    ADD COLUMN IF NOT EXISTS linked_reference_id VARCHAR(100) NULL;

ALTER TABLE reconciliation_acknowledgements
    DROP CONSTRAINT IF EXISTS chk_reconciliation_ack_category,
    ADD CONSTRAINT chk_reconciliation_ack_category CHECK (
        resolution_category IN (
            'FIXED_AT_SOURCE',
            'FALSE_POSITIVE',
            'ACCEPTED_VARIANCE',
            'UNDER_INVESTIGATION'
        )
    );

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-00000000009f'::uuid,
    r.id,
    'RECONCILIATION_VIEW'
FROM roles r
WHERE r.name = 'MANAGEMENT'
ON CONFLICT DO NOTHING;
