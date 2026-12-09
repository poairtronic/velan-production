# Phase 29 — Owner Decisions (Po)

**Phase:** 29 (Extra Process & Return to Earlier Operation)  
**Date:** 2026-12-09  
**Status:** `Q29-1` (Option B), `Q29-2` (Option A), `Q29-3` (Option B), `Q29-4` (Option A), `Q29-5` (Option X), `Q29-6` (Option A), `Q29-7` (Option A), `Q29-8` (Option A) **CONFIRMED** by Po.

---

## Confirmed Decisions (Phase 29.10 — Blocker Alignment & Closure)

- **`Q29-2` (Confirmed 29.10):** Keep implemented default — `EXTRA_PROCESS` allows active `IN_HOUSE` or `QC`-kind master operations (Option A).
- **`Q29-6` (Confirmed 29.10):** Keep implemented default — existing `ACTIVE` `daily_priority_entries` stay untouched on `EXTRA_PROCESS` / `RETURN` execute (Option A); `RETURN` remains blocked when a `VENDOR` operation is in the rewind path (`Q29-7`).
- **Blocker 1 (`RETURN_TO_EARLIER_OPERATION`):** `V017` `chk_pm_dispositions_disposition` is the source of truth; all SQL literals, Java disposition checks, and Phase 29 DB fixtures use `'RETURN_TO_EARLIER_OPERATION'`, while the REST `ExecutionType` keeps `'RETURN'`.
- **Blocker 2 (Extra-process `FAIL` `attempt_no`):** `createExceptionsForFailedPieceOperations` sets `attempt_no = GREATEST(po.attempt_no, COALESCE((SELECT MAX(prev.attempt_no) FROM qc_exceptions prev WHERE prev.piece_id = po.piece_id), 0) + 1)`.
- **Blocker 3 (`findNextPendingOperationsForPieces`):** Removes `prev_po.attempt_no = 1` and excludes `'SUPERSEDED'` and `'RESOLVED_BY_EXTRA'` alongside `'PASSED'`, `'CONCESSION_ACCEPTED'`, `'BYPASSED'`, `'CANCELLED'`.
- **Blocker 4 (`readyFirstPendingOperations`):** Selects latest attempt per `(piece_id, step_order)` (`ORDER BY po.piece_id ASC, s.step_order ASC, po.attempt_no DESC`) and guards `f.attempt_no = 1` on `UPDATE` so rewound pieces are not skipped to step 2.

---

## Confirmed Decisions (Phase 29.2)

- **`EXTRA_PROCESS`:** Piece-scoped extra step row in `sc_product_template_steps` (`scoped_piece_id = piece.id`), `piece_operations` row for that one piece only.
- **`RETURN`:** New `piece_operations` row per re-run (`attempt_no + 1`), old row status `SUPERSEDED`, old values and QC history stay untouched.
- **Target / Extra selection:** Chosen at the **execute** step (`DECIDED -> EXECUTED`), not at `decide`. Execute type must match the decided disposition.
- **`RETURN` path:** Target at or before the failed operation; blocked when a `VENDOR` operation is in the rewind path.
- **Piece statuses:** Pieces move to `IN_PRODUCTION_EXTRA_PROCESS` / `IN_PRODUCTION_REWORK` (existing statuses).
- **Bulk execute (29.3+):** Up to 150 exceptions, same disposition and target, all-or-nothing.
- **`Q29-12` (Confirmed 29.4):** Static parameters are copied from the master operation; every `DYNAMIC` parameter requires `min+max` (optional `target`) or `target` only at execute (`min <= target <= max`); limits on `STATIC` parameters are rejected.
- **Step placement (29.4):** Extra step uses `step_order = failedStep.stepOrder` with `is_extra_process = TRUE` and `scoped_piece_id = piece.id`, avoiding any sibling renumbering.
- **`Q29-11` (Confirmed 29.5):** On extra-operation QC `PASS`, the originally failed `piece_operations` row becomes `RESOLVED_BY_EXTRA`, `qc_exceptions` transitions `EXECUTED -> RESOLVED`, `piece_events` records `EXTRA_PROCESS_RESOLVED`, and the piece resumes `IN_PRODUCTION` (or `COMPLETED` if no unresolved ops remain). On extra-operation QC `FAIL`, the previous `EXECUTED` exception transitions `EXECUTED -> RESOLVED` and a new `OPEN` exception (`attempt_no + 1`) is created.
- **`Q29-13` (Confirmed 29.6):** Extra-process steps in the `RETURN` rewind range are **not** re-run; their rows stay as history, and only normal steps (`is_extra_process = FALSE`) are superseded and re-created with `attempt_no + 1`.
- **`V035__phase29_execution_foundation.sql` columns:**
  - `qc_exceptions.executed_at` (`TIMESTAMPTZ NULL`): timestamp when disposition was executed.
  - `qc_exceptions.executed_by` (`UUID NULL REFERENCES users(id)`): actor who executed disposition.
  - `qc_exceptions.target_snapshot_step_id` (`UUID NULL`): target `sc_product_template_steps.id` chosen at execute for `RETURN`.
  - `qc_exceptions.extra_step_id` (`UUID NULL`): piece-scoped `sc_product_template_steps.id` created for `EXTRA_PROCESS`.
  - `sc_product_template_steps.source_exception_id` (`UUID NULL REFERENCES qc_exceptions(id)`): links piece-scoped extra step back to its `qc_exceptions` row.

