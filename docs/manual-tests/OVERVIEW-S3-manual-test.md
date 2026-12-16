# Overview S3: Application Dashboard — Manual Test Plan

## 1. Access Control (`DASHBOARD_APP_VIEW`)
1. Sign in as **ADMIN**, **PM**, or **MANAGEMENT** and open `/`.
   - **Expected:** Full Production Dashboard loads with live counts, Act Today block, 8 cards, SC Live Progress, and Pipeline.
2. Sign in as **OPERATOR** (with `DASHBOARD_APP_VIEW` OFF) and open `/`.
   - **Expected:** Sees only `"Your personal dashboard is coming soon."`; no `/api/v1/dashboard/app` network call is made.
3. As **ADMIN**, open **Users**, grant `ALLOW` on `DASHBOARD_APP_VIEW` to that Operator, log in again as the Operator.
   - **Expected:** Production Dashboard now appears.

## 2. Drill-Down & Auto-Refresh
1. Click **Overdue Jobs** (or any card) → right-side drawer opens with paged rows; clicking an SC number opens `/orders/size-cards/details?scId=...`.
2. Verify **Waiting Hall** stage labels use `<OperationName>-I` (e.g., `Milling-I`).
3. Leave the tab open for 60 seconds → auto-refreshes. Switch to another tab for >60 seconds and return → refreshes immediately.
4. Stop the backend and click **Refresh** → old numbers remain visible with `"Could not refresh: ..."` notice.
