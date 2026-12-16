-- D9: Add ACCEPT_AS_IS (concession) disposition to pm_dispositions
ALTER TABLE pm_dispositions
    DROP CONSTRAINT IF EXISTS pm_dispositions_disposition_check;

ALTER TABLE pm_dispositions
    ADD CONSTRAINT pm_dispositions_disposition_check
    CHECK (disposition IN ('CONTINUE', 'ACCEPT_AS_IS', 'EXTRA_PROCESS', 'RETURN', 'REJECT_AND_RESTART'));