---

### Q29-1: Where is an `EXTRA_PROCESS` operation stored?

- **Options:**
  - **Option A (Recommended):** Per-piece row in `piece_operations` only (`is_extra_operation = true`, `snapshot_step_id = NULL`, `operation_id` + `instructions` + `source_exception_id`), leaving `sc_product_template_steps` untouched.
  - **Option B:** Insert a new step into `sc_product_template_steps` and mark it for one piece.
- **Consequences:** Option A keeps the product's frozen template clean and prevents sibling pieces from ever seeing the ad-hoc step; Option B pollutes the product template.

### Q29-2: Which operations can be chosen for `EXTRA_PROCESS`?

- **Options:**
  - **Option A (Recommended):** Any active `IN_HOUSE` operation from master data (`operations`), with optional PM instructions.
  - **Option B:** Allow `VENDOR` operations or free-text operation names not in master data.
- **Consequences:** Option A guarantees valid master-data operation/station/tolerance linkage and avoids vendor DC dependencies (deferred to Phases 34/35).

### Q29-3: Piece status during `EXTRA_PROCESS` and `RETURN`

- **Options:**
  - **Option A (Recommended):** Use `IN_PRODUCTION` (matching existing `piece_operations` worklist queries) and distinguish rework via `piece_operations.is_extra_operation` / `attempt_no` and `piece_events`.
  - **Option B:** Add `IN_PRODUCTION_REWORK` and `IN_PRODUCTION_EXTRA_PROCESS` to `pieces.status` (as in Phase 2 docs) and update all worklist/execution queries.
- **Consequences:** Option A avoids touching every existing worklist/operator/QC status filter; Option B requires updating all `pieces.status = 'IN_PRODUCTION'` checks across modules.

### Q29-4: Which earlier operation can be chosen for `RETURN`?

- **Options:**
  - **Option A (Recommended):** Any `IN_HOUSE` operation on the same piece with `sequence_order <= failed_op.sequence_order`.
  - **Option B:** Strictly `< failed_op.sequence_order` (cannot return to the same failed operation).
- **Consequences:** Option A allows re-running the failed operation itself (e.g. re-machining on the same step) as well as any earlier step.

### Q29-5: How are attempt numbers and old measurements handled on `RETURN`?

- **Options:**
  - **Option A (Recommended):** Keep all prior `operation_measurements`, `measurement_values`, and `qc_inspections` rows immutable; increment `attempt_no` on `piece_operations` (and `qc_exceptions`) when resetting target op to `READY` and downstream ops to `PENDING`.
  - **Option B:** Soft-delete or overwrite prior measurements on the reset operation.
- **Consequences:** Option A preserves full ISO/quality audit history per attempt; Option B loses historical failure data.

### Q29-6: `daily_priority_entries` when `RETURN` or `EXTRA_PROCESS` executes

- **Options:**
  - **Option A (Recommended):** Keep existing `ACTIVE` `daily_priority_entries` untouched; PM can reassign if the target/extra operation belongs to a different operator/station.
  - **Option B:** Automatically close `daily_priority_entries` on `RETURN` / `EXTRA_PROCESS`.
- **Consequences:** Option A matches `Q28-5` and avoids dropping the piece from the active priority list mid-rework.

### Q29-7: `VENDOR` operations in the `RETURN` path

- **Options:**
  - **Option A (Recommended):** Block `RETURN` if the target operation or any intermediate operation to be re-run is `VENDOR` (until Phases 34/35 vendor tracking is built).
  - **Option B:** Allow `RETURN` across `VENDOR` operations and leave them `PENDING` for manual QC fallback.
- **Consequences:** Option A prevents pieces from getting stuck on vendor DC steps that do not exist yet; Option B is easy to enable later if needed.

### Q29-8: Execution API shape (`DECIDED -> EXECUTED`)

- **Options:**
  - **Option A (Recommended):** Single `POST /api/v1/qc/exceptions/{id}/execute` endpoint accepting disposition-specific payload (`targetPieceOperationId` for `RETURN`; `operationId` + `instructions` for `EXTRA_PROCESS`), requiring `QC_DISPOSITION_DECIDE`, `Idempotency-Key`, and `expectedVersion`.
  - **Option B:** Execute `EXTRA_PROCESS` and `RETURN` immediately inside `QcExceptionService.decide` (Phase 28) without a separate `DECIDED -> EXECUTED` step.
- **Consequences:** Option A preserves Phase 28's `DECIDED -> EXECUTED` state machine in `V034` and keeps decision vs. execution cleanly separated.
