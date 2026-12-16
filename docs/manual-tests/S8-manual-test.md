# Stage 8 (S8) Manual Test Checklist: Scheduling, Forecast & Capacity

## 1. Role Checks

- **PM**: Log in as `PM` -> Click **Schedule & Forecast** (`/planning/schedule`) -> Page loads with Schedule, SC Forecast, and Capacity panels.
- **ADMIN**: Log in as `ADMIN` -> Open `/planning/schedule` -> Page loads.
- **MANAGEMENT**: Log in as `MANAGEMENT` -> Open `/planning/schedule` -> Page loads (view-only).
- **403 Check (Role without `PLANNING_VIEW`)**: Log in as `DESIGNER` (or call `GET /api/v1/planning/schedule` as `DESIGNER`) -> Returns `403 Forbidden`.

## 2. Scheduling View vs Swagger

1. In Waiting Hall (`/execution/waiting-queue`), schedule 2 pieces to an operator + machine.
2. Open `/planning/schedule` and select today's date.
3. Call `GET /api/v1/planning/schedule?date=YYYY-MM-DD` in Swagger.
4. **Expected**: Operator name, machine name, operation name, and `pieceCount` on the UI match the Swagger JSON response.

## 3. Forecast for a Known SC

1. Pick an active SC with `N = 100` remaining operations (`PENDING`/`WAITING`/`READY`/`OPENED`) and set **Daily Capacity** to `50`.
2. **Expected**: `estimatedDays = ceil(100 / 50) = 2` and `forecastCompletionDate = today + 2 days`.

## 4. Capacity (Under / At / Over — Warn Only)

1. **Under capacity** (`49 / 50`): Normal row, no warning.
2. **At capacity** (`50 / 50`): Normal row, no warning.
3. **Over capacity** (`51 / 50`): Row highlighted with `(OVER CAPACITY)` warning; scheduling in Waiting Hall (`/execution/waiting-queue`) is **not** blocked.

## 5. Regression

- Schedule, unschedule (reason >= 10 chars), and reassign (reason >= 10 chars) from `/execution/waiting-queue` still work.
- Blind QC grid (`/quality/qc-queue/operation`) still hides operator values.
