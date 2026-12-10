# Phase 31 — ECR Live Smoke Test Checklist (Po)

> **Precondition:** Run only against an **ECR test/staging environment** on a labelled test Size Card (never production unless explicitly approved).  
> **Default:** `ECR_SEND_MODE` is `DISABLED` (`ECR_SEND_ENABLED=false`) in all profiles (`application.yml:101-102`).

---

## 1. Pre-Flight

1. Confirm the target test SC has a valid non-blank `po_number` on `sc_headers`.
2. Label the test SC clearly (e.g., `SC-SMOKE-ECR-31`) so test defect reports can be identified/archived in ECR.
3. Switch environment variables for the test instance:
   - `ECR_SEND_ENABLED=true`
   - `ECR_SEND_MODE=LIVE`
   - `ECR_API_BASE_URL=<test-ecr-url>`
   - `ECR_INTERNAL_SECRET=<test-ecr-secret>`
4. Restart/verify startup succeeds (rate/stale assertions pass).

---

## 2. Smoke Execution (1 Exception per Type)

Execute one decided exception of each type via `POST /api/v1/qc/exceptions/{id}/execute`:

1. **`EXTRA_PROCESS`:**
   - Verify `outbox_events` row created (`event_type = 'ECR_EXCEPTION_RAISED'`, `status = 'PENDING'` → `'PUBLISHED'`).
   - Verify `qc_exceptions` shows `ecr_status = 'SENT'`, `ecr_report_number = 'AGIPL-YYYY-ERR-NNNNN'`, `ecr_sent_at != NULL`.
   - Verify in ECR UI/API: report `type = REWORK` and `defectDescription` starts with `"[ADDITIONAL PROCESS] Ref <exceptionId>: "`.
2. **`RETURN_TO_EARLIER_OPERATION`:**
   - Verify `qc_exceptions.ecr_status = 'SENT'` and `ecr_report_number` populated.
   - Verify in ECR UI/API: report `type = REWORK` and `defectDescription` starts with `"Ref <exceptionId>: "` (no `[ADDITIONAL PROCESS]` prefix).
3. **`REJECT_AND_RESTART`:**
   - Verify `qc_exceptions.ecr_status = 'SENT'` and `ecr_report_number` populated.
   - Verify in ECR UI/API: report `type = REJECTION` and `defectDescription` starts with `"Ref <exceptionId>: "`.
4. **Attention & Read Check:**
   - Call `GET /api/v1/qc/exceptions/{id}` as PM/QC/Management → `ecrStatus = 'SENT'`, `ecrReportNumber` present, `ecrOutboxEventId` absent.
   - Call `GET /api/v1/qc/exceptions/ecr-attention` as PM/Admin → delivered items do not appear; QC gets `403`.

---

## 3. Rollback / Post-Smoke Cleanup

1. Immediately switch back:
   - `ECR_SEND_ENABLED=false`
   - `ECR_SEND_MODE=DISABLED`
2. Restart/redeploy and confirm `GET /api/v1/admin/integrations/ecr/status` shows `DISABLED`.
3. Archive/mark the 3 smoke reports in the ECR test environment.
