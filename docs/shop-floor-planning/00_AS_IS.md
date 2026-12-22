# 4. Shop Floor & Planning — AS-IS Audit

**Audit Date:** 2026-12-22  
**Scope:** Read-only audit of the 5 pages in "4. Shop Floor & Planning" starting from `frontend/src/app/App.tsx` -> `frontend/src/routes/AppRoutes.tsx`.

---

## 1. Page-by-Page Audit

### 1.1 `/execution/waiting-queue` — Waiting Queue & Scheduling
- **Frontend Route:** `frontend/src/routes/AppRoutes.tsx:121` -> `WaitingQueuePage` (`frontend/src/features/execution/WaitingQueuePage.tsx:1-232`)
- **API Client (`frontend/src/lib/api/types/execution.ts`):**
  - `executionApi.listWaitingQueue` (`:70`) -> `GET /api/v1/pm/waiting-queue`
  - `executionApi.scheduleToPending` (`:79`) -> `POST /api/v1/pm/waiting-queue/schedule`
  - `executionApi.unschedule` (`:85-86`) -> `POST /api/v1/pm/waiting-queue/unschedule`
  - `executionApi.reassign` (`:91-92`) -> `POST /api/v1/pm/waiting-queue/reassign`
- **UI Elements (Buttons, Filters, Fields, Columns):**
  - Filters: `sectionId` (`WaitingQueuePage.tsx:125-130`), `operationId` (`:131-136`), `productId` (`:137-142`) — raw UUID text inputs (`WORKING` as UUID filters, `BROKEN` UX vs human-readable names/SC/PO).
  - Button `Apply Filters` (`:143-148`) — `WORKING`, calls `loadQueue()`.
  - Button `Refresh` (`:112-117`) — `WORKING`, calls `loadQueue()`.
  - Scheduling inputs: `operatorId` (`:152-157`), `machineId` (`:158-163`), `reason` (`:164-169`) — raw UUID text inputs.
  - Action buttons: `Schedule ({selectedIds.length})` (`:171-176`), `Reassign` (`:177-182`), `Unschedule` (`:183-188`) — `WORKING` (require UUIDs; no vendor routing UI on this page).
  - Table columns (`:199-227`): Checkbox (`Select`), `Serial` (`item.serialNumber`), `Product` (`item.productName`), `Operation` (`item.operationName`), `Status` (`item.status`), `Route` (`item.effectiveRoute`).
- **Backend:**
  - `WaitingQueueController` (`backend/src/main/java/com/velan/production/execution/api/`): `NOT VERIFIED` (exact filename truncated in search output).

---

### 1.2 `/planning/priorities` — Daily Priorities
- **Frontend Route:** `frontend/src/routes/AppRoutes.tsx:123` -> `DailyPrioritiesPage` (`frontend/src/features/execution/DailyPrioritiesPage.tsx:1-166`)
- **API Client (`frontend/src/lib/api/types/execution.ts`):**
  - `executionApi.listDailyPriorities` (`:104`) -> `GET /api/v1/daily-priority?priorityDate=...&operatorId=...`
  - `executionApi.removeDailyPriority` (`:116`) -> `POST /api/v1/daily-priority/entries/{entryId}/remove`
  - `executionApi.reassignDailyPriority` (`:122-123`) -> `POST /api/v1/daily-priority/entries/{entryId}/reassign`
- **UI Elements:**
  - Filter `priorityDate` (`DailyPrioritiesPage.tsx:82-87`) — `WORKING`, triggers `useEffect` reload.
  - Filter `operatorId` (`:88-93`) — raw UUID input (`WORKING` on `Refresh`, does not auto-trigger `useEffect`).
  - Field `newOperatorId` (`:94-99`) — raw UUID input for reassign.
  - Field `reason` (`:100-105`) — text input (`>= 10 chars` required for remove/reassign).
  - Button `Refresh` (`:70-75`) — `WORKING`.
  - Table columns (`:119-160`): `Rank` (`P{priorityRank}`), `Operator` (`operatorName || operatorId` + `Inactive` badge), `Product` (`productName || scProductId`), `Operation` (`operationName || operationId`), `Target` (`completedQuantity / targetQuantity`), `Status`, `Actions` (`Reassign`, `Remove`).
