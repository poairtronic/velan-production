# Phase 31 — ECR Exception Sending: Owner Decisions (Po)

**Phase:** 31  
**Date:** 2026-12-10  
**Status:** `Q31-1`–`Q31-11` `DECIDED` by Po.

---

## Q31-1. Which Executed Exception Types Send to ECR

**Status:** `DECIDED` — **Option A (All three executed types)**

- `EXTRA_PROCESS`, `RETURN_TO_EARLIER_OPERATION`, and `REJECT_AND_RESTART` all send to ECR.
- `CONTINUE` (concession) never sends (`EcrRequestMapper.java:41-43`).

---

## Q31-2. Trigger Point: `EXECUTED` vs `DECIDED`

**Status:** `DECIDED` — **Option A (`EXECUTED`)**

- Triggering at `EXECUTED` ensures final, immutable dispositions are sent to ECR.

---

## Q31-3. Enqueue Mechanism: After-Commit Listener + ShedLock Sweep

**Status:** `DECIDED` — **Option A (After-commit event + listener + ShedLock sweep for all three types)**

- Matches `Q30-5` (`docs/phase-30/30-owner-decisions.md`).
- Backed by a partial unique index on `outbox_events` (`V037`) so `INSERT ... ON CONFLICT DO NOTHING` is idempotent.

---

## Q31-4. One ECR Report Per Exception Even in Bulk

**Status:** `DECIDED` — **Option A (1 report per exception, `quantityAffected = 1`)**

- Even in bulk execute (`1..150`), each `qc_exceptions.id` produces its own `outbox_events` row and ECR report with `quantityAffected = 1`.

---

## Q31-5. Backfill of Pre-Go-Live Executed Exceptions via Sweep (`ECR_SEND_MODE=DISABLED`)

**Status:** `DECIDED` — **Option A (Sweep backfills `EXECUTED` exceptions with no outbox row; `ECR_SEND_MODE` stays `DISABLED` until Po switches)**

---

## Q31-6. Store ECR Report Number & Delivery Status on `qc_exceptions`

**Status:** `DECIDED` — **Option A (Stored on `qc_exceptions` via `V037`)**

- Columns: `ecr_outbox_event_id`, `ecr_status`, `ecr_report_number`, `ecr_report_id`, `ecr_sent_at`.

---

## Q31-7. Visibility & Permissions for ECR Status on an Exception

**Status:** `DECIDED` — **Option A (`PM`, `QC`, `Management` read; redrive/resolve `ADMIN` only)**

---

## Q31-8. Missing/Blank `poNumber` on `sc_headers`

**Status:** `DECIDED` — **Option C (No outbox row, derived attention item, sweep enqueues once PO exists)**

- If `sc_headers.po_number` is null or blank, **no `outbox_events` row is created** (no fallback value).
- A PM/Admin attention item `"SC <scNumber> has no PO number, ECR report not sent"` is derived on read (no new table).
- Once `po_number` is populated on `sc_headers`, the ShedLock sweep enqueues the exception.

---

## Q31-9. Source of `raisedByName`, `errorType`, `reworkDescription`, and `rejectionDescription`

**Status:** `DECIDED`

- `raisedByName` = user name (`users.name`) of `qc_exceptions.raised_by`.
- `errorType` = `qc_exceptions.exception_type`.
- `reworkDescription` (`RETURN_TO_EARLIER_OPERATION`, `EXTRA_PROCESS`) = PM disposition reason + target/extra operation name.
- `rejectionDescription` (`REJECT_AND_RESTART`) = PM disposition reason.
- `instructions` = `null` (not persisted on `qc_exceptions`).

---

## Q31-10. `qc_exceptions.ecr_status` Values vs `OutboxEventStatus` State Machine

**Status:** `DECIDED` — **Keep the 5 `ecr_status` values; follow every outbox transition in 31.5**

