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
5. Verify **Schedule & Forecast → Delayed** tab open delayed count matches **Overdue Jobs** on the dashboard.

## 3. Dev-DB SQL Cross-Checks (IST)
```sql
-- Act Today: Overdue Jobs
SELECT COUNT(*) FROM piece_operations po
JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
JOIN operations o ON o.id = s.operation_id
WHERE po.status IN ('WAITING','READY','OPENED')
  AND po.waiting_room_entered_at IS NOT NULL
  AND (DATE(po.waiting_room_entered_at AT TIME ZONE 'Asia/Kolkata') + COALESCE(o.target_days, 1)) < DATE(NOW() AT TIME ZONE 'Asia/Kolkata');

-- Act Today: Waiting for Material & Card: Waiting for Material (pcs)
SELECT COUNT(*) FROM pieces WHERE status = 'WAITING_FOR_RM';

-- Act Today: Quarantined Pieces
SELECT COUNT(*) FROM pieces WHERE status = 'QUARANTINED';

-- Act Today: Overdue Vendor DCs (default 7 days)
SELECT COUNT(*) FROM vendor_dc_trackers
WHERE status IN ('NOT_RECEIVED','PARTIAL')
  AND (DATE(NOW() AT TIME ZONE 'Asia/Kolkata') - DATE(created_at AT TIME ZONE 'Asia/Kolkata')) > 7;

-- Card: Active SCs
SELECT COUNT(*) FROM sc_headers WHERE status = 'ACTIVE';

-- Card: Waiting Hall (pcs)
SELECT COUNT(*) FROM piece_operations WHERE status = 'WAITING';

-- Card: Sched -> Submit (7d) avg hours
SELECT ROUND(AVG(EXTRACT(EPOCH FROM (submitted_at - scheduled_at)) / 3600.0)::numeric, 1)
FROM piece_operations
WHERE scheduled_at IS NOT NULL AND submitted_at IS NOT NULL
  AND submitted_at >= NOW() - INTERVAL '7 days';

-- Card: QC Pass Rate (7d)
SELECT ROUND(100.0 * COUNT(*) FILTER (WHERE result = 'PASS') / NULLIF(COUNT(*), 0), 1)
FROM qc_inspections WHERE inspected_at >= NOW() - INTERVAL '7 days';

-- Card: Vendor DCs Open
SELECT COUNT(*) FROM vendor_dc_trackers WHERE status IN ('NOT_RECEIVED','PARTIAL');

-- Card: Packed Today (SCs)
SELECT COUNT(*) FROM sc_headers
WHERE status = 'PACKED' AND DATE(updated_at AT TIME ZONE 'Asia/Kolkata') = DATE(NOW() AT TIME ZONE 'Asia/Kolkata');

-- Card: Delivered (Today / Total)
SELECT COUNT(*) FILTER (WHERE DATE(updated_at AT TIME ZONE 'Asia/Kolkata') = DATE(NOW() AT TIME ZONE 'Asia/Kolkata')) AS today,
       COUNT(*) AS total
FROM sc_headers WHERE status = 'DELIVERED';
```