- **Backend:**
  - `DailyPriorityController` (`backend/src/main/java/com/velan/production/execution/api/DailyPriorityController.java:30-115`):
    - `GET /api/v1/daily-priority` (`:104`)
    - `POST /api/v1/daily-priority/entries` (`:42`)
    - `PUT /api/v1/daily-priority/reorder` (`:54`)
    - `POST /api/v1/daily-priority/entries/{entryId}/remove` (`:63`)
    - `POST /api/v1/daily-priority/entries/{entryId}/reassign` (`:73`)
    - `POST /api/v1/daily-priority/reassign-from-inactive` (`:83`)
    - `POST /api/v1/daily-priority/copy` (`:92`)
    - `GET /api/v1/daily-priority/candidates` (`:115`)
  - Repository: `JdbcDailyPriorityRepository.java` (reads/writes `daily_priority_entries`).

---

### 1.3 `/execution/pm-board` — PM Section Board
- **Frontend Route:** `frontend/src/routes/AppRoutes.tsx:124` -> `PmSectionBoardPage` (`frontend/src/features/execution/PmSectionBoardPage.tsx:1-121`)
  - Also links to `/execution/pm-board/controls` (`PmOpControlsPage`, `AppRoutes.tsx:125`) and `/execution/waiting-queue` (`PmSectionBoardPage.tsx:41-51`).
- **API Client (`frontend/src/lib/api/types/execution.ts`):**
  - `executionApi.getSectionBoard(date)` (`:135`) -> `GET /api/v1/worklists/board?date=...`
  - `executionApi.getBoardPieces({ date, page: 0, size: 25 })` (`:143`) -> `GET /api/v1/worklists/board/pieces?date=...&page=0&size=25`
- **UI Elements:**
  - Date input (`PmSectionBoardPage.tsx:58-63`) — `BROKEN` (triggers `loadBoard()` which fails with `"An unexpected error occurred"`).
  - `Refresh` button (`:64-69`) — `BROKEN` (same).
  - `Operation Controls` link (`:39-44`), `Waiting Hall` link (`:45-50`) — `WORKING`.
  - Summary cards (`:76-89`): `sectionName`, `operationName`, `Waiting`, `Ready`, `In Progress`, `QC`.
  - Pieces table (`:92-117`): `Serial`, `Product`, `Operation`, `Status`, `Operator`.
- **Backend:**
  - `WorklistController.sectionBoard` (`WorklistController.java:68-77`) & `boardPieces` (`:79-91`), `@PreAuthorize("@permissions.has('PLANNING_MANAGE') or @permissions.has('PLANNING_VIEW')")`.
  - `WorklistService.boardPieces` (`WorklistService.java:155-177`).
  - `JdbcWorklistRepository.findBoardStepSummaries` (`JdbcWorklistRepository.java:416-492`) & `findBoardPieces` (`:537-610`).
  - **SQL Tables Read:** `sc_product_template_steps`, `sc_headers`, `piece_operations`, `pieces`, `daily_priority_entries`, `users`, `sc_products`, `products`, `operations`, `sections`.

---

### 1.4 `/planning/schedule` — Schedule & Forecast
- **Frontend Route:** `frontend/src/routes/AppRoutes.tsx:145` -> `ScheduleForecastPage` (`frontend/src/features/execution/ScheduleForecastPage.tsx:1-416`)
- **API Client:**
  - `executionApi.getPlanningSchedule(date)` (`execution.ts:313`) -> `GET /api/v1/planning/schedule`
  - `executionApi.getPlanningForecast(dailyCap)` (`execution.ts:318`) -> `GET /api/v1/planning/forecast`
  - `executionApi.getPlanningCapacity(date, dailyCap)` (`execution.ts:323`) -> `GET /api/v1/planning/capacity`
  - `getDelaySummary`, `getDelayedScs`, `getDelayedOperations` (`frontend/src/lib/api/planning.ts`) -> `/api/v1/planning/delays/*`
