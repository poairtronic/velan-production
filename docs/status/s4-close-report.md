# S4 Close-Out Report

**Date:** 2026-12-24  
**Scope:** S4 rules 1–7, decisions 1–2, Neon read-only check & backfill dry run for SC `2670`.  
**Branch / Commits:** Uncommitted working tree preserved. No commit created.

---

## 1. Decisions & Rule-by-Rule Status

| Item | Requirement / Decision | Status | Evidence (`file:line`) | Notes / Fix Applied |
| :--- | :--- | :--- | :--- | :--- |
| **Decision 1** | Carry-forward: keep read-time filter. No scheduled job. | **DONE** | `JdbcWorklistRepository.java:65, 108, 155, 224` | Unchanged; read-time query carries forward `ACTIVE` entries with unsaved pieces. |
| **Decision 2** | Save = immediate `QC_PENDING`. No `SAVED` status. Remove batch **Submit** button. | **DONE** | `MyWorkOperationPage.tsx:332-336` | Removed batch `Submit` button, `confirmOpen` state, `handleConfirmSubmit`, and unused `useNavigate`. Per-piece **Save** remains and calls immediate `QC_PENDING`. |
| **Rule 1** | Piece not saved = not completed. Carries forward automatically. No "Not completed" toggle. | **DONE** | `MyWorkOperationPage.tsx`, `JdbcWorklistRepository.java:65, 108, 155` | No "Not completed" toggle/button exists. |
| **Rule 2** | Saved piece cannot be edited. Server rejects any later change. | **DONE** | `OperatorExecutionService.java:86-92, 1344-1347`, `MyWorkOperationPage.tsx:148-156, 444-459` | Server lock unchanged. UI locks any status in `SAVED_LOCKED_STATUSES`. |
| **Rule 3** | Any blank field (including optional text) blocks saving (422). Out-of-tolerance warns only. | **DONE** | `OperatorExecutionService.java:1278-1288`, `MyWorkOperationPage.tsx:286-290` | Removed `!p.isOptional` filter in `MyWorkOperationPage.tsx`. |
| **Rule 4** | `getGrid`, `save`, and `submit` act only on pieces of this `daily_priority_entry_id`. | **DONE** | `JdbcOperatorExecutionRepository.java:409-413`, `OperatorExecutionService.java:1349-1353` | `getGrid` now returns both `OPENED` and already-saved pieces (`QC_PENDING`, `QC_IN_PROGRESS`, `PASSED`, `FAILED`, `CONCESSION_ACCEPTED`, `BYPASSED`) for `po.daily_priority_entry_id = ?`. `validateGridPieceOperations` rejects `NULL` or mismatched `dailyPriorityEntryId`. |
| **Rule 5** | Carried entries show "Carried from" badge in Daily Priorities. | **DONE** | `DailyPrioritiesPage.tsx:419-423` | Renders `Carried from {entry.priorityDate}` badge. |
| **Rule 6** | Fields come only from SC's own step copy. No master fallback. | **DONE** | `TolerancesReadService.java:53-56`, `JdbcOrderRepository.java:2006-2019` | Strictly reads `sc_product_step_parameters LEFT JOIN sc_product_dynamic_values`. |
| **Rule 7** | Show all drawing revisions beside fields, newest marked "Latest". | **DONE** | `OperatorExecutionService.java:162-182`, `MyWorkOperationPage.tsx:396-435` | Returns all revisions ordered newest first with `is_latest`. |
| **Fix 4** | Remove `tsc` error at `WaitingQueuePage.tsx(131,10)`. | **DONE** | `WaitingQueuePage.tsx:129-175` | Removed unused `productOptions` / `setProductOptions`. `familyOptions` and `operationOptions` remain intact. |
| **Fix 5** | Confirm 1-of-2 saved piece carries forward; 2-of-2 stops carrying. | **DONE** | `JdbcWorklistRepository.java:65-72, 224-228` | `findOperatorEntrySummaries` (`:65-72`) and `findOperatorActiveEntries` (`:224-228`) filter `po.status IN ('PENDING', 'READY', 'OPENED', 'IN_PROGRESS')` with `JOIN piece_operations po ON po.daily_priority_entry_id = d.id`. When 1 of 2 pieces is saved (`QC_PENDING`), the other `OPENED` piece keeps the entry in My Work and carrying forward. Once both are saved (`QC_PENDING`), zero rows match and the entry no longer appears/carries. |

---

## 2. Neon Read-Only Check (`velan_dev`) & SC 2670 Dry Run

- **`velan_dev.sc_product_step_parameters` total rows:** `251`
- **SC `2670`:** `3` products, `29` snapshot steps, **`0` rows** in `sc_product_step_parameters`.
- **Why operator page showed no fields for SC `2670`:** Because Rule 6 enforces no master fallback, `0` rows in `sc_product_step_parameters` returns zero fields. Meanwhile, master `operation_parameters` has 2–5 parameters per step for those operations.
- **SC `2670` drawings:** **3 `SC_DRAWING` rows** exist (`merged (1).pdf`, `PO - 1495 SC - 2598 (1).pdf`, `merged (1).pdf`), all with `sc_product_id IS NULL` (version 1). These match `listDrawingsForEntry`'s `OR (dd.sc_id = d.sc_id AND dd.sc_product_id IS NULL)` clause.
- **Backfill dry run (NO writes performed — awaiting OK):**
  - Snapshot steps in SC `2670` missing parameters: **`29`**
  - Rows that would be copied from `velan_dev.operation_parameters` into `velan_dev.sc_product_step_parameters`: **`89`**

---

## 3. Files Changed
1. `backend/src/main/java/com/velan/production/execution/internal/application/OperatorExecutionService.java`
2. `backend/src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperatorExecutionRepository.java`
3. `frontend/src/features/execution/MyWorkOperationPage.tsx`
4. `frontend/src/features/execution/WaitingQueuePage.tsx`
5. `docs/status/s4-close-report.md`

---

## 4. Verification
- **Backend compile (`mvnw.cmd compile`):** **PASSED**
- **Frontend type-check (`npx tsc -b`):** **PASSED** (0 errors)
- **Neon read-only query (`velan_dev`):** **PASSED**
- **Live browser verification:** **NOT DONE** in this session.

---

## 5. Manual Test Steps
1. Open **My Work → Operation** (`?entryId=<id>` with 2 pieces): confirm there is no batch **Submit** button, only **Save Draft** and per-piece **Save**.
2. Save 1 of the 2 pieces → reload the page: confirm **both** pieces appear, the saved piece is **locked** (`Saved — Cannot be edited`) with its saved values visible, and the second piece remains editable.
3. Return to **My Work**: confirm the entry still appears (with 1 remaining piece).
4. Save the second piece → return to **My Work**: confirm the entry no longer appears.
5. Confirm SC `2670` backfill dry run (`89` rows across `29` steps) and let us know if you want the backfill executed.
