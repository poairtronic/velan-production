# Overview S1: Data Foundation — Manual Test Plan

## 1. Operations Page — Target Days (Admin vs. PM / Designer)

1. Sign in as **ADMIN** and navigate to **Engineering & Design → Operations**.
2. Verify the **Target days** column is visible on the Operations table.
3. Click **Edit Target Days** on one operation, enter `5`, and save.
   - **Expected:** Row updates to show `5`, and `GET /api/v1/operations/{id}` returns `"targetDays": 5`.
4. Select 3 operations using the row checkboxes, enter `3` in the bulk target-days input, and click **Apply**.
   - **Expected:** All 3 rows update to `3`.
5. Clear target days on one operation (leave input empty and save).
   - **Expected:** Row shows `—` (null) and `"targetDays": null`.
6. Enter `0` or `366` and save.
   - **Expected:** Rejected with validation error (`400 Bad Request`: `targetDays must be between 1 and 365, or null to clear`).
7. Sign in as **PM** or **DESIGNER**, open Operations.
   - **Expected:** No target-days edit controls are shown; calling `PATCH /api/v1/operations/{id}/target-days` returns `403 Forbidden`.

## 2. Roles & Access Matrix — `DASHBOARD_APP_VIEW`

1. Sign in as **ADMIN** and navigate to **System & Admin → Roles & Access Matrix**.
2. Locate `DASHBOARD_APP_VIEW` under Reports & Dashboard.
   - **Expected:** Seeded **ON** for `ADMIN`, `PM`, and `MANAGEMENT`, and **OFF** for `OPERATOR`, `QC`, `DESIGNER`. `ADMIN` is always ON and not editable.
3. Toggle `DASHBOARD_APP_VIEW` for a non-Admin role (e.g. `DESIGNER`) and refresh the page.
   - **Expected:** The toggled state persists after refresh.

## 3. Users — Per-User Permission Overrides

1. Sign in as **ADMIN** and navigate to **System & Admin → Users**.
2. Select an **OPERATOR** user, add an **ALLOW** override for `DASHBOARD_APP_VIEW`, and save.
3. Select a **PM** user, add a **DENY** override for `DASHBOARD_APP_VIEW`, and save.
   - **Expected:** Both overrides are visible and persisted; **ADMIN** user overrides are not editable for `DASHBOARD_APP_VIEW`.

## 4. Waiting-Room & Scheduled Timestamps (Swagger)

1. Start production on a fresh piece and pass its first operation at QC so the next operation enters `WAITING`.
2. Open Swagger UI and call `GET /api/v1/pm/waiting-queue`.
   - **Expected:** `waitingRoomEnteredAt` is populated for the next operation; `scheduledAt` is `null`. *(Note: pieces already in `WAITING` before `V064` show `waitingRoomEnteredAt: null` by design.)*
3. Call `POST /api/v1/pm/waiting-queue/schedule` for that piece operation, then re-run `GET /api/v1/pm/waiting-queue` (or inspect DB/board).
   - **Expected:** `scheduledAt`, `scheduledOperatorId`, and `scheduledMachineId` are populated.
4. Reassign the piece operation to another operator.
   - **Expected:** `scheduledAt` updates to the new timestamp.
5. Unschedule the piece operation.
   - **Expected:** `scheduledAt` is cleared (`null`).