- Keep `qc_exceptions.ecr_status` CHECK values: `PENDING`, `SENT`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT`, `RESOLVED_MANUALLY`.
- Mapping (to be implemented in Part 31.5 across every outbox transition, not only delivery):
  - Outbox `PENDING` / `IN_FLIGHT` / `RETRY_SCHEDULED` → `PENDING`
  - Outbox `PUBLISHED` (auto-sent) → `SENT`
  - Outbox `DEAD_LETTER` → `DEAD_LETTER`
  - Outbox `AMBIGUOUS_TIMEOUT` → `AMBIGUOUS_TIMEOUT`
  - Admin manual resolve → `RESOLVED_MANUALLY` (`EcrReportDelivered` gets `boolean manualResolve` in 31.5)
  - Admin redrive → `PENDING`
  - No outbox row → `NULL`

---

## Q31-11. Event Shape: `RejectAndRestartExecutedEvent` vs `ExtraProcessExecutedEvent` / `ReturnExecutedEvent`

**Status:** `DECIDED` — **Keep both shapes; 31.4 listener handles both**

- `RejectAndRestartExecutedEvent` remains per-exception.
- `ExtraProcessExecutedEvent` and `ReturnExecutedEvent` remain per execute call (`List<UUID> exceptionIds`).
- The Part 31.4 listener will handle both shapes.

---

## Q31-12. Phase 31.2 Carry-Overs & `defectDescription` Format

**Status:** `DECIDED`

- `JdbcQcExceptionRepository.createExceptionsForFailedPieceOperations` writes `ecr_status = NULL` (no outbox row yet per `Q31-10`).
- `V037` clears all pre-Phase-31 `qc_exceptions.ecr_status` values to `NULL` (`UPDATE qc_exceptions SET ecr_status = NULL WHERE ecr_status IS NOT NULL;`) since no outbox producer existed before Phase 31.
- `defectDescription` format: `("[ADDITIONAL PROCESS] " only for EXTRA_PROCESS) + "Ref <exceptionId> | SC <scNumber> | <productName> | Piece <serial> | Op <operationName> | Failed: <param> <value> (<min>–<max>)"` for up to 5 parameters, then `"+N more"` (truncating only the `Failed:` part if needed, never the prefix or `Ref`).

---

## Q31-13. `qc_exceptions.ecr_reference` (V009) vs `ecr_report_number` (V037)

**Status:** `DECIDED` — **Option A (Rename `ecr_reference` → `ecr_report_number`, keep `VARCHAR(128) NULL`)**

- `V037` renames `qc_exceptions.ecr_reference` to `ecr_report_number` (`ALTER TABLE qc_exceptions RENAME COLUMN ecr_reference TO ecr_report_number;`) keeping `VARCHAR(128) NULL`, and omits `ecr_report_number` from `ADD COLUMN`.
- `QcExceptionRecord.ecrReference` → `ecrReportNumber`; `JdbcQcExceptionRepository` updated to select/map `ecr_report_number`; `EcrReportDelivered` Javadoc updated.

---

## Q31-14. Sendable Exception Definition (`EXECUTED` / `RESOLVED` with `executed_at != null`)

**Status:** `DECIDED`

- An exception is sendable when `executed_at IS NOT NULL AND status IN ('EXECUTED', 'RESOLVED')`.
- `SKIPPED_NOT_EXECUTED` means "never executed" (`executed_at IS NULL`, e.g., `OPEN`, `DECIDED`).

---

## Q31-15. Executed-then-`CANCELLED` Exception Sending

**Status:** `DECIDED` — **Option B (Executed-then-`CANCELLED` exceptions are NOT sent to ECR)**

- Sendable stays `executed_at IS NOT NULL AND status IN ('EXECUTED', 'RESOLVED')`.
- Reason: a cancelled Size Card must not trigger replacement material in RM via ECR.

---

## Q31-16. Cancelled Size Card (`sc_headers.status = 'CANCELLED'`) Never Enqueued

**Status:** `DECIDED`

- An exception whose Size Card is `CANCELLED` (`sc_headers.status = 'CANCELLED'`, `V017:10`) is never enqueued.
- `EcrExceptionEnqueueSweepJob`, `JdbcEcrExceptionPayloadQuery`, and `EcrExceptionEnqueuePort` / `EcrExceptionPayloadBuilder` (`SKIPPED_SC_CANCELLED`) all enforce `sc_headers.status <> 'CANCELLED'`.
- Rows already in `outbox_events` are not touched.

---

## Q31-17. `OPERATOR` Read Access on Exception Endpoints

**Status:** `DECIDED`

- `OPERATOR` keeps read access to ECR fields on exception reads (inherited `PLANNING_VIEW` from Phases 29/30); no field-level hiding.
