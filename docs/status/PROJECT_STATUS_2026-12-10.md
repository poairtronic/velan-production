# Velan Production — Project Status Report (`2026-12-10`)

## A. Summary

- **Total roadmap phases:** `51` (`50` active + `1` `MERGED` Phase 11; `docs/MASTER_PHASE_LIST.md:5, 93`).
- **Status counts:** `31` `DONE` | `0` `IN PROGRESS` | `19` `NOT STARTED` (`33`–`51`) | `1` `MERGED` (`11` -> `10`) | `0` `CONFLICT` (`docs/MASTER_PHASE_LIST.md:5`).
- **Percent complete (by active phase count):** `62%` (`31/50`).
- **Last migration:** `V037__phase31_ecr_outbox_wiring.sql` (`backend/src/main/resources/db/migration/V037__phase31_ecr_outbox_wiring.sql`).
- **Latest commit on `main`:** `c44a61c` (`chore(db-gate-27-32): log volume150ExtraProcessAnd150Return time split`).

---

## B. Phases 1–32 Status Table

| Phase | Title | Status | Evidence (Commit / Doc:Line) | DB Gate (Run? Doc) | Left Inside Phase | Carry-Overs to Later Phases |
| :---: | --- | :---: | --- | --- | --- | --- |
| 1 | Requirement analysis | DONE | `MASTER_PHASE_LIST.md:26`, `docs/phase-1/` | N/A | — | `O-01`, `O-10` (`15_Application_Master_Plan.md:95`) |
| 2 | System design | DONE | `MASTER_PHASE_LIST.md:27`, `docs/phase-2/` | N/A | — | State machines & ERD extended per phase |
| 3 | Standards and tech spec | DONE | `MASTER_PHASE_LIST.md:28`, `docs/phase-3/` | N/A | — | — |
| 4 | Create project | DONE | `MASTER_PHASE_LIST.md:29`, `docs/phase-4/` | N/A | Java 25 LTS used vs Java 21 in plan (`MASTER_PHASE_LIST.md:85`) | — |
| 5 | Folder structure & modular monolith | DONE | `MASTER_PHASE_LIST.md:30`, `docs/phase-5/` | N/A | — | — |
| 6 | Configuration | DONE | `MASTER_PHASE_LIST.md:31`, `docs/phase-6/` | N/A | — | Neon/R2/Render live wiring deferred |
| 7 | Database design & Flyway migrations | DONE | `b09193b`, `V001`–`V017`, `MASTER_PHASE_LIST.md:32` | Yes (`V001`–`V017` on `public`, `DB_GATE_PHASES_27_30.md:12`) | — | — |
| 8 | Backend foundation | DONE | `a3a47cf`..`6799f02`, `docs/phase-8/8.10-phase-gate-report.md` | Yes (`8.10-phase-gate-report.md`) | — | Storage/outbox/CI stubs for 13, 14, 20, 49 (`MASTER_PHASE_LIST.md:86`) |
| 9 | Authentication | DONE | `e39bdc3`..`805adb0`, `V018`, `AuthController` | Yes (`9.5-phase-gate-report.md`) | Backend-only | Frontend UI -> Phases 43–44 (`MASTER_PHASE_LIST.md:87`) |
| 10 | Users & employees management | DONE | `77dfe87`..`5372233`, `b395230`, `UserController`, `RoleController` | Yes (`10.5-phase-10-gate-report.md`) | Backend-only | Frontend UI -> 43–44; bulk Excel user import deferred (`10.5-carry-over.md:23-24`) |
| 11 | RBAC | MERGED | `3aa4140`, `b395230`, `MASTER_PHASE_LIST.md:36, 82` | Merged into Phase 10 | — | — |
| 12 | Master data | DONE | `V019`–`V020`, `MASTER_PHASE_LIST.md:37`, `OperationController`, `MachineController`, `VendorController` | Yes (`12.7-phase-12-gate-report.md`) | Backend-only | Template rules -> 15; tolerances -> 21; UI -> 43–44 (`12-carry-over.md:6-14`) |
| 13 | RM read connector | DONE | `V021`, `MASTER_PHASE_LIST.md:38`, `RmSyncAdminController` | Yes (`13.7-phase-13-gate-report.md`) | Live RM staging smoke not run (`13.7-live-smoke-test-checklist.md`) | ECR `reportNumber` -> 14; partial issue -> 22 (`13-carry-over.md:8-14`) |
| 14 | ECR sender | DONE | `a6d0791`, `b67fe97`, `V022`, `EcrOutboxAdminController`, `MASTER_PHASE_LIST.md:39`, `14-carry-over.md:3` | Yes (`14.7-phase-14-gate-report.md`) | Live ECR smoke deferred until ECR test env exists (`14-carry-over.md:7`, `14.7-live-smoke-test-checklist.md`) | `qc_exceptions` report no. -> 31; reconciliation -> 42 (`14-carry-over.md:9-19`) |
| 15 | Process templates & sequences | DONE | `4b21082`, `V023`, `ProcessTemplateController`, `ProcessTemplateApplyController` | Yes (`15.6-phase-15-gate-report.md`) | Backend-only | Template selection -> 16; dynamic params -> 19/21; step lock -> 25 (`15-carry-over.md:18-22`) |
| 16 | SC intake manual entry | DONE | `36813e3`..`642eecd`, `V024`, `PurchaseOrderController`, `SizeCardController` | Yes (`16.6-phase-16-gate-report.md`) | Backend-only | Dynamic values -> 17/21; pieces -> 19 |
| 17 | Dynamic interval values Excel & set split | DONE | `456376f`..`f33b985`, `V025`, `DynamicValuesImportController` | Yes (`17.6-phase-17-gate-report.md`) | Backend-only | Tolerance verify/approve & post-start revisions -> 21+ (`MASTER_PHASE_LIST.md:116`) |
| 18 | SC intake from RM | DONE | `c4fbb69`..`37f94d0`, `V026`–`V027`, `RmIntakeController`, `RmAttentionController`, `RmRevisionController` | Yes (`18.6-phase-18-gate-report.md`) | Backend-only | Material gate -> 22; reconciliation -> 42 |
| 19 | Piece generation | DONE | `V028`, `PieceReadController`, `MASTER_PHASE_LIST.md:44, 125-126` | Yes (`19.6-phase-19-gate-report.md`) | Backend-only | Material unblocking -> 22 |
| 20 | Files and drawings | DONE | `3b69860`..`c2a8066`, `V029`, `DrawingController`, `StorageCleanupAdminController` | Yes (`20.6-phase-20-gate-report.md`) | Live Cloudflare R2 smoke (`20.7`) pending (`MASTER_PHASE_LIST.md:45`) | Reference PDF / UI -> Phases 21+, 43–44 |
| 21 | Dynamic tolerance | DONE | `66371cb`..`1dbe223`, `TolerancesReadController`, `MASTER_PHASE_LIST.md:46` | Yes (`21.3-phase-21-gate-report.md`) | Re-scoped to Read API only | Post-start tolerance revisions (`BR-026`–`BR-031`, `AC-010`) deferred after Phase 27 (`MASTER_PHASE_LIST.md:100`) |
| 22 | Material-issued gate | DONE | `fbb7b33`..`cb7d248`, `V030`, `MaterialGateController` | Yes (`22.4-phase-22-gate-report.md`) | Backend-only | Worklists/execution -> 24–25 |
| 23 | PM daily priority list | DONE | `4826346`..`96b802f`, `V031`, `DailyPriorityController` | Yes (`23.5-phase-23-gate-report.md`) | Backend-only | Reassignment/worklists -> 24 |
| 24 | Work assignment and worklists | DONE | `e4388a6`..`270528a`, `WorklistController` | Yes (`24.4-phase-24-gate-report.md`) | Backend-only | Operator execution -> 25 |
| 25 | Operator execution | DONE | `9628174`..`b1b5d28`, `V032`, `OperatorExecutionController` | Yes (`25.6-phase-25-gate-report.md`) | Backend-only | UI bulk grid & Excel paste -> Phases 43–44 |
| 26 | Tolerance validation engine | DONE | `d006253`..`ea6cbf9`, `V033`, `QcExecutionController`, `MASTER_PHASE_LIST.md:51`, `26-owner-decisions.md:5` | Yes (`26.6-phase-26-gate-report.md`) | — (`Q26-13`–`Q26-18` `DECIDED` Option A, Po 2026-12-08) | Concession & bypass -> 32/33 (`26-owner-decisions.md:15`) |
| 27 | QC module | DONE | `57c7555`..`c0f33ef`, `3878144`, `QcExecutionController` | Yes (`QcPhase27IntegrationTests` `7/7`, `QcPhase27VolumeIntegrationTests` `1/1`, `DB_GATE_RESULTS_27_32.md`) | Backend-only | RM DC tracking -> 35; manual vendor tracking -> 34 |
| 28 | QC decision | DONE | `b57b9dc`..`8b4d6fa`, `V034`, `QcExceptionController`, `MASTER_PHASE_LIST.md:53`, `28-owner-decisions.md:5` | Yes (`QcPhase28IntegrationTests` `1/1`, `DB_GATE_RESULTS_27_32.md`) | — (`Q28-1`–`Q28-10` `DECIDED`, Po 2026-12-09) | Disposition execution -> 29, 30, 32 |
| 29 | Extra process & return | DONE | `57ca848`..`3893c60`, `d899a53`, `3ebf178`, `V035`, `ExceptionExecutionController`, `MASTER_PHASE_LIST.md:54`, `29.8-db-gate-plan.md:214` | Yes (`38/38` non-vol + `Phase29VolumeDbTests` `3/3` + `API` `1/1`, `DB_GATE_RESULTS_27_32.md`) | — (`Q29-2`, `Q29-6` `DECIDED` in `29.1b`/`29-owner-decisions.md`) | ECR sending -> 31 |
| 30 | Rejection and restart | DONE | `6c78c13`..`bd4ea29`, `V036`, `MASTER_PHASE_LIST.md:55`, `DB_GATE_RESULTS_27_32.md:70` | Yes (`7/7` non-vol + `Phase30VolumeDbTests` `1/1`, `11` SQL, `DB_GATE_RESULTS_27_32.md:70`) | — | Replacement release -> 32; ECR -> 31 |
| 31 | ECR exception sending | DONE | `9822fb4`..`197e584`, `6a97f4e`, `V037`, `QcExceptionController` | Yes (`14/14` non-vol + `Phase31VolumeDbTests` `1/1`, `DB_GATE_RESULTS_27_32.md`) | Live ECR smoke checklist not run (`31-ecr-live-smoke-checklist.md`, `31-carry-over.md:12-13`) | Reconciliation -> 42 |
| 32 | Replacement release, concession & bypass | DONE | `824c8d7`..`41b9946`, `0dd8c0f`, `ReplacementReleaseController` | Yes (`20/20` non-vol + `Phase32VolumeDbTests` `2/2`, `DB_GATE_RESULTS_27_32.md`) | Backend-only | Bypass (`Q32-7`) -> 33; D-10 `Packed`/`Delivered` -> 36 (`32-carry-over.md:8-18`) |

