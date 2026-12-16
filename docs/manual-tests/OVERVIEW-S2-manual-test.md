# Overview S2: Delay Engine & Forecast — Manual Test Plan

## 1. Setup Target Days
1. Sign in as **ADMIN** and open **Engineering & Design → Operations**.
2. Set `targetDays = 1` on Operation A and `targetDays = 2` on Operation B. Leave Operation C empty (`-`).

## 2. Aging Test Data (Dev Database Only)
Run in the **dev** database console to age a test piece operation without waiting:
```sql
-- Age waiting_room_entered_at back by 3 days for a named piece operation
UPDATE piece_operations
SET waiting_room_entered_at = NOW() - INTERVAL '3 days'
WHERE id = '<piece_operation_uuid>';

-- Set QC inspection time for "Completed late" test
UPDATE qc_inspections
SET created_at = NOW()
WHERE piece_operation_id = '<piece_operation_uuid>';
```

## 3. Delay Engine Checks (`/api/v1/planning/delays` & Schedule & Forecast)
1. **Within target:** Piece operation entered today with `targetDays = 1` → **not** listed in `/api/v1/planning/delays/scs` or `/operations`.
2. **1 day over & 3 days over:** Aged piece operation (`elapsed = 3`, `targetDays = 2`) → listed under `status=OPEN` with `daysOver = 1`.
3. **Empty `targetDays`:** Operation C (`targetDays = null`) → **not** listed as delayed; counted in `GET /api/v1/planning/delays/summary` (`operationsWithoutTargetDays`).
4. **Assigned-to-operator:** Scheduled piece operation shows `scheduledAt` and `operatorName`.
5. **Completed late:** Pass the aged piece operation at QC → disappears from `status=OPEN`, appears under `status=COMPLETED_LATE`.
6. **SC with 2 delayed operations:** `GET /api/v1/planning/delays/scs` shows `worstOperationName` and `maxDaysOver` of the worst operation.
7. **Vendor-routed operation:** Included with `routeType = 'VENDOR'` when `waiting_room_entered_at` is set.
8. **403 Check:** Role without `PLANNING_VIEW` calling `/api/v1/planning/delays/*` receives `403 Forbidden`.

## 4. Forecast & Regression
1. Call `GET /api/v1/planning/forecast` for an active SC with remaining operations (e.g. target days 2, 3, 1 → 6 days from today).
2. Verify **Schedule** and **Capacity** tabs on `/planning/schedule` continue to work.
