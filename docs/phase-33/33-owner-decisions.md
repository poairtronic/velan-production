# Phase 33 — PM Operation Controls: Owner Decisions (Po)

**Phase:** 33 (`PM operation controls`: add, skip/bypass, resequence, reopen with mandatory reason)  
**Date:** 2026-12-11  
**Status:** `Q33-1`–`Q33-10` **PENDING** (awaiting Po confirmation before `33.2` implementation)

---

### Q33-1. Scope per control (piece vs. product line vs. both)
- **Options:**
  - **Option A (Recommended):** Support **both** single/bulk piece operations (`1..150` `pieceOperationIds`, matching Phase 25/26/29/32 bulk cap) **and** product-line (`sc_product_id`) for `add`, `bypass`, and `reopen`; `resequence` is **product-line (`sc_product_id`) only** (since `step_order` is on `sc_product_template_steps`).
  - **Option B:** Piece-level only for `add`/`bypass`/`reopen`, forcing PM to pass all piece IDs manually.
- **Consequences:** Option A avoids tedious 150-piece selection when a PM wants to add or bypass a step for an entire product line, while still allowing piece-level control. Option B increases client friction for product-wide changes.
- **Recommendation:** **Option A** (both; bulk cap `1..150` for piece lists).
- **Status:** `PENDING`

---

### Q33-2. Skip = `BYPASSED`: Which `piece_operations` statuses are eligible?
- **Options:**
  - **Option A (Recommended):** Allow `BYPASSED` **only** from `PENDING` or `READY` (before any operator/QC values are submitted). Reject `OPENED`, `QC_PENDING`, `QC_IN_PROGRESS`, `PASSED`, `FAILED`, `CONCESSION_ACCEPTED`, `SUPERSEDED`, `CANCELLED` with `409 Conflict`.
  - **Option B:** Also allow bypassing `OPENED` or `FAILED` operations.
- **Consequences:** Option A preserves Phase 2 (`BR-017`, `05-operation-controls-timing-and-traceability.md:59`) — bypassed steps have zero measurement data, and `FAILED` pieces must go through Phase 28/29/30/32 QC exception dispositions (`CONTINUE` / `RETURN` / `EXTRA_PROCESS` / `REJECT_AND_RESTART`). Option B would orphan draft/submitted measurements and bypass QC exception audit trails.
- **Recommendation:** **Option A** (`PENDING` / `READY` only).
- **Status:** `PENDING`

---

### Q33-3. Add operation: Piece-scoped (Phase 29 pattern) vs. Product-level step
- **Options:**
  - **Option A (Recommended):** Reuse the Phase 29 piece-scoped step pattern (`sc_product_template_steps` with `scoped_piece_id = piece.id`) for single-piece add, and create a product-level step (`scoped_piece_id = NULL`, `is_extra_process = FALSE`) for all active pieces of `sc_product_id` for product-level add. Enforce the exact same parameter & dynamic limit validation rules as `Q29-12` (static params copied from master; `DYNAMIC` params require `min+max` or `target`; limits on `STATIC` rejected).
  - **Option B:** Allow ad-hoc free-text operations without linking to `operations` master data or parameters.
