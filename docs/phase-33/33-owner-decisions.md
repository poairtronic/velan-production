# Phase 33 — PM Operation Controls: Owner Decisions (Po)

**Phase:** 33 (`PM operation controls`: add, skip/bypass, resequence, reopen with mandatory reason)  
**Date:** 2026-12-11  
**Status:** `Q33-1`–`Q33-19` **DECIDED** (Po confirmed on `2026-12-11`)

---

### Q33-1. Scope per control (piece vs. product line vs. both)
- **Decision (`Option A`):** Support **both** per-piece (`1..150`, all-or-nothing) **and** per-product-line (`sc_product_id`) for `add`, `bypass`, and `reopen`; `resequence` is **product-line (`sc_product_id`) only**.
- **Status:** `DECIDED` (2026-12-11)

### Q33-2. Skip = `BYPASSED`: Which `piece_operations` statuses are eligible?
- **Decision (`Option A`):** Bypass allowed **only** from `PENDING` or `READY` (no values submitted). Status transitions to `BYPASSED`.
- **Status:** `DECIDED` (2026-12-11)

### Q33-3. Add operation: Piece-scoped (Phase 29 pattern) vs. Product-level step
- **Decision (`Option A`):** Piece-scoped `add` reuses the Phase 29 scoped-step pattern (`scoped_piece_id = piece.id`); product-level `add` inserts a normal template step (`is_extra_process = FALSE`, `scoped_piece_id = NULL`). Dynamic parameters follow `Q29-12` / `Q29-17`; operation must be an active `IN_HOUSE` or `QC` master operation.
- **Status:** `DECIDED` (2026-12-11)

### Q33-4. Resequence: Precondition on step execution state
- **Decision (`Option A`):** Resequence allowed **only** if every non-terminal piece is `PENDING` on all affected steps.
- **Status:** `DECIDED` (2026-12-11)

### Q33-5. Reopen: Eligible statuses and measurement history handling
- **Decision (`Option A`):** Reopen allowed from `PASSED`, `CONCESSION_ACCEPTED`, or `BYPASSED`, when the parent piece is not `COMPLETED`, `SCRAPPED`, `CANCELLED`, or `REJECTED`. Old `piece_operations` row is marked `SUPERSEDED`, and a new row is inserted with `attempt_no + 1` in `READY`; measurement history remains immutable.
- **Status:** `DECIDED` (2026-12-11)

### Q33-6. Permission, mandatory reason, and `Idempotency-Key`
- **Decision (`New permission`):** New permission **`OPERATION_CONTROL`** (`V038`), granted to `PM` (Admin via override); mandatory `reason.trim().length() > 10`; `Idempotency-Key` required on all writes.
- **Status:** `DECIDED` (2026-12-11)

### Q33-7. Does any PM operation control require QC or Management approval?
- **Decision (`Option A`):** **No.** PM only (no QC or Management approval); every action is audited (`recordBatch`, never per-row loop).
- **Status:** `DECIDED` (2026-12-11)

### Q33-8. Should `BYPASSED` (or any Phase 33 control) send an ECR outbox event?
- **Decision (`Option A`):** **No** ECR outbox event for any Phase 33 control.
- **Status:** `DECIDED` (2026-12-11)

### Q33-9. `VENDOR` and `QC` steps in Phase 33 controls
- **Decision (`CHANGED`):** Bypass allowed for **`IN_HOUSE`** and **`VENDOR`** steps (`PENDING`/`READY` only); **`QC`-kind steps cannot be bypassed in v1** (`422`). `Add` stays `IN_HOUSE` or `QC`.
- **Status:** `DECIDED` (2026-12-11)

### Q33-10. `step_order` shifting & worklist visibility for added steps
- **Decision (`Option A`):** Product-level `add` shifts `step_order` of **all** steps `>=` insert position in that `sc_product` (including scoped/extra steps); piece-scoped added steps are visible on operator/QC worklists.
- **Status:** `DECIDED` (2026-12-11)

### Q33-11. Product-level `add` precondition (`NEW`)
- **Decision (`NEW`):** Product-level `add` is allowed **only** if every non-terminal piece has only `PENDING` operations at `step_order >=` insert position; otherwise `409 Conflict` (PM uses piece-scoped `add`).
- **Status:** `DECIDED` (2026-12-11)

### Q33-12. Reopen latest resolved step only (`NEW`)
- **Decision (`NEW`):** Reopen **only** the piece's latest resolved step (no later step `IN_PROGRESS` or resolved); a `READY` next step reverts to `PENDING`; deeper rewind uses `RETURN` (Phase 29).
- **Status:** `DECIDED` (2026-12-11)

### Q33-13. Reopen & daily priority entries (`NEW`)
- **Decision (`NEW`):** Reopen leaves `daily_priority_entries` unchanged; PM re-plans. (By contrast, bypass of the last open step transitions the piece to `COMPLETED` and calls `markDoneIfCompleted`.)
- **Status:** `DECIDED` (2026-12-11)

### Q33-14. Extra-process steps (`is_extra_process = TRUE`) (`NEW`)
- **Decision (`NEW`):** Extra-process steps (`is_extra_process = TRUE`) cannot be bypassed or reopened (`422`).
- **Status:** `DECIDED` (2026-12-11)

### Q33-15. `VENDOR` steps in reopen vs. bypass (`NEW`)
- **Decision (`NEW`):** `VENDOR` steps cannot be reopened in v1 (`422`); bypass of `PENDING`/`READY` `VENDOR` steps is allowed.
- **Status:** `DECIDED` (2026-12-11)

### Q33-16. Bypass on `AWAITING_MATERIAL` pieces (`NEW`)
- **Decision (`NEW`):** Bypass is allowed on `AWAITING_MATERIAL` pieces; material unblock readies the first unresolved (not `BYPASSED`) attempt-current step; a bypass that would complete an `AWAITING_MATERIAL` piece returns `409 Conflict`.
- **Status:** `DECIDED` (2026-12-11)

### Q33-17. Extra-process / rework piece statuses (`NEW`)
- **Decision (`NEW`):** Bypass, reopen, and add return `409 Conflict` for pieces in `IN_PRODUCTION_EXTRA_PROCESS` or `IN_PRODUCTION_REWORK`.
- **Status:** `DECIDED` (2026-12-11)

### Q33-18. Add precondition & readiness (`NEW`, amends `Q33-11`)
- **Decision (`NEW`):** Add (both scopes): steps at `step_order >=` insert position may be `PENDING` or `READY`; a `READY` step reverts to `PENDING` and the new step becomes `READY` if it is the piece's next operation (`IN_HOUSE`/`QC`). Amends `Q33-11`. Resequence stays `PENDING`-only (`Q33-4`).
- **Status:** `DECIDED` (2026-12-11)

### Q33-19. Template re-apply blocked after Phase 33 `ADD` or `RESEQUENCE` (`NEW`)
- **Decision (`NEW`):** Template re-apply on an `sc_product` that has any Phase 33 `ADD` or `RESEQUENCE` returns `409 Conflict` (PM must use Phase 33 controls). Marker: `piece_events` (`event_type IN ('OPERATION_ADDED', 'OPERATIONS_RESEQUENCED')`) joined to `pieces.sc_product_id`.
- **Status:** `DECIDED` (2026-12-11)

- **Note (Q35-L):** The effective PM `OPERATION_CONTROL` grant comes from `V045__grant_operation_control_to_pm.sql` (Phase 36 commit `f33852e`), because the `V038` row (`...00000040`) collided with `V014` row 64 under `ON CONFLICT DO NOTHING`.