---

## C. Left Work Inside Phases 1–32

- **DB gates failing / not re-run:**
  - None (`Phase30VolumeDbTests` re-run and passed `1/1` at `11` SQL; `docs/DB_GATE_RESULTS_27_32.md:70`).
- **Live / smoke tests not run:**
  - **Phase 13 (RM Live Smoke):** `docs/phase-13/13.7-live-smoke-test-checklist.md` not executed against staging RM (`mode=LIVE`).
  - **Phase 14 (ECR Live Smoke):** Deferred until an ECR test environment exists (`docs/phase-14/14-carry-over.md:7`, `docs/phase-14/14.7-live-smoke-test-checklist.md`).
  - **Phase 20.7 (Cloudflare R2 Live Smoke):** Live R2 bucket upload/presigned-GET/delete test pending (`docs/MASTER_PHASE_LIST.md:45`, `docs/phase-20/20.6-phase-20-gate-report.md:5`).
  - **Phase 31 (ECR Live Smoke):** `docs/phase-31/31-ecr-live-smoke-checklist.md` not executed in an ECR test environment (`docs/phase-31/31-carry-over.md:12-13`).
- **Infrastructure & CI deferred / unverified:**
  - **Cloudflare R2:** `R2FileStoragePort` offline-tested only; live R2 smoke (`20.7`) deferred (`20.6-phase-20-gate-report.md:5, 23`).
  - **Neon persistent `public` schema:** Still at `V017`; first staging deploy applies `V018`–`V037` (`DB_GATE_PHASES_27_30.md:12`, `DB_GATE_RESULTS_27_32.md:6`).
  - **GitHub Actions CI:** Status of recent commits on `main` not verified.
  - **Deployment & CI/CD:** Render deployment, backup automation, and full release pipeline deferred to Phase 49 (`MASTER_PHASE_LIST.md:74, 86`).
