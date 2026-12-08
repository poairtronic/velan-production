# Phase 24 — Owner Decisions (Po)

**Phase:** 24 (Work Assignment and Worklists)  
**Date:** 2026-12-08  
**Status:** `Q24-1`–`Q24-12` **UNANSWERED** (awaiting Po confirmation before Phase 24 implementation).

---

### Q24-1 — What "Assignment" Adds Beyond a Phase 23 Priority Entry
**Question:** Phase 23 `daily_priority_entries` already stores `(priority_date, operator_id, sc_product_id, snapshot_step_id, priority_rank, target_quantity)`. What should a Phase 24 assignment (`work_assignments`) represent?
- **Option A (Piece-operation level assignment table `work_assignments`):** A `work_assignments` row assigns specific `piece_operations.id` (one or many pieces of a product-line operation) to an `operator_id` (and optionally `machine_id`), independent of `priority_date` (persists across days until completed or reassigned).
  - *Consequences:* Supports splitting 150 pieces across 2 operators (e.g., pieces 1–75 to Op A, 76–150 to Op B), tracks exact piece ownership (`AC-026`), and supports reassignment with audit history (`BR-016`, `BR-054`). Requires `work_assignments` table and `purge_sc` update.
- **Option B (Product-line + operation level assignment without `piece_operations` link):** Assign `(sc_product_id, snapshot_step_id)` to an operator without selecting specific piece IDs.
  - *Consequences:* Duplicates Phase 23's `daily_priority_entries` granularity and cannot split pieces of the same product-line operation between two operators.
- **Option C (No separate assignment table; `daily_priority_entries` IS the assignment):** Treat Phase 23 priority entries as the only assignment.
  - *Consequences:* Leaves `WORK_ASSIGN` with almost nothing to do, breaks multi-day ownership if a date rolls over, and cannot assign specific pieces (`AC-026`).
- **Recommendation:** **Option A (Piece-operation level `work_assignments` table)**.
- **Status:** `UNANSWERED`

---

### Q24-2 — Who Assigns and Reassigns (`WORK_ASSIGN`)
**Question:** Which roles/permissions can assign, reassign, and unassign work?
- **Option A (`WORK_ASSIGN` only — seeded to `PM`, `ADMIN` via override):** Only users with `WORK_ASSIGN` (`PM` by default; `ADMIN` if explicitly granted an `ALLOW` override) can assign, reassign, or unassign. Operators cannot self-assign.
  - *Consequences:* Strictly matches `06_Role_Matrix.md:24` (`PM` = Yes, `ADMIN` = Permission-based, `OPERATOR` = No) and `V014`.
- **Option B (Also allow Operators to self-claim unassigned `READY` pieces in their section):** Operators can claim unassigned pieces.
  - *Consequences:* Contradicts `06_Role_Matrix.md:24` (`OPERATOR` = No) and `AC-026`.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q24-3 — Operator Worklist Content and Ordering
