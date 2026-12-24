# S-Phase Status Report (Read-Only)

**Generated:** 2026-12-24  
**Scope:** `e390fbb` to working tree (read-only; no code, data, migration, or commit changes).

---

## 1. Git Status
- **Branch:** `main`
- **HEAD:** `e390fbb` (`origin/main`) — `fix(execution): close S3 waiting hall, remove/reassign, my work, and job board`
- **Pushed:** Yes — `main` is synced with `origin/main`. **0 new commits** since `e390fbb`.
- **Uncommitted modified files (21 files, +1010 / -267):**
  - Backend (14):
    - `backend/src/main/java/com/velan/production/execution/api/OperatorGridResponse.java`
    - `backend/src/main/java/com/velan/production/execution/internal/application/OperatorExecutionService.java`
    - `backend/src/main/java/com/velan/production/execution/internal/application/WaitingQueueService.java`
    - `backend/src/main/java/com/velan/production/execution/internal/domain/OperatorExecutionRepository.java`
    - `backend/src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperatorExecutionRepository.java`
    - `backend/src/main/java/com/velan/production/execution/internal/infrastructure/JdbcWorklistRepository.java`
    - `backend/src/main/java/com/velan/production/order/internal/application/DynamicValuesExcelParser.java`
    - `backend/src/main/java/com/velan/production/order/internal/application/DynamicValuesExcelTemplate.java`
    - `backend/src/main/java/com/velan/production/order/internal/application/DynamicValuesImportCommitService.java`
    - `backend/src/main/java/com/velan/production/order/internal/application/DynamicValuesImportPreviewService.java`
    - `backend/src/main/java/com/velan/production/order/internal/application/ImportBatchRepository.java`
    - `backend/src/main/java/com/velan/production/order/internal/infrastructure/JdbcImportBatchRepository.java`
    - `backend/src/main/java/com/velan/production/order/internal/infrastructure/JdbcOrderRepository.java`
    - `backend/src/test/java/com/velan/production/execution/internal/application/OperatorGridTests.java`
  - Frontend (7):
    - `frontend/src/features/engineering/DesignInputsPage.tsx`
    - `frontend/src/features/engineering/OperationsPage.tsx`
    - `frontend/src/features/execution/DailyPrioritiesPage.tsx`
    - `frontend/src/features/execution/JobBoardPage.tsx`
    - `frontend/src/features/execution/MyWorkOperationPage.tsx`
    - `frontend/src/features/execution/WaitingQueuePage.tsx`
    - `frontend/src/lib/api/types/execution.ts`
- **New migrations since `e390fbb`:** None (latest schema version observed in backend startup log: `085`).

---

## 2. Changes Since `e390fbb` (All Uncommitted)

### A. Tolerance / Dynamic Values Import — Preview Lock Validation & Lock Reasons
- **What it does now:** `DynamicValuesImportPreviewService` validates whether a product already has `pieces`, started `piece_operations` (`status <> 'PENDING'`), `operator_values`, or `measurement_values`. Locked products fail during **Preview** with the exact blocking reason(s), and `DesignInputsPage` renders commit errors inside the modal.
- **How it worked before:** Only `Commit` checked `findScProductIdsWithPiecesOrStartedOperations`, so Preview falsely showed `Valid` and Commit failed with `422`. Errors rendered behind the modal backdrop.
- **Files:**
  - `ImportBatchRepository.java` (line 305+): added `default findProductionLockReasons(...)`
  - `JdbcImportBatchRepository.java` (line 354+): implemented `findProductionLockReasons(...)` returning exact matched conditions (`pieces exist`, `operations started`, `operator values recorded`, `measurement values recorded`)
  - `DynamicValuesImportPreviewService.java` (line 128+): calls `findProductionLockReasons` during preview
  - `DynamicValuesImportCommitService.java`: includes lock reason in `422` message
  - `DesignInputsPage.tsx` (line 867+): renders `actionError` banner inside the upload modal
- **Rule change:** Strict lock rule preserved (**user approved**). No filename-vs-SC check (**user approved**).
- **Commit / Migration / Endpoint:** Uncommitted; no migration; `POST /api/v1/dynamic-values/import/preview` and `POST /api/v1/dynamic-values/import/commit`.
- **Verification:** Live screenshot on SC `2671` (`APG DIA 13H6+0.011`) showed `Valid Products: 0 • Failed Products: 1` with `(pieces exist, operations started)` and disabled Commit button. Unit test `ToleranceImportNoSkipTests`: 1/1 passed.