- **Frontend parts deferred:**
  - `frontend/src/` contains only Phase 4–5 scaffold (`frontend/src/app/App.tsx`, `frontend/src/features/*/index.ts`); all UI screens and API wiring for Phases 9–32 are deferred to Phases 43–44 (`MASTER_PHASE_LIST.md:68-69, 87`, `10.5-carry-over.md:23`, `12-carry-over.md:14`).
- **`PENDING` / `OPEN` owner decisions:**
  - `O-01` (due date) and `O-10` (final SC status vocabulary) remain `OPEN` (`docs/phase-1/15_Application_Master_Plan.md:95`, `docs/phase-24/24-owner-decisions.md:22`).
- **Known accepted limits / deferred scope:**
  - `EXTRA_PROCESS` constant SQL count = `13` (`docs/phase-29/29.8-db-gate-plan.md:133, 215`); `REJECT_AND_RESTART` constant SQL count = `11` (`docs/phase-30/30.6-db-gate-plan.md:50`).
  - `ExceptionExecutionApiDbTests#volume150ExtraProcessAnd150Return` total `115.4 s` is dominated by Flyway (`48.7 s`) and single-row fixture seeding (`65.5 s`); API calls are `1.15 s` combined (`docs/DB_GATE_RESULTS_27_32.md:68, 88`).
  - Post-start tolerance revisions (`BR-026`–`BR-031`, `AC-010`) deferred until after Phase 27 (`docs/MASTER_PHASE_LIST.md:100`).

