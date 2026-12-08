# Phase 24 — Owner Decisions (Po)

**Phase:** 24 (Work Assignment and Worklists)  
**Date:** 2026-12-08  
**Status:** `Q24-1`–`Q24-12` **CONFIRMED** by Po (`2026-12-08`).

---

## Confirmed Decisions (`Q24-1` – `Q24-12`)

| ID | Topic | Confirmed Decision | Status |
| :--- | :--- | :--- | :--- |
| **Q24-1** | What "assignment" adds beyond Phase 23 | **Option C:** Reuse `daily_priority_entries` as the assignment (product-line + operation), no new table; worklist expands entries to `piece_operations` at read time. | **CONFIRMED** |
| **Q24-2** | Who assigns and reassigns (`WORK_ASSIGN`) | **Option A:** `WORK_ASSIGN` for `PM`, `ADMIN` only by individual override, no operator self-claim. | **CONFIRMED** |
| **Q24-3** | Operator worklist content and ordering | **Option A:** Operator sees `READY` and `OPENED` `piece_operations` of own `ACTIVE` entries for the date, ordered by `priority_rank`, `step_order`, `serial_no`. | **CONFIRMED** |
| **Q24-4** | Visibility of unassigned section items to operators | **Option A:** Strict assigned-only per `AC-026`. | **CONFIRMED** |
| **Q24-5** | Multiple operators on one product-line operation | **Option B:** One operator per product-line operation; splitting deferred. | **CONFIRMED** |
| **Q24-6** | Machine assignment (`piece_operations.machine_id`) | **Option B:** No machine assignment in Phase 24. | **CONFIRMED** |
| **Q24-7** | QC worklist source and filtering | **Option A:** QC worklist = `QC_PENDING` and `QC_IN_PROGRESS` in the QC user's sections; vendor-return QC deferred to the vendor-execution phase. | **CONFIRMED** |
| **Q24-8** | Reassign or unassign after operation started | Blocked once `OPENED`, **except** when the current assignee is inactive (requires `reason > 10` chars). | **CONFIRMED** |
| **Q24-9** | What PM sees as the whole-section board | **Option A:** PM board per-section/step summary with on-demand piece list. | **CONFIRMED** |
| **Q24-10** | Relation to `O-01` (due date still open) | **Option A:** Secondary sort by `sc_headers.created_at`; `O-01` remains open. | **CONFIRMED** |
| **Q24-11** | Interaction with SC cancel, `T03R`, and `purge_sc` | No new work needed (Phase 23.4 auto-close and `V031` `purge_sc` cover it). | **CONFIRMED** |
| **Q24-12** | Employee deactivation hook (`06_Role_Matrix.md:54`) | Computed `assigneeInactive` flag (`users.active = false`) plus PM bulk reassign endpoint; no auto-unassign. | **CONFIRMED** |
| **Q24-13** | Partial mode on `reassign-from-inactive` | Stays strictly all-or-nothing (`422` if any entry fails eligibility); no `allowPartial` mode now. | **CONFIRMED** |
