# Role × Permission Matrix Diff (`PermissionCatalog` × 6 Roles)

**Audit Date:** 2026-12-15  
**Sources Compared:**
1. `PermissionCatalog.java` (45 permissions across 14 modules)
2. Database Flyway seeds: `V014` (`seed_roles_and_permissions`), `V019`, `V021`, `V023`, `V024`, `V029`, `V038`, `V039`, `V045`, `V054`, `V055`, `V058`
3. `docs/phase-1/06_Role_Matrix.md` and subsequent confirmed owner decisions (`12.1`, `15`, `16`, `20`, `33`, `34`, `39`, `40`, `42`)

Legend in table:
- `Y` = Granted in DB (`role_permissions`)
- `-` = Not granted by default (denied unless granted via `user_permission_overrides`)
- `PB` = `06_Role_Matrix.md` specifies `"Permission-based"` (Admin override)

---

## 1. Full 45 × 6 Matrix Comparison

| # | Permission | Module | DB Grants (`A / PM / D / O / QC / M`) | `06_Role_Matrix.md` + Owner Decisions | Status |
|---:|---|---|---|---|---|
| 1 | `VIEW_APP_DATA` | `APP_CORE` | `Y / Y / Y / Y / Y / Y` | All 6 scoped (`06_Role_Matrix:12`) | MATCH |
| 2 | `SC_MANUAL_EXCEL_INTAKE` | `SIZE_CARDS` | `Y / Y / Y / - / - / -` | `ADMIN, PM, DESIGNER` (`06_Role_Matrix:17`) | MATCH |
| 3 | `SC_EDIT` | `SIZE_CARDS` | `Y / Y / - / - / - / -` | `ADMIN, PM` (`16-owner-decisions.md`) | MATCH |
| 4 | `SC_START` | `SIZE_CARDS` | `- / Y / - / - / - / -` | `PM` only (`16-owner-decisions.md`) | MATCH |
| 5 | `SC_RM_IMPORT` | `SIZE_CARDS` | `Y / Y / - / - / - / -` | `ADMIN, PM` (`06_Role_Matrix:18`) | MATCH |
| 6 | `SC_STATUS_VIEW` | `SIZE_CARDS` | `Y / Y / Y / Y / Y / Y` | All 6 scoped (`06_Role_Matrix:19`) | MATCH |
| 7 | `TEMPLATE_VIEW` | `ENGINEERING_MASTER` | `Y / Y / Y / Y / Y / Y` | All 6 (`15-owner-decisions.md` Q12 supersedes `06_Role_Matrix:26`) | MATCH |
| 8 | `TEMPLATE_MANAGE` | `ENGINEERING_MASTER` | `Y / Y / - / - / - / -` | `ADMIN, PM` (`15-owner-decisions.md` Q12) | MATCH |
| 9 | `TEMPLATE_DEACTIVATE` | `ENGINEERING_MASTER` | `Y / - / - / - / - / -` | `ADMIN` only (`15-owner-decisions.md` Q12) | MATCH |
| 10 | `FLOW_SELECT` | `ENGINEERING_MASTER` | `- / Y / Y / - / - / -` | `PM, DESIGNER`; Admin `PB` (`06_Role_Matrix:25`, `16-owner-decisions.md`) | MATCH |
| 11 | `MASTER_DATA_VIEW` | `ENGINEERING_MASTER` | `Y / Y / Y / Y / Y / Y` | All 6 (`12.1-owner-decisions.md`) | MATCH |
| 12 | `MASTER_DATA_MANAGE` | `ENGINEERING_MASTER` | `Y / - / - / - / - / -` | `ADMIN` only (`12.1-owner-decisions.md`) | MATCH |
| 13 | `DRAWING_UPLOAD` | `DRAWINGS_TOLERANCE` | `- / - / Y / - / - / -` | `DESIGNER`; Admin `PB` (`06_Role_Matrix:27`, `20-owner-decisions.md` Q20-14) | MATCH |
| 14 | `DRAWING_REVIEW` | `DRAWINGS_TOLERANCE` | `- / Y / - / - / - / -` | `PM` (`06_Role_Matrix:27`) | MATCH |
| 15 | `DRAWING_VIEW` | `DRAWINGS_TOLERANCE` | `Y / Y / Y / Y / Y / Y` | All 6 (`20-owner-decisions.md` Q20-4, Q20-19) | MATCH |
| 16 | `TOLERANCE_VERIFY` | `DRAWINGS_TOLERANCE` | `- / - / Y / - / - / -` | `DESIGNER`; Admin `PB` (`06_Role_Matrix:28`) | MATCH |
| 17 | `TOLERANCE_REVIEW` | `DRAWINGS_TOLERANCE` | `- / Y / - / - / - / -` | `PM` (`06_Role_Matrix:28`) | MATCH |
| 18 | `TOLERANCE_APPROVE` | `DRAWINGS_TOLERANCE` | `- / Y / - / - / - / -` | `PM`; Admin `PB` (`06_Role_Matrix:29`) | MATCH |
| 19 | `PLANNING_MANAGE` | `PLANNING` | `- / Y / - / - / - / -` | `PM`; Admin `PB` (`06_Role_Matrix:23`) | MATCH |
| 20 | `PLANNING_VIEW` | `PLANNING` | `- / - / - / Y / Y / Y` | `OPERATOR, QC, MANAGEMENT`; Admin `PB`; PM has `PLANNING_MANAGE` (`06_Role_Matrix:23`) | AMBIGUOUS (see §3 #1, #3) |
| 21 | `WORK_ASSIGN` | `PLANNING` | `- / Y / - / - / - / -` | `PM`; Admin `PB` (`06_Role_Matrix:24`) | MATCH |
| 22 | `OPERATION_CONTROL` | `PLANNING` | `- / Y / - / - / - / -` | `PM` (`ADMIN` via override) (`33-owner-decisions.md` Q33-6; fixed in `V045`) | MATCH |
| 23 | `OPERATION_CONTROL_MANAGE` | `PLANNING` | `- / Y / - / - / - / -` | `PM` (`V054`) | AMBIGUOUS (see §3 #2) |
| 24 | `OPERATOR_MEASUREMENTS_WRITE` | `EXECUTION` | `- / - / - / Y / - / -` | `OPERATOR` only (`06_Role_Matrix:30`) | MATCH |
| 25 | `QC_MEASUREMENTS_WRITE` | `QUALITY` | `- / - / - / - / Y / -` | `QC` only (`06_Role_Matrix:31`) | MATCH |
| 26 | `QC_FLAG_RAISE` | `QUALITY` | `- / - / - / - / Y / -` | `QC` only (`06_Role_Matrix:32`) | MATCH |
| 27 | `QC_DISPOSITION_DECIDE` | `QUALITY` | `- / Y / - / - / - / -` | `PM`; Admin `PB` (`06_Role_Matrix:32`) | MATCH |
| 28 | `REPLACEMENT_PIECE_RELEASE` | `QUALITY` | `- / Y / - / - / - / -` | `PM`; Admin `PB` (`06_Role_Matrix:22`) | MATCH |
| 29 | `VENDOR_TRACKING_VIEW` | `VENDOR` | **`-` (→`Y` in `V059`)** `/ Y / Y / - / Y / Y` | `PM, DESIGNER, QC, MANAGEMENT`; **`ADMIN` confirmed gap in `V059`** (`06_Role_Matrix:33`, `V039`) | **GAP FIXED IN `V059`** |
| 30 | `VENDOR_DC_MANAGE` | `VENDOR` | `- / Y / - / - / - / -` | `PM`; `ADMIN` via override (`34-owner-decisions.md` Q34-7) | MATCH |
| 31 | `VENDOR_RETURN_TAG` | `VENDOR` | `- / Y / - / - / Y / -` | `PM, QC` (`V039` revoked `OPERATOR` per Q34-13) | MATCH |
| 32 | `VENDOR_RETURN_INSPECT` | `VENDOR` | `- / - / - / - / Y / -` | `QC` only (`06_Role_Matrix:33`) | MATCH |
| 33 | `MATERIAL_ISSUED_SET_MANUAL` | `MATERIAL` | `Y / Y / - / - / - / -` | `ADMIN, PM` (`06_Role_Matrix:21`) | MATCH |
| 34 | `RM_MATERIAL_STATUS_VIEW` | `MATERIAL` | `Y / Y / Y / Y / Y / Y` | All 6 (`06_Role_Matrix:35`) | MATCH |
| 35 | `INTEGRATION_STATUS_VIEW` | `INTEGRATION` | `Y / Y / - / - / - / -` | `ADMIN, PM` (`06_Role_Matrix:20`) | MATCH |
| 36 | `INTEGRATION_SYNC_MANAGE` | `INTEGRATION` | `Y / - / - / - / - / -` | `ADMIN` only (`V021`, `20-owner-decisions.md` Q20-25) | MATCH |
| 37 | `RECONCILIATION_VIEW` | `INTEGRATION` | `Y / Y / - / - / - / -` | `ADMIN, PM` (`42-owner-decisions.md` Q42-4) | MATCH |
| 38 | `RECONCILIATION_MANAGE` | `INTEGRATION` | `Y / Y / - / - / - / -` | `ADMIN, PM` (`42-owner-decisions.md` Q42-4) | MATCH |
| 39 | `REPORTS_VIEW` | `REPORTS_DASHBOARD` | `Y / Y / Y / Y / Y / Y` | All 6 (`06_Role_Matrix:36`, `40-owner-decisions.md` Q40-10) | MATCH |
| 40 | `DASHBOARD_VIEW` | `REPORTS_DASHBOARD` | `Y / Y / Y / Y / Y / Y` | All 6 (`39-owner-decisions.md` Q39-1, Q39-6) | MATCH |
| 41 | `AUDIT_LOGS_VIEW` | `AUDIT` | `Y / - / - / - / - / -` | `ADMIN` only (`06_Role_Matrix:37`) | MATCH |
| 42 | `NOTIFICATION_SETTINGS_MANAGE` | `NOTIFICATIONS` | `Y / - / - / - / - / -` | `ADMIN` only (`06_Role_Matrix:15`) | MATCH |
| 43 | `USER_LIFECYCLE_MANAGE` | `ADMIN_GOVERNANCE` | `Y / - / - / - / - / -` | `ADMIN` only (`06_Role_Matrix:13`) | MATCH |
| 44 | `ROLE_PERMISSION_MANAGE` | `ADMIN_GOVERNANCE` | `Y / - / - / - / - / -` | `ADMIN` only (`06_Role_Matrix:14`) | MATCH |
| 45 | `RECORD_CANCEL_DELETE` | `ADMIN_GOVERNANCE` | `Y / - / - / - / - / -` | `ADMIN` only (`06_Role_Matrix:16`) | MATCH |

---

## 2. Confirmed Gaps Fixed in `V059`

1. **`(ADMIN, VENDOR_TRACKING_VIEW)`** — `V014` granted `VENDOR_TRACKING_VIEW` to `PM`, `DESIGNER`, `MANAGEMENT`, and `V039` added `QC`, but omitted `ADMIN`. Added in `V059__grant_vendor_tracking_view_to_admin.sql` (`id = 22222222-2222-4222-8222-00000000005f`).

*(Note: `ReportExportController.java:129` uses `@PreAuthorize("hasRole('ADMIN')")` instead of a permission code per `Q40-10`, matching `ROLE_ADMIN` in `SecurityConfig`.)*

---

## 3. Ambiguous Cells & Minor Code/Doc Observations (For Po)

1. **`(ADMIN, PLANNING_VIEW)`:** `06_Role_Matrix.md:23` marks Admin as `"Permission-based"` (same as `PLANNING_MANAGE`), so `V014` does not grant `PLANNING_VIEW` to `ADMIN`. As a result, `ADMIN` without an override gets `403` on read-only planning endpoints (`GET /api/v1/daily-priority`, `GET /api/v1/worklists/operator`, `GET /api/v1/worklists/board`, `GET /api/v1/worklists/board/pieces`, `GET /api/v1/qc/exceptions`, `GET /api/v1/qc/exceptions/{id}`, `GET /api/v1/piece-operations/rework-history`, `GET /api/v1/piece-operations/extra-processes`).
   - *Options:* (A) Keep `Permission-based` (override only); (B) Grant `PLANNING_VIEW` to `ADMIN` by default so Admin can inspect worklists/queues without overrides.
2. **`(ADMIN, OPERATION_CONTROL_MANAGE)`:** `V054` grants `OPERATION_CONTROL_MANAGE` to `PM` only (like `OPERATION_CONTROL` in `V045`, where `Q33-6` explicitly stated `"Admin via override"`). `52-owner-decisions.md` does not specify whether `ADMIN` should also have `OPERATION_CONTROL_MANAGE` by default or only via override.
   - *Options:* (A) Keep `PM` only (`ADMIN` via override, matching `OPERATION_CONTROL`); (B) Also grant `OPERATION_CONTROL_MANAGE` to `ADMIN`.
3. **`QcExceptionController` (`GET /api/v1/qc/exceptions`, `GET /api/v1/qc/exceptions/{id}`) with `PLANNING_VIEW`:** Currently `@PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE') or @permissions.has('PLANNING_VIEW')")`, which allows `OPERATOR`, `QC`, and `MANAGEMENT` (all hold `PLANNING_VIEW`) to view QC exceptions, whereas `06_Role_Matrix.md:32` lists `Operator = No`, `Management = No by default` for QC flag/disposition. Kept as-is pending Po decision.
4. **Minor comment drift:** `PermissionCatalog.java:12` Javadoc states `"41 seeded permissions"`, while `PermissionCatalog.ALL` actually contains **45** permissions.
