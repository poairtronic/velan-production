# Phase 23 — Owner Decisions (Po)

**Phase:** 23 (PM Daily Priority List)  
**Date:** 2026-12-08  
**Status:** `Q23-1`–`Q23-12` **CONFIRMED** by Po (`2026-12-08`).

---

## Confirmed Decisions (`Q23-1` – `Q23-12`)

| ID | Topic | Confirmed Decision | Status |
| :--- | :--- | :--- | :--- |
| **Q23-1** | Granularity of a daily priority entry | **Option A:** Product-line + operation per entry (`(priority_date, operator_id, sc_product_id, snapshot_step_id)`). | **CONFIRMED** |
| **Q23-2** | Boundary between Phase 23 and Phase 24 | **Option A:** Phase 23 stores daily priority entries and operator read view; `WORK_ASSIGN` and operator/QC worklists stay in Phase 24. | **CONFIRMED** |
| **Q23-3** | Eligible items for daily priority list | **Option C (with visibility):** `ACTIVE` SC + `READY` `IN_HOUSE` operations only; blocked items (`AWAITING_MATERIAL` / `PENDING`) remain visible in PM candidate views but cannot be added. | **CONFIRMED** |
| **Q23-4** | Operator & section eligibility | **Option A:** Target user must be active, hold role `OPERATOR`, and have a matching `user_sections` link to `operations.section_id`. | **CONFIRMED** |
| **Q23-5** | Day rollover behavior | Manual PM copy/carry-over action only; no automatic midnight rollover job. | **CONFIRMED** |
| **Q23-6** | Priority fields & ordering rules | **Option A:** `priority_date`, `operator_id`, `priority_rank` (`>= 1`, unique per date+operator among `ACTIVE`), optional `target_quantity` (`> 0`), optional `pm_note` (max `200` chars). | **CONFIRMED** |
| **Q23-7** | Changes after work has started | **Option A (with start block):** Reorder allowed anytime; removal requires `removal_reason` (`> 10` trimmed chars) and is blocked once the operation has started. | **CONFIRMED** |
| **Q23-8** | Permissions | **Option A:** Reuse `V014` `PLANNING_MANAGE` (`PM`) and `PLANNING_VIEW` (`OPERATOR`, `QC`, `MANAGEMENT`); no new permission codes. | **CONFIRMED** |
| **Q23-9** | Notification on publish/update | **Option A:** No notification in Phase 23 (deferred to Phase 37). | **CONFIRMED** |
| **Q23-10** | Audit requirements (`BR-054`) | **Option A:** Audit every add, reorder, remove, and copy via `AuditService`; record **one** audit row per reorder request. | **CONFIRMED** |
| **Q23-11** | Due date / SC age sorting inputs (`O-01`) | **Option A:** No due-date sorting in Phase 23; manual `priority_rank` ordering only. | **CONFIRMED** |
| **Q23-12** | SC cancel, `T03R`, and `purge_sc` | **Option A:** SC cancel and `T03R` auto-close affected entries (`AUTO_CLOSED`) with a system `closed_reason` and an audit row; `purge_sc` deletes `daily_priority_entries` rows. | **CONFIRMED** |