- **UI Elements:**
  - Permission gate: `ADMIN` or `PLANNING_VIEW` (`ScheduleForecastPage.tsx:37-39`).
  - Tabs: `schedule`, `delayed`, `forecast`, `capacity` (`:144-155`).
  - `Refresh` button (`:133-135`), `Go to Waiting Hall` link (`:136-138`).
  - `loadAll()` (`:68-95`) calls all 5 endpoints in `Promise.all` — `BROKEN` because `PlanningScheduleService` fails with 500 `"An unexpected error occurred"`.
- **Backend:**
  - `PlanningScheduleController` (`PlanningScheduleController.java:19-63`), `@PreAuthorize("@permissions.has('PLANNING_VIEW')")`.
  - `PlanningScheduleService` (`PlanningScheduleService.java:1-171`).
  - `DelayController` (`DelayController.java`).

---

### 1.5 `/execution/my-work` — My Work (and Operator / QC Screens)
- **Frontend Route:** `frontend/src/routes/AppRoutes.tsx:128` -> `MyWorkPage` (`frontend/src/features/execution/MyWorkPage.tsx:1-101`)
  - Opens `/execution/my-work/operation?entryId=...` (`AppRoutes.tsx:129`) -> `MyWorkOperationPage` (`frontend/src/features/execution/MyWorkOperationPage.tsx:1-147`).
- **API Client (`frontend/src/lib/api/types/execution.ts`):**
  - `executionApi.getOperatorWorklist` (`:186`) -> `GET /api/v1/worklists/operator`
  - `executionApi.getOperatorGrid` (`:234`) -> `GET /api/v1/piece-operations/grid?entryId=...`
  - `executionApi.saveOperatorGrid` (`:270`) -> `POST /api/v1/piece-operations/grid/...`
  - `executionApi.submitOperatorOperations` (`:301`) -> `POST /api/v1/piece-operations/submit`
- **UI Elements:**
  - `MyWorkPage`: `date` input, `Refresh` button, table (`Priority`, `SC`, `Product`, `Operation`, `Ready / Opened`, `PM Note`, `Action` -> `Open Job` button). `BROKEN` for SA (returns `"operatorId is required"`).
  - `MyWorkOperationPage`: `Save Draft`, `Submit to QC`, measurement grid (`Serial`, `Status`, dynamic/static parameter columns).
- **Backend:**
  - `WorklistController.operatorWorklist` (`WorklistController.java:31-42`) -> `WorklistService.operatorWorklist` (`WorklistService.java:40-72`).
  - `OperatorExecutionController` (`OperatorExecutionController.java:24-95`): `/open`, `/grid`, `/grid/apply-to-all`, `/review`, `/submit`.

---

## 2. Piece Operation Status Flow
1. `WAITING` — Piece operation is ready in the Waiting Hall (previous step completed or initial step released).
2. `READY` — Scheduled by PM from Waiting Queue (`scheduleToPending`) into `daily_priority_entries` (`ACTIVE`).
3. `OPENED` — Operator opens the job/pieces in `MyWorkOperationPage` (`/api/v1/piece-operations/open`).
4. `QC_PENDING` — Operator submits operations (`/api/v1/piece-operations/submit`).
5. `QC_IN_PROGRESS` / `COMPLETED` / `REWORK` — QC inspects via `/api/v1/worklists/qc` (`WorklistController.java:44-66`).

---

## 3. Root Causes of the 3 Reported Errors

1. **PM Section Board (`"An unexpected error occurred"`):**
   - **Location:** `JdbcWorklistRepository.findBoardStepSummaries` (`backend/src/main/java/com/velan/production/execution/internal/infrastructure/JdbcWorklistRepository.java:481`)
   - **Cause:** The outer `WHERE` clause has `AND COALESCE(po.route_type, op.kind) = 'IN_HOUSE'`, but `po` (`piece_operations`) is only aliased inside the `step_ops` CTE (`:429`), not in the outer `FROM`/`JOIN` (`:468-476`). PostgreSQL throws `PSQLException: ERROR: missing FROM-clause entry for table "po"`.
   - **Live Stack Trace:** `NOT VERIFIED` (backend on port 8080 returned `401 ERR_UNAUTHORIZED` without auth token).

