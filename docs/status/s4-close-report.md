# S4 Close-Out Report

**Date:** 2026-12-25  
**Scope:** S4 checks 1–8 (`velan_dev`).  
**Branch / Commits:** Uncommitted working tree preserved. No commit created.

---

## 1. Check-by-Check Status

| # | Check | Status | Verification | Evidence (`file:line`) | Notes |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **1** | Save 1 of 2 pieces: it locks and shows its values after reload. | **DONE** | code only | `JdbcOperatorExecutionRepository.java:411-413`, `MyWorkOperationPage.tsx:148-156, 444-459` | `getGrid` returns both `OPENED` and saved statuses (`QC_PENDING`, `QC_IN_PROGRESS`, `PASSED`, `FAILED`, `CONCESSION_ACCEPTED`, `BYPASSED`) for `po.daily_priority_entry_id = ?`. UI locks saved pieces (`Saved — Cannot be edited`) with their values visible. |
| **2** | The server rejects any change to a saved piece. | **DONE** | code only | `OperatorExecutionService.java:91-97, 1349-1356` | `validateGridPieceOperations` throws `BusinessRuleException` if `row.submittedAt() != null` or `SUBMITTED_OP_STATUSES.contains(row.status())` or status != `OPENED`. |
| **3** | A blank field, unchosen Yes/No or unticked checklist blocks Save. Out of tolerance only warns. | **DONE** | code only | `OperatorExecutionService.java:1282-1293`, `MyWorkOperationPage.tsx:249-253, 286-290, 515-518` | Server checks every spec in `specsByParamId.values()` regardless of optionality. UI `isBlankValue` blocks blank text/numeric and unchosen `BOOLEAN` radio buttons; out-of-tolerance shows amber warning only. |
| **4** | The unsaved piece carries to the same operator the next day, with a "Carried from" badge. After all pieces are saved, it stops carrying. | **DONE** | code only | `JdbcWorklistRepository.java:65-72, 224-228`, `DailyPrioritiesPage.tsx:444-449` | Read-time query carries forward `ACTIVE` entries with `po.status IN ('PENDING', 'READY', 'OPENED', 'IN_PROGRESS')`. Daily Priorities renders `Carried from {entry.priorityDate}` badge when `entry.priorityDate < priorityDate`. |
| **5** | `getGrid`, `save` and `submit` touch only this `daily_priority_entry_id`. | **DONE** | code only | `JdbcOperatorExecutionRepository.java:411-413`, `OperatorExecutionService.java:1349-1353` | `getGrid` filters `WHERE po.daily_priority_entry_id = ?`. `validateGridPieceOperations` rejects mismatched or `NULL` `dailyPriorityEntryId`. |
| **6** | All drawing revisions show beside the fields, newest marked "Latest". | **DONE** | code only | `OperatorExecutionService.java:172-190`, `MyWorkOperationPage.tsx:396-435` | `listDrawingsForEntry` orders by `dd.created_at DESC, dd.version_no DESC` and marks row 1 as `is_latest`. UI displays all revisions with `v{version_no}` and `Latest` badge on newest. |
| **7** | Job Board shows "X completed out of Y" correctly after each Save. | **DONE** | code only | `JdbcWorklistRepository.java:251-293`, `JobBoardPage.tsx:375-379` | `findScSteps` counts `QC_PENDING` (and later statuses) in `completed_pieces` and all non-`SUPERSEDED` pieces in `total_pieces`. UI renders `{completedPieces} completed out of {totalPieces}`. |
| **8** | My Work counts `IN_PROGRESS` pieces, but `getGrid` does not return that status. Check whether an entry can show in My Work with a missing piece. | **DONE** (Option 1 applied) | code only | `JdbcOperatorExecutionRepository.java:412`, `OperatorExecutionService.java:1359-1363` | Added `'IN_PROGRESS'` to `findOpenedPieceOperationsForDailyPriorityEntry` and allowed `IN_PROGRESS` alongside `OPENED` in `validateGridPieceOperations`. Saved pieces stay locked. Note: `piece_operations.status = 'IN_PROGRESS'` is **never set** anywhere in the backend Java code (only read/checked in filters). |

---

## 2. Files Changed
1. `docs/status/s4-close-report.md` (updated with checks 1–8 and code evidence)

---

## 3. Build & Verification
- **Backend started:** `scripts/dev/start-backend.ps1` (running in background)
- **Frontend type-check (`npx tsc -b --noEmit`):** **PASSED** (0 errors)
- **Git status:** clean before updating this report (uncommitted report update only)
- **Live browser verification:** **NOT DONE** in this session (marked `code only` above).

---

## 4. Click-by-Click Test Steps
1. Open **My Work → Operation** (`?entryId=<id>` with 2 pieces): confirm there is no batch **Submit** button, only **Save Draft** and per-piece **Save**.
2. Try clicking **Save** on a piece with a blank field or unchosen Yes/No: confirm it blocks Save with a message listing the blank field(s).
3. Enter an out-of-tolerance numeric value: confirm an amber `Warning: outside tolerance` message appears, and **Save** is still allowed.
4. Save 1 of the 2 pieces → reload the page: confirm **both** pieces appear, the saved piece is **locked** (`Saved — Cannot be edited`) with its saved values visible, and the second piece remains editable.
5. Check the drawings panel beside the fields: confirm all drawing revisions appear with the newest marked **Latest**.
6. Open **Job Board**, expand the SC: confirm the operation shows `1 completed out of 2`.
7. Return to **My Work**: confirm the entry still appears (with 1 remaining piece).
8. Check **Daily Priorities** on a later date (if an older entry exists): confirm the `Carried from <date>` badge appears.
9. Save the second piece → return to **My Work**: confirm the entry no longer appears, and **Job Board** shows `2 completed out of 2`.
