-- Fix V054 constraint name mismatch: V054 dropped piece_operations_status_check instead of
-- chk_piece_operations_status (created in V017 / updated in V035), leaving the old CHECK constraint
-- without 'WAITING' active and causing SQLState 23514 on Start Production.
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
        'CANCELLED'
    ));