### B. Operator Entry Screen (`MyWorkOperationPage`) & Job Board Progress
- **What it does now:**
  - Per-piece cards labeled `<Product Name> — 1st Qty`, `2nd Qty`, etc. (with serial number below).
  - Removed `Completed / Not completed` radio toggle; added per-piece **Save** button with confirmation modal (*"Once saved, `<serial>` cannot be edited. Continue?"*), locking the card with `⚠ Saved — Cannot be edited` badge.
  - Larger single-column full-width layout with separate **Dynamic Values (Tolerance)** (`Min | Max | Target`) and **Static Values (Parameters)** sections, displaying `description` when returned by API.
  - Fixed numeric casting on Dynamic Values input (`Number(raw)`) to prevent `400 Parameter SAMPLE expects NUMERIC value`.
  - `JobBoardPage` displays `{completedPieces} completed out of {totalPieces}` per operation row.
- **How it worked before:** 2-column compact inputs; `Completed / Not completed` radio per piece; no per-piece Save/Lock button; dynamic input sent string instead of number; Job Board did not show `X completed out of Y`.
- **Files:**
  - `frontend/src/features/execution/MyWorkOperationPage.tsx`
  - `frontend/src/features/execution/JobBoardPage.tsx`
- **Rule change:** Per-piece Save & Lock replaces radio toggle (**user approved**).
- **Commit / Migration / Endpoint:** Uncommitted; no migration; reuses existing `PUT /api/v1/piece-operations/...` and `POST` submit endpoints.
- **Verification:** Live screenshot confirmed new layout, qty labels, and `Min: 11 | Max: 15 | Target: 13`. `npx tsc -b` passed (0 errors).

### C. Waiting Hall — Sequential Gating, RM Gating, FIFO Queue, Qty Label, Multi-Select Filters
- **What it does now:**
  - SQL `WHERE` adds `sh.status = 'ACTIVE'` and `NOT EXISTS (... s_prev.step_order < s.step_order AND po_prev.status <> 'COMPLETED')` so only the next uncompleted operation per piece appears (and Step 1 only once SC is `ACTIVE`).
  - FIFO ordering via `MAX(COALESCE(last_prev_completed_at, sh.created_at)) ASC, sh.sc_number ASC, pr.name ASC, o.name ASC`.
  - Table shows `<Product Name> (<quantity> Qty)`.
  - Filter bar has **Operation Family** and **Operation** multi-select dropdowns with checkboxes + internal search bar, plus one combined search bar (`Product Name, SC No, or PO No`).
- **How it worked before:** All unassigned `WAITING/READY/PENDING` steps appeared at once (alphabetical order); 5 separate filter inputs; no Qty label next to product name.
- **Files:**
  - `backend/src/main/java/com/velan/production/execution/internal/application/WaitingQueueService.java` (lines 75–90, 130–138)
  - `frontend/src/features/execution/WaitingQueuePage.tsx`
- **Rule change:** Sequential gating, RM/ACTIVE gating, FIFO ordering (**user approved**).
- **Commit / Migration / Endpoint:** Uncommitted; no migration; `GET /api/v1/pm/waiting-queue`.
- **Verification:** Live screenshot confirmed line count dropped from `479` to `309` with `0/12`, `0/9`, `0/3` showing only the first operation (`OP10_TURNING*`) and zero `500` errors.

### D. Other Uncommitted Files (Not Modified in This Session)
- `OperatorGridResponse.java`, `OperatorExecutionService.java`, `OperatorExecutionRepository.java`, `JdbcOperatorExecutionRepository.java`, `JdbcWorklistRepository.java`, `DynamicValuesExcelParser.java`, `DynamicValuesExcelTemplate.java`, `JdbcOrderRepository.java`, `OperatorGridTests.java`, `OperationsPage.tsx`, `DailyPrioritiesPage.tsx`, `execution.ts` — modified locally before/outside the changes above; not re-audited line-by-line in this read-only pass.

---

