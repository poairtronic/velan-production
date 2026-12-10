# Phase 28 — Owner Decisions (Po)

**Phase:** 28 (QC Decision: Quarantine and PM Disposition)  
**Date:** 2026-12-09  
**Status:** `Q28-1`–`Q28-10` **DECIDED** (Po accepted the recommendations on `2026-12-09`)

---

### Q28-1: Quarantine record creation at QC `FAIL`
- **Options:**
  - **Option A (Recommended):** Automatically insert a `qc_exceptions` row (`exception_type = 'QC_FAIL'`, `status = 'OPEN'`, `ecr_status = 'PENDING'`) inside `QcExecutionService.submit` when a piece operation fails QC.
  - **Option B:** Create `qc_exceptions` lazily only when the PM submits a disposition.
- **Consequences:** Option A gives an immediate persistent queue item for `GET /api/v1/qc/exceptions` and Phase 31 ECR without scanning `pieces` by status; Option B requires querying `pieces.status = 'ON_HOLD_QC_FAILED'` directly.

### Q28-2: PM disposition options in Phase 28
- **Options:**
  - **Option A (Recommended):** Allow PM to record any of the 4 dispositions (`CONTINUE`, `EXTRA_PROCESS`, `RETURN`, `REJECT_AND_RESTART`) in `pm_dispositions` (`V009`), with `CONTINUE` immediately unblocking the piece (or queued for Phase 32) and `EXTRA_PROCESS`/`RETURN`/`REJECT_AND_RESTART` recorded for Phases 29–30 execution.
  - **Option B:** Record only `CONTINUE` in Phase 28 and disable the other 3 until Phases 29–30.
- **Consequences:** Option A unblocks PM decision-making now and cleanly hands off to Phases 29–30.

### Q28-3: Decision permission and reason rule
- **Options:**
  - **Option A (Recommended):** Require `QC_DISPOSITION_DECIDE` (`V014:45`), `Idempotency-Key` header, and mandatory `reason.trim().length() > 10`.
  - **Option B:** Allow `PLANNING_MANAGE` as well, or shorter reason.
- **Consequences:** Option A uses the dedicated permission already seeded in `V014` and matches Phase 27's `> 10` char reason rule.

### Q28-4: Changing a PM decision before execution
- **Options:**
  - **Option A (Recommended):** Immutable once decided (or allow update only while `qc_exceptions.status = 'OPEN'` and Phase 29/30 has not started execution, recording an audit row).
  - **Option B:** Strictly immutable; mistakes require cancelling and re-raising.
- **Consequences:** Allowing change only before execution avoids stuck pieces if PM misclicks.

### Q28-5: Daily priority entry while a piece is quarantined
- **Options:**
  - **Option A (Recommended):** Keep `daily_priority_entries.status = 'ACTIVE'` while any piece is `ON_HOLD_QC_FAILED` (current behavior), and only auto-close when all pieces reach terminal/resolved states.
  - **Option B:** Auto-close the entry ignoring quarantined pieces.
- **Consequences:** Option A prevents premature entry closure before PM disposition.

### Q28-6: Set / product impact
- **Options:**
  - **Option A (Recommended):** Non-blocking — other pieces of the same SC/product continue normally (`D-07`).
  - **Option B:** Hold the entire SC/product.
- **Consequences:** Option A matches `D-07` ("Flags raise non-blocking alerts").

### Q28-7: Repeated QC fail on the same operation after rework
- **Options:**
  - **Option A (Recommended):** Create a new `qc_exceptions` row per `QC_FAIL` event (linked to the new `attempt_no` / `piece_operation_id`).
  - **Option B:** Reopen the original `qc_exceptions` row.
- **Consequences:** Option A preserves full history per attempt.

### Q28-8: QC-fail count and alert threshold
- **Options:**
  - **Option A (Recommended):** Raise a non-blocking PM queue item on every `QC_FAIL` (threshold = 1); defer push/SSE alerts to Phase 37.
  - **Option B:** Alert only after N failures in a batch.
- **Consequences:** Option A ensures no failed piece is silently missed.

### Q28-9: Vendor-operation fail
- **Options:**
  - **Option A (Recommended):** Same 4 PM dispositions apply (`ON_HOLD_QC_FAILED`); if PM chooses `RETURN` or `EXTRA_PROCESS` back to vendor, Phase 29/34 handles the vendor DC dispatch.
  - **Option B:** Separate vendor-only disposition flow.
- **Consequences:** Option A keeps one uniform QC exception flow across `IN_HOUSE`, `QC`, and `VENDOR`.

### Q28-10: Interaction with post-start tolerance revisions
- **Options:**
  - **Option A (Recommended):** Quarantine and PM disposition use the tolerance snapshot active at the time of `submit`; post-start tolerance revisions remain deferred until after Phase 28+ per `MASTER_PHASE_LIST.md:100`.
  - **Option B:** Allow tolerance revision to auto-clear `ON_HOLD_QC_FAILED`.
- **Consequences:** Option A keeps Phase 28 decoupled from post-start tolerance revision rules.