- **Consequences:** Option A guarantees every added step has valid master operation kind (`IN_HOUSE`/`QC`/`VENDOR`) and tolerance parameters for operator/QC grids. Option B breaks operator/QC parameter-based execution grids.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`

---

### Q33-4. Resequence: Precondition on step execution state
- **Options:**
  - **Option A (Recommended):** Allow resequencing **only** for `sc_product_template_steps` where **no piece** has started the step (every non-`SUPERSEDED`/non-`CANCELLED` `piece_operations` row for that step is `PENDING`).
  - **Option B:** Allow resequencing steps that are already `READY` on some pieces.
- **Consequences:** Option A (`05-operation-controls-timing-and-traceability.md:60`) prevents out-of-order execution or stranded `READY` jobs on operator worklists. Option B risks operators opening a step whose predecessor changed mid-flight.
- **Recommendation:** **Option A** (`PENDING` on all pieces only).
- **Status:** `PENDING`

---

### Q33-5. Reopen: Eligible statuses and measurement history handling
- **Options:**
  - **Option A (Recommended):** Allow reopening operations in **`PASSED`**, **`CONCESSION_ACCEPTED`**, or **`BYPASSED`** (when parent piece is not `COMPLETED`, `SCRAPPED`, or `CANCELLED`). Mark the current `piece_operations` row `SUPERSEDED` and insert a new `attempt_no + 1` row in `READY` (matching Phase 29 `RETURN` pattern), keeping all prior `operator_values` and `measurement_values` immutable.
  - **Option B:** Mutate the existing `piece_operations` row back to `READY` in place.
- **Consequences:** Option A preserves immutable measurement and QC audit history (`operator_values`/`measurement_values` DB immutability triggers remain intact) and reuses existing `SUPERSEDED` exclusions across all queries. Option B violates immutability triggers and overwrites historical execution timestamps.
- **Recommendation:** **Option A** (`PASSED` / `CONCESSION_ACCEPTED` / `BYPASSED` -> `SUPERSEDED` + new `attempt_no + 1` `READY` row).
- **Status:** `PENDING`

---

### Q33-6. Permission, mandatory reason, and `Idempotency-Key`
- **Options:**
  - **Option A (Recommended):** Gate PM operation controls with **`PLANNING_MANAGE`** (already seeded to `PM` in `V014:39`, or a new dedicated `OPERATION_CONTROL` permission seeded to `PM` in `V038` if Po prefers finer granularity; `ADMIN` via override), require mandatory `reason` (`trim().length() > 10` chars, matching `SizeCardService.cancel` / `V017:31`), and require `Idempotency-Key` header.
  - **Option B:** Reuse `QC_DISPOSITION_DECIDE` or allow empty/short reasons.
- **Consequences:** Option A cleanly separates routine PM route controls from QC failure dispositions and enforces `BR-016` / `BR-054` auditability and idempotency.
- **Recommendation:** **Option A** (`PLANNING_MANAGE` — or confirm if a new `OPERATION_CONTROL` permission is preferred — plus `reason.trim().length() > 10` and `Idempotency-Key`).
- **Status:** `PENDING`

---

### Q33-7. Does any PM operation control require QC or Management approval?
- **Options:**
  - **Option A (Recommended):** **No.** PM executes add, bypass, resequence, and reopen directly (`PM` only), and every action is recorded in `piece_events` and `audit_logs` (`BR-054`).
  - **Option B:** Require secondary QC or Management approval before bypass/reopen takes effect.
- **Consequences:** Option A matches `05-operation-controls-timing-and-traceability.md:56-61` and avoids blocking shop-floor flow. Option B adds a multi-step approval workflow not in Phase 33 scope.
- **Recommendation:** **Option A** (PM only, audited).
- **Status:** `PENDING`

---

### Q33-8. Should `BYPASSED` (or any Phase 33 control) send an ECR outbox event?
- **Options:**
  - **Option A (Recommended):** **No.** ECR is strictly for `qc_exceptions` (`CONTINUE` / `EXTRA_PROCESS` / `RETURN` / `REJECT_AND_RESTART`) per Phase 31/32.
  - **Option B:** Send an ECR notification on `BYPASSED`.
- **Consequences:** Option A keeps ECR aligned with QC exceptions and avoids noisy non-defect events.
- **Recommendation:** **Option A** (no ECR).
- **Status:** `PENDING`

---

### Q33-9. `VENDOR` steps and `QC` steps in Phase 33 controls
- **Options:**
  - **Option A (Recommended):** Allow `bypass` and `resequence` on `IN_HOUSE`, `QC`, and `VENDOR` `PENDING` steps (e.g., skipping an unneeded vendor heat-treat); block `reopen` on a step if a downstream `VENDOR` step is already in progress/completed (or require explicit handling), and keep `add` limited to `IN_HOUSE` and `QC` kinds (same as Phase 29 `ExtraProcessExecutionService.java:191`) unless `VENDOR` add is needed.
  - **Option B:** Block all Phase 33 controls on `VENDOR` steps entirely.
- **Consequences:** Option A lets PM skip or reorder unstarted vendor steps when routing changes, while keeping `add` safe without vendor DC creation.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`

---

### Q33-10. `step_order` insertion & worklist visibility for added steps
- **Options:**
  - **Option A (Recommended):** On **product-level `add`**, insert at `afterStepOrder + 1` and shift subsequent `sc_product_template_steps.step_order` by `+1` atomically (only allowed if inserted after/before unstarted steps, or shifting all subsequent `step_order`s cleanly since `step_order` is `INT >= 1`); on **single-piece `add`**, place at target `step_order` with `scoped_piece_id = piece.id` (matching Phase 29) and ensure operator/QC worklists include piece-scoped added steps when `READY` / `QC_PENDING`.
  - **Option B:** Append added steps only at the end of the route (`MAX(step_order) + 1`).
- **Consequences:** Option A supports inserting a step anywhere in the sequence (e.g., an extra grinding step before heat-treat) without breaking `findNextPendingOperationsForPieces`. Option B restricts PM to appending at the end.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`
