# Phase 23 — Owner Decisions (Po)

**Phase:** 23 (PM Daily Priority List)  
**Date:** 2026-12-08  
**Status:** `Q23-1`–`Q23-12` **UNANSWERED** (awaiting Po confirmation before Phase 23 implementation).

---

### Q23-1 — Granularity of a Daily Priority Entry
**Question:** What is the target granularity of each row in an operator's daily priority list?
- **Option A (Product-line + Operation):** Each priority entry targets `(priority_date, operator_id, sc_product_id, snapshot_step_id / operation_id)` (e.g., "Operator A: SC-101 / Flange hm / CNC Turning = Priority 1").
  - *Consequences:* Compact list for PM to manage (one row per batch/operation instead of hundreds of piece rows); handles large quantities cleanly; Phase 24 can assign specific pieces or let the operator pick `READY` pieces from that prioritized product-line operation.
- **Option B (Per Piece / Piece Operation):** Each priority entry targets an individual `piece_operations.id`.
  - *Consequences:* High row volume (e.g., 16 products × 150 pieces = 2,400 rows per SC); tedious for PM to rank piece-by-piece daily; duplicates Phase 24's per-piece assignment scope.
- **Option C (Hybrid):** Product-line + operation by default, with optional specific `piece_id` list.
  - *Consequences:* More complex schema, validation, and conflict/uniqueness rules in Phase 23.
- **Recommendation:** **Option A (Product-line + Operation)**.
- **Status:** `UNANSWERED`

---

### Q23-2 — Boundary Between Phase 23 and Phase 24
**Question:** Where does Phase 23 (`PM daily priority list`) end and Phase 24 (`Work assignment and worklists`) begin?
- **Option A (Priority-first in 23; piece assignment & full worklists in 24):** Phase 23 delivers PM CRUD/reordering of per-operator daily priority lists (at product-line + operation granularity) and an operator read endpoint (`GET /api/v1/planning/my-daily-priority`) ordered by PM rank. Phase 24 delivers explicit piece/operation assignment/reassignment (`WORK_ASSIGN`), QC worklists, and full operator worklists.
  - *Consequences:* Clean separation matching `MASTER_PHASE_LIST.md` (`23` depends on `19`; `24` depends on `23`); avoids blocking Phase 23 on QC worklists and deactivation reassignment flows.
- **Option B (Merge `WORK_ASSIGN` piece assignment into Phase 23):** Build both daily priority lists and piece-level assignment/reassignment in Phase 23.
  - *Consequences:* Doubles Phase 23 scope and leaves Phase 24 with only QC worklists.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-3 — Eligible Items for a Daily Priority List
**Question:** Which product-line operations can PM add to an operator's daily priority list?
- **Option A (Active SC + currently `READY` only):** Require `sc_headers.status = 'ACTIVE'` and `>= 1` `piece_operations` row in `READY` status for that product-line operation (meaning material is issued for Op 1, or predecessor passed for Op N).
  - *Consequences:* Prevents PM from prioritizing work that operators cannot execute; keeps the operator's daily queue 100% actionable. Requires a decision on what happens if material is later revoked (`T03R` in Phase 22).
- **Option B (Active SC + `READY` or `PENDING` / `AWAITING_MATERIAL`):** Allow PM to pre-plan upcoming operations even before material is issued or predecessor passes, flagging blocked items in the response.
  - *Consequences:* PM can prepare tomorrow's list in advance while waiting for RM material issue or overnight QC, but operator view must clearly separate actionable (`READY`) vs blocked items.
- **Option C (Option A for `IN_HOUSE` operations only, excluding `VENDOR` and `QC`):** Same as Option A, plus restrict `operations.kind = 'IN_HOUSE'`.
  - *Consequences:* Prevents accidentally putting `VENDOR` or `QC` steps on an operator's daily list.
- **Recommendation:** **Option C** (or **Option B** restricted to `operations.kind = 'IN_HOUSE'` if pre-planning before material issue is desired).
- **Status:** `UNANSWERED`

---

