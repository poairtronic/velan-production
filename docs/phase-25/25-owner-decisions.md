# Phase 25 — Owner Decisions (Po)

**Phase:** 25 (Operator Execution)  
**Date:** 2026-12-08  
**Status:** `Q25-1`–`Q25-8`, `Q25-10`–`Q25-11` **CONFIRMED**; `Q25-9` and `Q25-12`–`Q25-17` **OPEN FOR PO DECISION**.

---

## Confirmation Needed First (`Q25-9`)

### Q25-9 — `daily_priority_entries` `DONE` timing before QC is built
**Context:** Q25-9 states an entry is `DONE` when all its pieces' operator values are submitted **AND** QC has passed. Phase 25 builds only operator execution; QC inspection (`QC_IN_PROGRESS -> PASSED`) is built in a later phase (Phase 26/27).

- **Option A (Recommended):** Implement the `DailyPriorityEntryCompletionPort` / `DONE` check in Phase 25 so `DONE` requires `piece_operations.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED')` for all pieces of that `(sc_product_id, snapshot_step_id)`. In Phase 25, entries remain `ACTIVE` after operator submit until QC passes them in Phase 26/27 (no temporary behavior to undo later).
- **Option B:** Temporarily mark `daily_priority_entries` `DONE` on operator submit (`QC_PENDING`) in Phase 25, then change the rule in Phase 26/27.
  - *Consequence:* Causes premature `DONE` transitions and requires reworking tests/logic in Phase 26/27.

---

## Open Questions (`Q25-12` – `Q25-17`)

### Q25-12 — How `target_quantity` is counted at Start (`Q25-1`)
- **Option A (Recommended):** When `daily_priority_entries.target_quantity IS NOT NULL`, count all non-`PENDING`/non-`CANCELLED` `piece_operations` for that `(sc_product_id, snapshot_step_id)` (i.e. already started/submitted/passed) + the pieces in the current start request, and reject `422` if the total exceeds `target_quantity`. If `target_quantity` is `NULL`, allow starting any `READY` pieces.
  - *Consequence:* Simple, deterministic, and prevents over-starting even across multiple start calls.
- **Option B:** Count only pieces started on that `priority_date` (requires a `started_via_entry_id` column on `piece_operations`).
  - *Consequence:* Adds a schema column and complicates carry-over entries.

### Q25-13 — Optimistic locking granularity for Grid Save (`Q25-5`)
- **Option A (Recommended):** Use `piece_operations.version` per `piece_operation_id`. The grid payload includes `(pieceOperationId, version)` for each row being saved; every draft save/apply bumps `piece_operations.version` for modified rows and returns `409 Conflict` if any row's version is stale.
  - *Consequence:* Zero new `version` column on `operator_values`; aligns with `piece_operations` locking at Submit and Start.
- **Option B:** Add `version BIGINT NOT NULL DEFAULT 0` to `operator_values` and check per-cell version.
  - *Consequence:* Unnecessary per-cell version overhead for `2,250`-cell grids and fails on newly inserted draft cells that have no prior row.

### Q25-14 — Optional `TEXT` parameter storage on Submit (`Q25-10` vs `V007` constraint)
- **Context:** `V007` `chk_op_vals_submitted_complete` requires `SUBMITTED` rows to have **exactly 1** non-null `val_*` column.
- **Option A (Recommended):** Add `is_optional BOOLEAN NOT NULL DEFAULT FALSE` (restricted to `data_type = 'TEXT'`) to `parameters` and `sc_product_step_parameters` in `V032`. On Submit, if an optional `TEXT` parameter is blank/null, omit/delete its `DRAFT` row rather than inserting an empty `SUBMITTED` row.
  - *Consequence:* Keeps `V007` `chk_op_vals_submitted_complete` intact and avoids storing empty `SUBMITTED` rows.
- **Option B:** Relax `chk_op_vals_submitted_complete` in `V032` to allow all-null `val_*` on `SUBMITTED` rows for optional `TEXT` parameters.
  - *Consequence:* Weakens DB-level completeness check for all `operator_values` rows.

### Q25-15 — Operator write permission (`V014`)
- **Option A (Recommended):** Reuse existing `OPERATOR_MEASUREMENTS_WRITE` (already seeded to `OPERATOR` in `V014`) for all operator execution writes (start, grid save, apply-to-all, signature/image upload, submit), and `PLANNING_VIEW` / `PLANNING_MANAGE` for reading the grid.
  - *Consequence:* Zero permission migration changes; matches `V014` and `06_Role_Matrix.md`.
- **Option B:** Introduce a new `OPERATOR_EXECUTION_START` permission in `V032`.
  - *Consequence:* Extra permission seed with no distinct role boundary.

### Q25-16 — `submitted_at` / `submitted_by` columns on `piece_operations` (`V007` vs Phase 2.4)
- **Option A (Recommended):** Add `submitted_at TIMESTAMPTZ NULL` and `submitted_by UUID NULL REFERENCES users(id)` to `piece_operations` in `V032` (keeping `started_at`/`started_by` for `OPENED` and `completed_at`/`completed_by` for QC verdicts).
  - *Consequence:* Matches Phase 2.4 §3.1 timing metrics (`submitted_at - opened_at = Active Machining Duration`).
- **Option B:** Reuse `completed_at` / `completed_by` for operator submit.
  - *Consequence:* Overwrites/conflicts with QC verdict timestamp in Phase 26/27.

### Q25-17 — Operator releasing an `OPENED` job back to `READY` (`OP-T15`)
- **Option A (Recommended):** Defer `OPENED -> READY` release (`OP-T15`) to a later phase; in Phase 25, once an operator starts a piece, they save drafts and submit.
  - *Consequence:* Minimal Phase 25 scope and avoids rework with `target_quantity` and `DRAFT` cleanup.
- **Option B:** Include `POST /api/v1/piece-operations/{id}/release` (`OPENED -> READY`) in Phase 25 (allowed only when zero `operator_values` exist).
  - *Consequence:* Extra endpoint and concurrency edge cases in Phase 25.