## 3. Work Not Belonging to Any S Phase
- Unrelated browser extension console error (`content-all.js:552 TypeError: e.forEach is not a function`) — not app code.
- `RM GET /api/delivery-challans` and `RM GET /api/ecr-issues` HTTP `401` warnings in backend log (local RM auth token issue).

---

## 4. S1–S7 Status Table

| Phase | Scope | Status | Evidence |
| :--- | :--- | :--- | :--- |
| **S1** | Manual intake, template save, tolerance upload, diagram preview, one Save per SC | **PARTIAL** | Tolerance preview lock check verified live on SC `2671` (`422`→preview failure with reason). Earlier drawing upload `422` (`DesignInputsPage.tsx:397`) not fixed/re-tested. |
| **S2** | RM integration: sync, issue status, auto-release, auto-import, flags, dates | **NOT VERIFIED** | Backend log shows `RM returned HTTP 401` on scheduled polling (`delivery-challans`, `ecr-issues`). No live sync run verified. |
| **S3** | Menu/URLs by role, Job Board, My Work, real piece linking, Waiting Hall unassigned only, reassign/remove | **PARTIAL** | Waiting Hall verified live (`309` lines, sequential next-step only, FIFO, multi-select filters). Job Board shows `Work for you` and `X completed out of Y`. Reassign/remove not re-tested live. |
| **S4** | Operator entry: header, diagram beside fields, checklist/static/dynamic fields, Save Draft, blank blocks submit, per-piece Save/Lock, carry-forward, entry scoping | **PARTIAL** | Header, diagram beside fields, larger single-column Dynamic/Static layout, qty labels, numeric fix verified via live screenshot + `tsc -b`. Full Save→Lock→Reload and carry-forward badge not re-verified live. |
| **S5** | QC pass/fail with mandatory description | **NOT VERIFIED** | Not tested live or via SQL in this pass. |
| **S6** | Attention: extra op, return to earlier, reject & remake, accept as is | **NOT VERIFIED** | Not tested live or via SQL in this pass. |
| **S7** | Hide unwanted pages, cleanup, one full SC run | **NOT DONE** | Full end-to-end SC run pending; working tree has 21 uncommitted files. |

---

## 5. Specific Checks Requested
1. **`getGrid`, `save`, `submit` scoped to `daily_priority_entry_id = this entry`:**
   - `JdbcOperatorExecutionRepository.java:411` explicitly uses `WHERE po.daily_priority_entry_id = ?`. Lines 507/531 read `po.daily_priority_entry_id`.
2. **`sc_product_step_parameters` row count & SC `2670` rows:**
   - **NOT VERIFIED** (no read-only SQL client invoked in this turn).
3. **SC `2670` tolerance import:**
   - **NOT VERIFIED** in this pass (only SC `2671` was tested live).
4. **SC `2670` operator page drawings & fields:**
   - **NOT VERIFIED** in this pass (live screenshot was SC `2660` / `OP10_TURNING`).
5. **Waiting Hall lists all operations vs. only the next one:**
   - **Fixed & verified live:** Only the **next uncompleted operation** in sequence (`step_order`) is returned for `ACTIVE` SCs. Count dropped from `479` lines to `309` lines.

---

## 6. Known Bugs, Open Decisions & Manual Tests Needed
- **Known issues:**
  - `POST /api/v1/size-cards/{scId}/drawings` returned `422` in an earlier screenshot (deferred by user).
  - Scheduled RM sync logs `HTTP 401` (`RmHttpClient`) in local env.
  - All 21 modified files are currently **uncommitted**.
- **Open decisions:**
  - Whether to commit the current working tree changes once manual testing passes.
  - Whether to investigate/fix the drawing upload `422` and local RM `401`.
- **Manual tests to run:**
  1. On `http://localhost:5173/execution/my-work/operation` — enter numeric values for **1st Qty**, click **Save** → confirm → verify card locks with warning banner and **2nd Qty** remains editable.
  2. Refresh `http://localhost:5173/execution/job-board` — confirm `1 completed out of 2` appears.
  3. On `http://localhost:5173/execution/waiting-queue` — test multi-select checkboxes + search inside both dropdowns, and complete an operation through QC to confirm the next step enters at the **end** (FIFO).
  4. Complete S5 (QC pass/fail) and S6 (Attention flows) on a single test SC end-to-end.