### Q23-4 — Operator & Section Eligibility
**Question:** Who can be assigned a daily priority list, and must the operator's `user_sections` match the operation's `section_id`?
- **Option A (Strict active `OPERATOR` + matching `user_sections`):** Target user must be `active = true`, hold role `OPERATOR`, and be linked in `user_sections` to `operations.section_id`.
  - *Consequences:* Enforces `SectionScopeResolver` (`0` sections = fail-closed) and prevents assigning a Grinding operator to a CNC Turning step. If an operator has no sections assigned yet, PM gets `422` until Admin links them.
- **Option B (Active `OPERATOR` only; warn or allow cross-section):** Allow any active `OPERATOR` regardless of `user_sections`.
  - *Consequences:* Breaks section-based isolation (`SectionScopeResolver` in Phase 10) unless `user_sections` is bypassed for prioritized items.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-5 — Day Rollover Behavior
**Question:** How are priority lists scoped by date (`priority_date`), and what happens when incomplete items remain at end of day?
- **Option A (Explicit date-keyed lists + manual PM "carry-over / copy" action):** Each list is keyed by `priority_date` (business `LocalDate`). Incomplete items from yesterday do **not** auto-mutate today's list; PM can explicitly call a copy/carry-over action to bring unfinished items into today's list.
  - *Consequences:* Deterministic history (yesterday's plan stays intact for planned-vs-actual reporting in Phase 40/41), no surprise cron mutations.
- **Option B (Automatic midnight rollover job):** A scheduled job copies incomplete items from `D-1` to `D`.
  - *Consequences:* Adds scheduler/ShedLock complexity and may clutter today's list with stale priorities if PM hasn't reviewed them.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-6 — Priority Fields & Ordering Rules
**Question:** What fields belong on each daily priority item, and how is ordering enforced?
- **Option A (Minimal deterministic fields):** `priority_date` (`DATE`), `operator_id` (`UUID`), `sc_id`, `sc_product_id`, `snapshot_step_id`, `priority_rank` (`INT >= 1`, unique per `(priority_date, operator_id)`), optional `target_quantity` (`INT > 0`), optional `pm_note` (`TEXT`), `created_by`, `created_at`, `updated_by`, `updated_at`. Uniqueness on `(priority_date, operator_id, sc_product_id, snapshot_step_id)`.
  - *Consequences:* Simple, unambiguous strict ordering (`ORDER BY priority_rank ASC`) satisfying `AC-026`; no dependency on unbuilt shift/calendar/due-date tables (Phase 41).
- **Option B (Include `due_date` / `urgency_tier` / `planned_minutes` now):** Add scheduling/capacity fields in Phase 23.
  - *Consequences:* Pulls Phase 41 (`Scheduling, targets, bottleneck detection`) and unresolved `O-01` (`due_date`) into Phase 23.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-7 — Changes After Work Has Started
**Question:** Can PM reorder, edit, or remove a daily priority item after an operator has already opened/submitted pieces (`OPENED` / `QC_PENDING` / `PASSED`) for that product-line operation?
- **Option A (Reorder & note/target edits allowed anytime; remove allowed with mandatory reason if work already started):** PM can always reorder ranks for remaining `READY` pieces; removing an entry after work has started on that day/item requires a mandatory reason (`> 10` trimmed chars, audited) and never deletes/alters already-recorded `piece_operations` or `operator_values`.
  - *Consequences:* Supports real-time shop-floor reprioritization while preserving `BR-054` auditability and execution history.
- **Option B (Lock item completely once any piece is `OPENED`):** Disallow any edit/removal once work starts.
  - *Consequences:* Too rigid if PM needs to pull an operator off a 150-piece batch mid-day for an urgent order.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-8 — Permissions (`PLANNING_MANAGE`, `PLANNING_VIEW`, `ADMIN` access)
**Question:** Which permissions govern Phase 23 endpoints, and should `ADMIN` have `PLANNING_MANAGE` by default?
- **Option A (Use existing `PLANNING_MANAGE` and `PLANNING_VIEW` as seeded in `V014`):** `PLANNING_MANAGE` (currently `PM` only; `ADMIN` can be granted via override if needed) for all write/reorder/carry-over/PM-read endpoints; `PLANNING_VIEW` (currently `OPERATOR`, `QC`, `MANAGEMENT`) for `GET /api/v1/planning/my-daily-priority` (and PM/Management read views).
  - *Consequences:* Zero permission-catalog or `V014` changes needed; strictly matches `PermissionCatalog.java` and `V014`.
- **Option B (Also grant `PLANNING_MANAGE` and `PLANNING_VIEW` to `ADMIN` in a migration):** Add `ADMIN` grants to `role_permissions`.
  - *Consequences:* `06_Role_Matrix.md:23` lists `ADMIN` as `Permission-based` (not `Yes`), so `V014` intentionally omitted `ADMIN`.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-9 — Notification When Priority List Is Published / Updated
**Question:** How should operators (or PM) be notified when a daily priority list is set or changed?
- **Option A (No push notification in Phase 23; defer SSE/in-app notifications to Phase 37):** Operators see the latest PM priority order on each `GET /api/v1/planning/my-daily-priority` fetch; `rm_intake_attention` is **not** used for operator priority updates (because `rm_intake_attention` is a PM/Admin RM-intake queue gated by `INTEGRATION_STATUS_VIEW`).
  - *Consequences:* Cleanly respects the absence of notification/SSE infrastructure (Phase 37) without misusing `rm_intake_attention` for operators.
- **Option B (Add priority-change events to an outbox/stub now):** Emit domain events or outbox rows for Phase 37 to consume later.
  - *Consequences:* Extra table/outbox work before Phase 37's notification schema is designed.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-10 — Audit Requirements (`BR-054`)
**Question:** What audit granularity and reason requirements apply to Phase 23 priority list actions?
- **Option A (Audit every create, reorder, update, carry-over, and delete via `AuditService`):** Record `CREATE` / `UPDATE` / `DELETE` in `audit_logs` with `sc_id` (when single-SC, or per-item), `oldValue`/`newValue` (rank, operator, target), and `Idempotency-Key` support on mutating endpoints; require a trimmed `reason` (`> 10` chars) on post-start removal or cross-day/urgent rescheduling (`FR-007`, `BR-054`).
  - *Consequences:* Full compliance with `BR-054` and `FR-007` using existing `AuditService` and `AuditAction`.
- **Option B (Audit only deletes/reschedules, not initial daily list creation):** Lighter `audit_logs` volume.
  - *Consequences:* Incomplete trail of who set or changed an operator's daily priority.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-11 — Due Date / SC Age Sorting Inputs (`O-01`)
**Question:** `FR-007` mentions PM reviewing delivery date (`O-01`), SC age, and manager priority. Since `purchase_orders` and `sc_headers` currently have no `due_date` column, how should Phase 23 handle PM's planning candidates view?
- **Option A (Sort/show by `sc_headers.created_at` [SC age] and `sc_number`/`po_number`, deferring `due_date` until `O-01` is resolved):** Do not add a `due_date` column in Phase 23.
  - *Consequences:* Unblocks Phase 23 without guessing `O-01` (RM `reference_date` vs manual due date).
- **Option B (Add nullable `due_date` to `sc_headers` now):** Allow manual due date entry in Phase 23.
  - *Consequences:* Modifies `sc_headers` before `O-01` is decided.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`

---

### Q23-12 — Interaction with Size Card Cancel, `purge_sc`, and Material Revoke (`T03R`)
**Question:** How should daily priority entries behave if an SC is cancelled (`SizeCardService.cancel`), purged (`purge_sc`), or has material revoked (`T03R`)?
- **Option A (Update `purge_sc` in Phase 23 migration; auto-clean or mark inactive on SC cancel; flag on `T03R`):** Add the new Phase 23 table(s) to `purge_sc(p_sc_id)` (following `V030` precedent); on SC cancel, delete or mark `CANCELLED` any future/unstarted priority entries; on `T03R`, keep the priority entry but surface `hasReadyPieces = false` / `materialBlocked = true` in read responses.
  - *Consequences:* Keeps `purge_sc` safe for test/admin cleanup and prevents stale cancelled SCs from appearing in operator queues.
- **Option B (Block SC cancel / `T03R` if a daily priority entry exists):** Require PM to manually delete priority entries first.
  - *Consequences:* Adds friction to Admin SC cancel and `T03R` material revoke.
- **Recommendation:** **Option A**.
- **Status:** `UNANSWERED`
