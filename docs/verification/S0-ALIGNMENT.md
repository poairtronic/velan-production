# S0.1 Alignment Report (Read-Only)

**Date:** 2026-12-16  
**Scope:** Backend alignment against agreed Velan workflow (Stages 1–7) and Owner Decisions D1–D10.

---

## S0.1 Findings

### a) Tolerance Sheet Import Scope — **MATCHES**
- `DynamicValuesScopeType.java:3-6`: Supports `SC` and `PO` scopes.
- `DynamicValuesImportController.java` / `DynamicValuesExcelParser.java`: Reads one `.xlsx` covering all products of an SC and places each `min`/`max`/`target` by product name + operation.

### b) Operator Worklist & Turnaround Timestamps — **DIFFERS** (addressed by D1 in S0.2)
- `WaitingQueueService.java:86-94`: `scheduleToPending` sets `status = 'PENDING'`, `scheduled_at = :now`, `scheduled_operator_id = :operatorId`, `scheduled_machine_id = :machineId`, without creating a `daily_priority_entries` row.
- `JdbcWorklistRepository.java:141-155`: `findOperatorWorklistItems` queries `daily_priority_entries` joined to `piece_operations` where `po.status IN ('READY', 'OPENED')` (does not require `scheduled_at IS NOT NULL`, and excludes `PENDING`).
- `OperatorExecutionService.java:267`: `openBatch` requires `PieceOperationStatus.READY` (rejects `PENDING`).
- Turnaround timestamps: There is no start/stop timer. `piece_operations.scheduled_at` (`WaitingQueueService.java:88`) and `piece_operations.submitted_at` (`OperatorExecutionService.java:1129`) exist, so turnaround (`submitted_at - scheduled_at`) can be computed.

### c) Static Mismatch & Out-of-Tolerance Handling — **MATCHES** (verify warning return in S0.4)
- `ValueToleranceEvaluator.java:15-66`: Evaluates `STATIC` mismatch as `result = "FAIL"` with `ToleranceFlag.STATIC_MISMATCH`, and `DYNAMIC` out-of-range as `result = "FAIL"` with `ToleranceFlag.OUT_OF_TOLERANCE`.
- `OperatorExecutionService.java:1097-1135`: Operator submit stores `result` and transitions `OPENED -> QC_PENDING` without blocking on `FAIL`.
- `QcExecutionService.java:1334-1340`: Only `DYNAMIC` + `NUMERIC` + `FAIL` sets `hasDynamicFail = true` (which fails the piece at QC). Static mismatch never fails the piece at QC.

### d) Existing Dispositions & DB CHECK Constraint — **DIFFERS** (addressed by D9 in S0.5)
- `V009__create_qcexception_tables.sql:33`: `disposition VARCHAR(24) NOT NULL CHECK (disposition IN ('CONTINUE', 'EXTRA_PROCESS', 'RETURN', 'REJECT_AND_RESTART'))`.
- `ACCEPT_AS_IS` (concession) does not exist yet and requires a new Flyway migration (`V060`) to update the CHECK constraint.

### e) Vendor Operation QC Entry — **MATCHES**
- `QcExecutionService.java:308,353-402,1361-1363`: For `VENDOR` operations, QC can open `PENDING` or `QC_PENDING` operations once the vendor DC tracker is returned via RM inward, and `markPieceOperationsQcDecided` completes the operation and releases the next one.

### f) D7 (OPEN — Do Not Change): Set Product (`hm` and `lm` parts)
- **Current state:** `sc_products` models each product line with `product_id` and `quantity`; there is no automatic set-splitting logic at `Start Production` in `order/`.
- **Options for Po:**
  - **Option A:** RM sends `hm` and `lm` as separate products on the SC; Production only displays them as separate `sc_products`.
    - *Consequence:* Zero backend splitting logic; RM/ERP remains source of truth for part quantities and BOMs.
  - **Option B:** Production splits a set product into `hm` and `lm` parts at `Start Production`.
    - *Consequence:* Requires set-definition master data, split rules at `Start Production`, and reconciliation complexity with RM quantities.
  - **Recommendation:** **Option A** (RM sends `hm` and `lm` as separate products), keeping ERP/RM as the source of truth.

### g) O1 (OPEN): Unschedule / Reassign & Turnaround Timer
- **Current state:** `WaitingQueueService.java:80-100` only supports `scheduleToPending` (`WHERE scheduled_at IS NULL AND status IN ('WAITING', 'READY')`). There is no unschedule or reassign operation.
- **Options for Po:**
  - **Option A:** Allow PM to unschedule (`scheduled_at = NULL`, `scheduled_operator_id = NULL`, `scheduled_machine_id = NULL`, `status = 'READY'`) and reassign (`scheduled_operator_id = newOp`, `scheduled_at = now` if timer resets, or keep original `scheduled_at`).
    - *Consequence:* Cleanest operational flexibility; resetting `scheduled_at` on reassign measures the new operator's turnaround fairly.
  - **Option B:** Allow reassign only (no unschedule back to waiting queue), keeping original `scheduled_at`.
    - *Consequence:* Simpler state machine, but cannot pull a job back from an absent operator without a replacement.
  - **Recommendation:** **Option A** with `scheduled_at` reset on reassign/re-schedule.