2. **Schedule & Forecast (`"An unexpected error occurred"`):**
   - **Location:** `PlanningScheduleService` (`backend/src/main/java/com/velan/production/execution/internal/application/PlanningScheduleService.java:42, 75`)
   - **Cause:** `getScheduleView` queries `u.full_name` (actual column in `users` is `name`, per `JdbcWorklistRepository.java:559`) and `po.scheduled_operator_id` / `po.scheduled_machine_id` / `po.scheduled_at`. `getForecast` queries `sp.product_name` (actual table `sc_products` joins `products p` for `p.name`, per `JdbcWorklistRepository.java:554`). PostgreSQL throws `PSQLException: ERROR: column ... does not exist`.
   - **Live Stack Trace:** `NOT VERIFIED` (same 401 without auth token).

3. **My Work (`"operatorId is required"` when logged in as SA):**
   - **Location:** `WorklistController.operatorWorklist` (`WorklistController.java:40`) -> `WorklistService.operatorWorklist` (`WorklistService.java:51-58`)
   - **Cause:** `MyWorkPage.tsx:26` calls `executionApi.getOperatorWorklist({ date, page: 0, size: 50 })` without `operatorId`. When logged in as SA, `canManage` (`PLANNING_MANAGE`) is `true`, so `WorklistService:51` (`if (!canManage && hasRole(actor, "OPERATOR"))`) is skipped and execution hits `else if (effectiveOperatorId == null) { throw new ValidationException("operatorId is required"); }` (`:57`).

---

## 4. Gap Table Against New Requirements

| Req | Requirement Summary | Status | Changes Needed (Frontend / Backend / API / DB) |
| :--- | :--- | :--- | :--- |
| **A** | Waiting Queue: in-house SCs with completed ops & next op; filters (op family, op, product, SC#, PO#, no UUIDs); multi-select -> popup preview -> In-house (operator/QC by name, append after existing) or Vendor (vendors master dropdown, show op + vendor) | **PARTIAL** | **FE:** Replace UUID inputs with dropdowns/search (op family, op, product, SC#, PO#); add multi-select preview modal with In-house/Vendor toggle, vendor dropdown, user-by-name picker. **BE/API:** Extend waiting-queue query & schedule endpoint to support vendor routing & append-to-end priority ordering. **DB:** `NOT VERIFIED` if vendor DC link is created here. |
| **B** | Daily Priorities: select a user by name, see their pending ordered list | **PARTIAL** | **FE:** Replace `Filter Operator UUID` input with user-by-name dropdown/autocomplete. **BE/API:** `GET /api/v1/daily-priority` already supports `operatorId`; add user lookup if not present. |
| **C** | PM Section Board: assigned, completed and incomplete work, date range, per user | **BROKEN / PARTIAL** | **BE:** Fix `po.route_type` SQL bug in `JdbcWorklistRepository.java:481`; add date range (`fromDate`, `toDate`), user filter, and completed/incomplete counts. **FE:** Add date range & per-user filters and columns. |
| **D** | Schedule & Forecast: count of products scheduled per day over a date range | **BROKEN / PARTIAL** | **BE:** Fix `PlanningScheduleService.java` SQL column mismatches (`u.name`, `p.name`, etc.); add date-range aggregation of scheduled product counts per day. **FE:** Add date range picker & daily product count view. |
| **E** | My Work: operator/QC sees only their own priority list; click a line -> product page with drawing and details -> enter values | **PARTIAL** | **BE:** Fix `WorklistService.operatorWorklist` so SA/QC/Operator can view own worklist (or support QC worklist unified in My Work). **FE:** Clicking a line should open product page with drawing + details + value entry (currently opens `MyWorkOperationPage` grid without drawing/product details). |
