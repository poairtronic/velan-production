-- Unify pm_dispositions disposition check constraint (fixes V016/V017 vs V060 conflict)
ALTER TABLE pm_dispositions DROP CONSTRAINT IF EXISTS chk_pm_dispositions_disposition;
ALTER TABLE pm_dispositions DROP CONSTRAINT IF EXISTS pm_dispositions_disposition_check;

ALTER TABLE pm_dispositions
    ADD CONSTRAINT chk_pm_dispositions_disposition
    CHECK (disposition IN (
        'CONTINUE',
        'ACCEPT_AS_IS',
        'EXTRA_PROCESS',
        'RETURN',
        'RETURN_TO_EARLIER_OPERATION',
        'REJECT_AND_RESTART'
    ));