**Question:** What rows should the Operator worklist return, and in what exact order?
- **Option A (Actionable `READY` + `OPENED` `piece_operations` assigned to the operator, ordered by: (1) active today's `daily_priority_entries.priority_rank ASC NULLS LAST`, (2) `sc_headers.created_at ASC` [SC age], (3) `sc_product_template_steps.step_order ASC`, (4) `pieces.serial_no ASC`):**
  - *Consequences:* Strictly honors `AC-026` (PM priority first), keeps in-progress (`OPENED`) work visible, and gives deterministic tie-breaking without requiring `O-01` (`due_date`).
- **Option B (Include `PENDING` / `AWAITING_MATERIAL` assigned pieces as `blocked = true` at the bottom):**
  - *Consequences:* Shows upcoming work that cannot be started yet; may clutter the operator's actionable queue.
- **Recommendation:** **Option A** (with an optional query flag `includeBlocked=true` if needed, defaulting to actionable `READY`/`OPENED` only).
- **Status:** `UNANSWERED`

---

### Q24-4 — Visibility of Unassigned Section Items to Operators
**Question:** May an Operator see `READY` items in their `user_sections` that are **not** assigned to them / **not** in today's priority list?
- **Option A (Strict assigned-only — `AC-026`):** Operators see **only** pieces assigned to them (and/or in their `daily_priority_entries` if Option C in Q24-1; with Option A in Q24-1, assigned to them in `work_assignments`). Unassigned section items are NOT shown to operators.
  - *Consequences:* Strictly satisfies `AC-026` ("operators see only their assigned pieces"). Requires PM to assign work before operators see it.
- **Option B (Assigned + shared unassigned section pool):** Show assigned items first (priority-ordered), plus a secondary "Section Pool (Unassigned)" list.
  - *Consequences:* Relaxes `AC-026` ("operators see only their assigned pieces"), though useful if PM hasn't assigned every piece individually.
- **Recommendation:** **Option A** (strict `AC-026`), unless Po explicitly wants a shared section fallback.
- **Status:** `UNANSWERED`

---

### Q24-5 — Multiple Operators on One Product-Line Operation
**Question:** Can two different operators be assigned to the same `(sc_product_id, snapshot_step_id)`?
- **Option A (Yes, on disjoint pieces):** With piece-operation level `work_assignments`, Operator A can be assigned pieces 1–75 and Operator B pieces 76–150 (at most 1 active assignment per `piece_operation_id`).
  - *Consequences:* Natural support for large batches (`150` pieces) across multiple machines/operators without conflict.
- **Option B (No — at most 1 operator per `(sc_product_id, snapshot_step_id)`):**
  - *Consequences:* Prevents splitting a large batch across two operators.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q24-6 — Machine Assignment (`piece_operations.machine_id`)
**Question:** Should Phase 24 support assigning a `machine_id` (validated against `operation_machines` and `machines.active = true` / `section_id`) when assigning work?
- **Option A (Optional `machineId` on assignment, validated against `operation_machines` when provided):** PM may optionally specify `machineId` during assign/reassign; if provided, validate that `machine` is `active = true` and linked in `operation_machines` (or same `section_id`).
  - *Consequences:* Reuses existing `machines` and `operation_machines` (`V007`) without forcing machine selection if a shop-floor step doesn't need one.
- **Option B (Defer `machineId` assignment to Phase 25 or Phase 41):** Leave `machine_id` null in Phase 24.
  - *Consequences:* Operators/PM cannot see target machine on the worklist until later.
- **Recommendation:** **Option A (optional `machineId`)**.
- **Status:** `UNANSWERED`

---

### Q24-7 — QC Worklist Source and Filtering
**Question:** What appears on the QC worklist (`GET /api/v1/worklists/qc`), and how is it filtered/ordered?
- **Option A (`piece_operations` in `QC_PENDING` or `QC_IN_PROGRESS` for `ACTIVE` SCs, filtered by QC inspector's `user_sections` via `SectionScopeResolver`, ordered by `QC_IN_PROGRESS` claimed-by-me first, then oldest submission/SC age):**
  - *Consequences:* Matches `04-operator-execution-qc-and-pm-dispositions.md` §2.2, respects `SectionScopeResolver` (`0` sections = fail-closed), and separates `QC_PENDING` (unclaimed) from `QC_IN_PROGRESS` (claimed).
- **Option B (Also include vendor-returned pieces awaiting return inspection `VENDOR_RETURN_INSPECT`):**
  - *Consequences:* Vendor tracking tables (`vendor_dc_trackers` / Phase 34–35) are not populated yet; better added in Phase 34/35.
- **Recommendation:** **Option A** (with vendor-return integration added in Phase 34/35).
- **Status:** `UNANSWERED`

---

### Q24-8 — Reassign or Unassign After the Operation Has Started
**Question:** Can PM reassign or unassign a `piece_operation` after an operator has already opened it (`OPENED`) or entered draft `operator_values`?
- **Option A (Allowed for `READY` anytime with mandatory `reason` > 10 chars; for `OPENED` with no submitted `operator_values`, allowed only with mandatory `reason` > 10 chars and `forceReassignOnOpened = true`; blocked `409` once `QC_PENDING` or later):**
  - *Consequences:* Handles mid-shift operator absence or deactivation (`06_Role_Matrix.md:54`) while protecting against accidental takeover of an actively `OPENED` job and preserving `BR-016` / `BR-054` auditability.
- **Option B (Block reassign/unassign completely once `OPENED`):**
  - *Consequences:* Cannot recover an `OPENED` piece if an operator goes on leave or is deactivated without first building an operator "release job" flow in Phase 25.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q24-9 — What PM Sees as the Whole-Section Board
**Question:** What should the PM section board endpoint (`GET /api/v1/worklists/section-board`) return?
- **Option A (Aggregated per-section / per-product-line-operation summary + optional piece drill-down):** Shows for each `(sc_product_id, snapshot_step_id)` in a section: total pieces, `PENDING`/`AWAITING_MATERIAL` count, `READY` unassigned count, `READY` assigned count (by operator), `OPENED` count, `QC_PENDING`/`QC_IN_PROGRESS` count, `PASSED`/`FAILED` count, and whether it is in today's `daily_priority_entries`.
  - *Consequences:* Gives PM an instant workload/bottleneck overview across all sections without transferring thousands of individual piece rows by default.
- **Option B (Flat list of all `piece_operations` in the section):**
  - *Consequences:* Heavy payload when SCs have 2,400+ pieces; harder for PM to see unassigned vs assigned totals at a glance.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q24-10 — Relation to `O-01` (Due Date Still Open)
**Question:** `04-operator-execution-qc-and-pm-dispositions.md` §1.1 mentions sorting by PM priority ranking, contract delivery date, and sequence. Since `O-01` (due date source) is still open and no `due_date` column exists, how should Phase 24 tie-break worklist order?
- **Option A (Sort by `daily_priority_entries.priority_rank ASC NULLS LAST`, then `sc_headers.created_at ASC` [SC age], `step_order ASC`, `pieces.serial_no ASC`):** Consistent with Phase 23 `Q23-11`.
  - *Consequences:* Deterministic ordering without guessing `O-01`.
- **Option B (Add a manual `due_date` column to `sc_headers` now):**
  - *Consequences:* Pre-empts `O-01` before RM `reference_date` vs manual is decided.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q24-11 — Interaction with SC Cancel, `T03R`, and `purge_sc`
**Question:** Phase 23.4 auto-closes `daily_priority_entries` on SC cancel (`SC_CANCELLED`) and `T03R` (`MATERIAL_REVOKED`). How should `work_assignments` behave on SC cancel, `T03R`, and `purge_sc`?
- **Option A (Auto-close `ACTIVE` `work_assignments` on SC cancel and `T03R` inside the same transaction via port, and add `work_assignments` to `purge_sc`):**
  - *Consequences:* Prevents cancelled or material-revoked pieces from lingering as active operator assignments; keeps `purge_sc` clean.
- **Option B (Keep assignments active on `T03R` and hide them in the worklist query because `piece_operations.status = 'PENDING'`):**
  - *Consequences:* Leaves stale `ACTIVE` assignment rows behind if material is never re-issued, though pieces would automatically reappear if material is re-issued later.
- **Recommendation:** **Option A for SC cancel and `purge_sc`**; for `T03R`, either **Option A** (consistent with Phase 23.4) or **Option B** if PM expects assignments to resume automatically upon re-issue. (Recommend **Option A** for consistency with Phase 23.4 `Q23-12`.)
- **Status:** `UNANSWERED`

---

### Q24-12 — Employee Deactivation Hook (`06_Role_Matrix.md:54`)
**Question:** `06_Role_Matrix.md:54` states: *"When Admin deactivates an employee with active work: block access immediately and revoke all refresh tokens; notify PM; PM chooses return of incomplete quantity to shared worklist or reassignment; completed measurements/history remain unchanged; audit the deactivation and reassignment."* Should Phase 24 wire an employee-deactivation check/hook?
- **Option A (Surface deactivated-assignee items on PM's section board as `assigneeInactive = true` + provide bulk reassign/unassign endpoint; optionally emit `rm_intake_attention` or defer notification to Phase 37):**
  - *Consequences:* Keeps `iam` decoupled from `execution` (or uses a lightweight port), lets PM immediately see and bulk-reassign/return incomplete work of a deactivated employee without losing history.
- **Option B (Auto-unassign all incomplete `READY` work immediately when Admin deactivates a user):**
  - *Consequences:* Doesn't give PM the choice between returning to shared worklist vs direct reassignment (`06_Role_Matrix.md:54`).
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`