---

## D. Phases `NOT STARTED` (Phases 33–51)

| Phase | Title | Scope (Master Plan) | Depends On | Carry-Overs Already Assigned |
| :---: | --- | --- | :---: | --- |
| 33 | PM operation controls | Add, skip, resequence, and reopen operations with mandatory reason. | 25 | Operation bypass (`BYPASSED`, `Q32-7` — `32-carry-over.md:16-18`; `26-owner-decisions.md:15`) |
| 34 | Vendor tracking manual entry | Manual vendor tracking fallback when RM is unavailable (`vendor_dc_trackers` / manual QC route). | 25 | — |
| 35 | Vendor tracking from RM | Read RM DC details/inward status, tag pieces (`vendor_dc_tracker_id`), call `VendorReturnQcPort`. | 13, 27, 34 | — |
| 36 | Completion engine | Piece `Packed`, product `Complete`, and SC `Delivered` automatically (D-10). | 27 | D-10 auto `Packed`/`Delivered` wiring (`32-carry-over.md:8-12`, `MASTER_PHASE_LIST.md:57`) |
| 37 | Notifications | In-app notifications, priorities, and Admin-managed notification policy. | 10 | `NOTIFICATION_VIEW`, deactivation reassignment alert (`10.5-carry-over.md:19, 27-28`) |
| 38 | Email notifications | SMTP email dispatch with database queue. | 37 | — |
| 39 | Dashboard | Live metrics for machines, vendors, out-of-tolerance, and progress. | 36 | — |
| 40 | Reports and daily 9 AM report | Role-controlled exports and scheduled 9 AM Excel report with charts. | 39 | `REPORTS_EXPORT`, `AUDIT_PRODUCTION_VIEW` (`10.5-carry-over.md:17-18`) |
| 41 | Scheduling, targets, bottleneck & forecast | Calendar, capacity, targets, bottlenecks, and 7/15/30-day forecasts. | 23, 39 | — |
| 42 | Reconciliation screen | Cross-system reconciliation of Production vs RM and ECR. | 18, 31, 35 | `outbox_events` reconciliation (`14-carry-over.md:17-19`) |
| 43 | Frontend pages per role | React + Tailwind + shadcn/ui screens for all 6 roles. | 42 | All Phases 9–42 UI screens (`MASTER_PHASE_LIST.md:87`, `10.5-carry-over.md:23`, `12-carry-over.md:13-14`) |
| 44 | Frontend and API connection | Connect frontend to backend OpenAPI client and SSE/TanStack Query. | 43 | API wiring for all modules |
| 45 | Security and audit hardening | End-to-end security and audit hardening across all modules. | 44 | — |
| 46 | Performance tuning and load testing | Query plans, caching, batching, and load verification. | 44 | Optional `V019` `pg_trgm` review (`10.5-carry-over.md:25-26`) |
| 47 | Testing | Full unit, integration, and Playwright E2E regression suite. | 45, 46 | — |
| 48 | Documentation and user guides | Operational runbooks and role user guides. | 47 | — |
| 49 | CI/CD, Render deployment, backup | Production CI/CD, Render blueprints, and backup automation. | 47 | Builds on `8.10` CI/`render.yaml` (`MASTER_PHASE_LIST.md:74, 86`) |
| 50 | Monitoring and maintenance | Production monitoring, health alerts, and maintenance procedures. | 49 | — |
| 51 | MERC and Velan Dashboard read access | Read-only analytics integration (D-12). | 50 | — |

---

## E. `CONFLICT` List

*None — all 5 conflicts (`14`, `26`, `28`, `29`, `30`) resolved.*

---

## F. Next 3 Actions (Roadmap Order)

1. **Start Phase 33 (`PM operation controls`):** Implement add, skip, resequence, reopen, and Phase 32 carry-over `BYPASSED` (`Q32-7`, `32-carry-over.md:16-18`).
2. **Proceed to Phase 34 (`Vendor tracking manual entry`) and Phase 35 (`Vendor tracking from RM`):** Complete manual & RM vendor DC tracking (`MASTER_PHASE_LIST.md:59-60`) before Phase 36 (`Completion engine`).
3. **Proceed to Phase 36 (`Completion engine`):** Wire D-10 automatic `Packed`/`Delivered` transitions (`32-carry-over.md:8-12`).
