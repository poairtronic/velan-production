# Velan Production — Complete Development Status Report (Phases 1–51)

**Audit Date:** 07 December 2026  
**Repository:** `velan-production/` (`main` @ `66371cb`)  
**Primary Scope:** Backend Development (Modular Monolith) & Full-Stack Readiness  
**Authoritative Roadmap:** [`docs/MASTER_PHASE_LIST.md`](../MASTER_PHASE_LIST.md) (51 phases: 50 active + 1 merged)

---

## 1. Executive Summary

This report provides a source-code-verified audit of **Velan Production** as of **07 December 2026**. It strictly separates three distinct views so management and engineering stakeholders are never misled by documentation or upfront database schemas:

### View 1: What Has Actually Been Developed (Operational Backend)
- **Foundation & Security (Phases 4–11):** Java 25 LTS + Spring Boot 4.2.0 9-module monolith (`iam`, `order`, `engineering`, `execution`, `quality`, `qcexception`, `vendor`, `notification`, `integration`, plus `shared` kernel), enforced by ArchUnit (`ModuleBoundaryTests`, `LayeringTests`, `EntityRulesTests`). Individual login, BCrypt, JWT access tokens, refresh token rotation, lockout, rate limiting, password-change gate, 6 fixed roles, 39 permissions across 14 modules, and per-user overrides are fully implemented.
- **Master Data & Process Templates (Phases 12, 15):** Full CRUD for departments, sections, units, parameters, parameter options, checklists, operations (with checklist/parameter/machine links), machines, vendors, and versioned process templates with clone, activate/deactivate, locked-prefix apply preview, and apply engine.
- **Connectors & Outbox (Phases 13, 14):** RM read connector (`FAKE`/`DISABLED`/`LIVE`, polling scheduler, inbox, retention cleanup) and ECR sender (`FAKE`/`DISABLED`/`LIVE`, `outbox_events` with ShedLock + `SKIP LOCKED`, retry/DLQ, admin APIs).
- **Commercial Intake, Dynamic Excel, RM Intake & Piece Generation (Phases 16–19):** Manual PO/SC/Product CRUD, set product splitting (`hm`/`lm`), 16-product cap, 6-column Dynamic Interval Values `.xlsx` import (Apache POI, XXE-hardened, preview/commit/history/CSV errors), RM SC sync worker with `rm_sc_registry`, diff-based `sc_revisions`, attention queue, on-demand import, serialized piece & piece-operation generation (500-row chunked inserts), cancel cascade, and Piece Read APIs.
- **Drawings & Storage Foundation (Phase 20 Backend):** `R2FileStoragePort` (AWS SDK v2 `s3`), `DrawingController` (upload, list, replace, delete, presigned download, inline content with `X-Content-Type-Options: nosniff`), and `STORAGE_DELETE` outbox cleanup. *(Live Cloudflare R2 bucket smoke test `20.7` remains pending).*

### View 2: What Is Currently Being Developed (Phase 21)
- **Phase 21 (`Dynamic tolerance`):** Re-scoped by Po (`Q21-1`–`Q21-5`) to **read-only tolerance APIs**. `21.1` alignment and `21.2` (`TolerancesReadController` with 2 endpoints, `TolerancesReadService`, `TolerancesReadMapper`, `JdbcOrderRepository` queries, offline unit/security/ArchUnit tests) are **completed**. **`21.3` (Neon integration & volume gate verification)** is **pending**.

### View 3: What Still Needs to Be Developed (Phases 22–51)
- **Shop-Floor Execution & Quality Lifecycle (Phases 22–36):** Material-issued gate (only stubs exist; `docs/phase-22/` has early alignment drafts), PM daily priority list, work assignment/worklists, operator execution bulk grid, tolerance validation engine, independent blind QC inspection, QC decision/PM disposition, rework/extra process, scrap & replacement piece lineage, ECR exception sending, replacement release gate, PM operation controls, vendor DC tracking (manual & RM), and automatic completion/dispatch engine.
- **Notifications, Analytics & Frontend (Phases 37–44, 51):** In-app & SMTP notifications, live dashboard, 9 AM Excel reports, scheduling/forecasting, RM/ECR reconciliation, **all React role UIs** (currently only a starter card in `App.tsx`), and MERC/Velan Dashboard read access.
- **Release Hardening (Phases 45–50):** Full security/load/E2E Playwright testing, user guides, Render frontend deployment, Neon backup automation, and production monitoring.

---

## 2. Overall Development Progress

| Metric | Verified Count / Value | Status / Notes |
| :--- | :---: | :--- |
| **Total Roadmap Phases** | **51** (50 active + 1 merged) | Phase 11 (`RBAC`) merged into Phase 10 |
| **Completed Phases** | **18** (`1–10, 12–19`) | Backend, DB migrations, and phase gates verified; Frontend UI deferred to 43–44 |
| **Partially Completed / Pending Gate** | **1** (`20`) | Backend & Neon isolated-schema gate (`20.6`/`20.6b`) complete; `20.7` live R2 smoke test pending |
| **In Progress** | **1** (`21`) | `21.1`–`21.2` complete; `21.3` Neon integration & volume gate pending |
| **Not Started** | **30** (`22–51`) | Early alignment docs exist for Phase 22; CI/CD & backend `render.yaml` started in Phase 8.10 |
| **Verified REST Controllers / Endpoints** | **33** Controllers / **163** Endpoints | Counted directly from `*Controller.java` annotations |
| **Flyway Migrations / Tables** | **29** (`V001`–`V029`) / **58** Tables | **39** tables actively used; **19** tables schema-only (planned for Phases 22–40) |
| **Backend Test Files** | **172** Test Files | ArchUnit + Phase 21 offline tests verified green on `2026-12-07` |
| **Frontend Feature UI** | **0%** (`1` starter `App.tsx`) | React 19 + Vite 6 + Tailwind 4 scaffold only |

---

## 3. Complete 51-Phase Inventory

> **Status Legend:** `COMPLETED` | `PARTIALLY COMPLETED` | `IN PROGRESS` | `PENDING VERIFICATION` | `NOT STARTED` | `DEFERRED` | `DROPPED`

| Phase | Phase Name | Original Objective | Current Objective | Modules | Developed Features | Completed Tasks | Partial Tasks | Pending Tasks | Deferred / Dropped | Evidence | Overall Status |
| :---: | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **1** | Requirement analysis | Complete requirements, business rules, SRS, decision log | Same + `docs/updates/` | Docs | BRD, SRS, Scope, User Stories, Role Matrix, Master Plan | 1.1–1.4 | None | None | None | `docs/phase-1/` (17 files) | **COMPLETED** |
| **2** | System design | Architecture, domain model, state machines | Same | Docs | Architecture, ERD, state machines | 2.1–2.6 | None | None | None | `docs/phase-2/` (33 files) | **COMPLETED** |
| **3** | Standards and tech spec | Coding, API, DB, security, testing standards | Same | Docs | Engineering, quality, security, DB specs | 3.1–3.7 | None | None | None | `docs/phase-3/` (51 files) | **COMPLETED** |
| **4** | Create project | Bootstrap Spring Boot (Java 21) & React/Vite | Uses **Java 25 LTS** + Spring Boot 4.2.0 | `shared`, Frontend | Maven wrapper 3.9.9, Spring Boot app, React 19 starter, Docker | 4.1–4.7 | None | None | Java 21 -> Java 25; UI pages deferred to 43–44 | `backend/pom.xml`, `frontend/package.json`, `NeonConnectivityTests` | **COMPLETED** |
| **5** | Folder structure and modular monolith packages | 9-module backend monolith + frontend feature folders | Same | All 10 backend packages | `api`/`internal.{application,domain,infrastructure}` + ArchUnit | 5.1–5.4 | None | None | None | `ModuleBoundaryTests`, `LayeringTests`, `EntityRulesTests` | **COMPLETED** |
| **6** | Configuration | Neon Postgres, Cloudflare R2, Render profiles | Same | `shared` | `local`, `local-db`, `staging`, `prod`, `test` profiles + `@ConfigurationProperties` | 6.1–6.4 | None | None | None | `application*.yml`, `.env.example` | **COMPLETED** |
| **7** | Database design and Flyway migrations | Create `V001`–`V017` & seed roles/permissions (`V014`) | Same | `shared` + all | 49 initial tables, constraint naming, `purge_sc`, enum alignment | 7.1–7.7 | None | None | None | `V001`–`V017`, `MigrationTests`, `EnumToDatabaseTests` | **COMPLETED** |
| **8** | Backend foundation | Error envelope, audit, cache, security, storage, outbox, CI/CD | Same | `shared`, `integration` | `GlobalExceptionHandler`, `AuditService`, Caffeine, ShedLock, `IdempotencyService`, CI/CD | 8.1–8.10 | None | None | `render.yaml` backend-only; frontend deploy in 49 | `shared/*`, `.github/workflows/ci.yml`, `render.yaml` | **COMPLETED** |
| **9** | Authentication | Login, password policy, JWT/refresh rotation, lockout, `V018` | Same | `iam`, `shared` | `AuthController` (5 eps), `AuthService`, `RefreshTokenCleanupJob`, `V018` | 9.1–9.5 | None | None | Login UI deferred to 43–44 | `Auth*IntegrationTests`, `JwtServiceTests` | **COMPLETED** |
| **10** | Users and employees management | Manage departments, sections, users, roles, per-user access | **Absorbed Phase 11 (RBAC)** | `iam` | `DepartmentController`, `SectionController`, `UserController`, `RoleController`, `UserAccessController` (27 eps) | 10.1–10.5 | None | None | IAM UI deferred to 43–44 | `User*Tests`, `Phase10HardeningTests`, `V002`, `V014` | **COMPLETED** |
| **11** | RBAC | 6 fixed roles & per-user overrides | **Merged into Phase 10** | `iam`, `shared` | `PermissionCatalog` (39 perms / 14 modules), `RoleController`, `UserAccessController` | Merged | None | None | Merged into Phase 10 | `V014`, `PermissionCatalogTests` | **COMPLETED** *(Merged)* |
| **12** | Master data | Departments, operations, machines, units | Depts/sections in 10.2; added params, checklists, vendors | `engineering`, `execution`, `vendor` | `Unit`, `Parameter`, `ParameterOption`, `Checklist`, `Operation`, `OperationLink`, `Machine`, `Vendor` APIs (50 eps) | 12.1–12.7 | None | None | `reasons` master table **DROPPED** (inline fields) | `V019`–`V020`, `MasterData*Tests` | **COMPLETED** |
| **13** | RM read connector | Polling, service account, JWT, RM mapping | Same (`FAKE`/`DISABLED`/`LIVE`) | `integration` | `RmSyncAdminController` (6 eps), `RmHttpClient`, `RmPollingScheduler`, `RmRawPayloadRetentionJob` | 13.1–13.7 | None | Live RM smoke test when RM available | None | `V021`, `RmSync*Tests`, `RmPolling*Tests` | **COMPLETED** |
| **14** | ECR sender | HTTP intake client, secret header, payload | Same (`FAKE`/`DISABLED`/`LIVE`) | `integration` | `EcrOutboxAdminController` (5 eps), `EcrOutboxDispatcher`, `EcrHttpClient`, `EcrRequestMapper` | 14.1–14.7 | None | Live ECR smoke test when ECR available | None | `V022`, `EcrOutbox*Tests` | **COMPLETED** |
| **15** | Process templates and operation sequences | Reusable process templates & ordered steps | Same + locked-prefix apply engine | `engineering` | `ProcessTemplateController` (15 eps), `ProcessTemplateApplyController` (4 eps), `TemplateApplyService` | 15.1–15.6 | None | None | None | `V023`, `ProcessTemplate*Tests`, `TemplateApply*Tests` | **COMPLETED** |
| **16** | SC intake manual entry | Manual SC, PO, customer, product entry | Added template selection per product, start/cancel | `order` | `PurchaseOrder`, `SizeCard`, `SizeCardProduct`, `ProductResolve`, `ProductTemplateSelection` (18 eps) | 16.1–16.6 | None | None | Customer name & due date excluded (no columns) | `V024`, `OrderIntakeIntegrationTests` | **COMPLETED** |
| **17** | Dynamic interval values Excel import & set product splitting | Excel SC/PO/Product import | **SC/PO Excel dropped**; delivered `SetProductSplitter` (`hm`/`lm`), 16-cap, 6-col dynamic Excel | `order` | `DynamicValuesImportController` (3 eps), `DynamicValuesImportHistoryController` (3 eps), `SetProductSplitter` | 17.1–17.7 | None | None | SC/PO/Product Excel import **DROPPED** (Po 2026-12-02) | `V025`, `DynamicValuesImport*Tests`, `SetProductSplitterTests` | **COMPLETED** |
| **18** | SC intake from RM | RM sync worker, dedup, revisions | Added `rm_sc_registry`, `convert-to-set`, attention queue, absence flagging, on-demand import | `order`, `integration` | `RmIntake`, `RmAttention`, `RmRevision` controllers (13 eps), `RmScIntakeWorker`, `RmScRevisionService` | 18.1–18.6 | None | None | None | `V026`–`V027`, `RmScIntake*Tests`, `RmAttention*Tests` | **COMPLETED** |
| **19** | Piece generation | Generate individual pieces with unique serials | Wired to `startProduction`, cancel cascade, Piece Read API | `order` | `PieceReadController` (3 eps), `PieceGenerationService`, `PieceSerialFormatter`, 500-row batch inserts | 19.1–19.7 | None | None | None | `V028`, `PieceGeneration*Tests`, `PieceRead*Tests` | **COMPLETED** |
| **20** | Files and drawings | Cloudflare R2 attachment management | Same (`R2FileStoragePort`, `DrawingController`, `STORAGE_DELETE` outbox) | `engineering`, `integration`, `shared` | `DrawingController` (6 eps), `StorageCleanupAdminController` (3 eps), `R2FileStoragePort`, `StorageDeleteDispatcher` | 20.1–20.6b | `20.7` | **20.7 Live R2 bucket smoke test** | `REVISION_DRAWING` creation deferred | `V029`, `DrawingApiIntegrationTests`, `StorageCleanupIntegrationTests` | **PARTIALLY COMPLETED** *(Backend/Neon done; 20.7 R2 smoke pending)* |
| **21** | Dynamic tolerance | Designer verify, PM review/approve, revisions, PDF extraction | **Re-scoped to Read-Only Tolerance APIs** (`Q21-1`–`Q21-5`) | `order` | `TolerancesReadController` (2 eps), `TolerancesReadService`, `TolerancesReadMapper`, `JdbcOrderRepository` | 21.1, 21.2 | `21.3` | **21.3 Neon integration & volume gate** | PM pre-start approval & PDF extraction **DROPPED**; post-start revisions **DEFERRED** after Ph 27 | `TolerancesRead*Tests` (offline pass; DB tests written) | **IN PROGRESS** |
| **22** | Material-issued gate | Read RM issue status, manual override, piece blocking | Same | `integration`, `execution` | `MaterialIssueGate` stubs + `PieceStatus.AWAITING_MATERIAL` enum only | None | Alignment docs (`22.1`) | Gate service, PM override API, piece release | None | `docs/phase-22/`, `MaterialIssueGate.java` | **NOT STARTED** |
| **23** | PM daily priority list | PM daily priority list per operator | Same | `execution` | None | None | None | Schema, priority service, APIs | None | — | **NOT STARTED** |
| **24** | Work assignment and worklists | Assign/reassign work & operator/QC worklists | Same | `execution` | None | None | None | Schema, assignment service, worklists | None | — | **NOT STARTED** |
| **25** | Operator execution | Bulk entry grid, Excel paste, timestamps | Same | `execution` | `V007` tables (`operator_values` + trigger) & enums exist; no logic | None | Schema `V007` | Execution repos, services, APIs | None | `V007`, `execution/domain/*` enums | **NOT STARTED** |
| **26** | Tolerance validation engine | Evaluate measurements against active tolerances | Same | `execution`, `quality` | None | None | None | Validation engine | None | — | **NOT STARTED** |
| **27** | QC module | Independent blind QC inspection on every process | Same | `quality` | `V008` tables (`qc_inspections`, `measurement_values`) & 2 enums | None | Schema `V008` | Blind QC service, repos, APIs | None | `V008`, `quality/domain/*` | **NOT STARTED** |
| **28** | QC decision | Non-blocking alerts & piece waiting for PM | Same | `quality`, `qcexception` | `V009` tables (`qc_exceptions`, `pm_dispositions`) & 3 enums | None | Schema `V009` | Disposition service & APIs | None | `V009`, `qcexception/domain/*` | **NOT STARTED** |
| **29** | Extra process and return to earlier operation | Rework iterations via extra op or rewind | Same | `qcexception`, `execution` | `piece_operations.attempt_no`/`kind` in `V007` | None | Schema `V007` | Rework & rewind transitions | None | `V007` | **NOT STARTED** |
| **30** | Rejection and restart | Scrap piece & create linked replacement piece | Same | `qcexception`, `order` | `piece_replacement_lineage` table in `V009` | None | Schema `V009` | Scrap & replacement service | None | `V009` | **NOT STARTED** |
| **31** | ECR exception sending | Outbox once-only delivery & report number storage | Same | `qcexception`, `integration` | Phase 14 `EcrOutboxDispatcher` ready; no `qcexception` producer | None | Outbox infra (Ph 14) | Wire `qcexception` -> `outbox_events` | None | `V012`, `V022` | **NOT STARTED** |
| **32** | Replacement release gate | RM ECR material issue matching & PM release | Same | `qcexception`, `integration` | `EcrReplacementIssueNotice` DTO only | None | DTO only | Release gate & PM override | None | `EcrReplacementIssueNotice.java` | **NOT STARTED** |
| **33** | PM operation controls | Add, skip, resequence, reopen operations with reason | Same | `execution` | None | None | None | PM operation control APIs | None | — | **NOT STARTED** |
| **34** | Vendor tracking manual entry | Manual vendor tracking fallback | Same | `vendor` | `vendor_dc_trackers` (`V010`), `VendorDcStatus` enum | None | Schema `V010` | Manual vendor DC APIs | None | `V010`, `VendorDcStatus.java` | **NOT STARTED** |
| **35** | Vendor tracking from RM | Read RM DC details, return status, tag pieces | Same | `vendor`, `integration` | `VendorReturnSource` stubs only | None | Stubs only | RM vendor DC sync & tagging | None | `VendorReturnSource.java` | **NOT STARTED** |
| **36** | Completion engine | Piece Packed, product complete, SC Delivered | Same | `order`, `execution` | `sc_archive_summary` (`V005`), `PACKED`/`DELIVERED` enums | None | Schema `V005` | Completion & dispatch engine | None | `V005`, `V017` | **NOT STARTED** |
| **37** | Notifications | In-app notifications, priorities, Admin policy | Same | `notification` | `user_notifications` (`V011`); empty `notification` package | None | Schema `V011` | Notification service & APIs | None | `V011`, `notification/*` | **NOT STARTED** |
| **38** | Email notifications | SMTP email dispatch with database queue | Same | `notification` | None | None | None | Email queue, SMTP adapter | None | — | **NOT STARTED** |
| **39** | Dashboard | Live metrics (machines, vendors, OOT, progress) | Same | `order`, `execution`, `quality` | None | None | None | Dashboard aggregation APIs | None | — | **NOT STARTED** |
| **40** | Reports and daily 9 AM report | Role exports + scheduled 9 AM Excel with charts | Same | `order`, `shared` | `poi-ooxml` in `pom.xml`, `sc_archive_summary` | None | `poi-ooxml` | Report APIs & 9 AM ShedLock job | None | `pom.xml`, `V005` | **NOT STARTED** |
| **41** | Scheduling, targets, bottleneck detection and forecast engine | Calendar, capacity, targets, bottlenecks, forecasts | Same | `execution`, `order` | None | None | None | Scheduling & forecast engine | None | — | **NOT STARTED** |
| **42** | Reconciliation screen | Cross-system reconciliation (Prod vs RM & ECR) | Same | `integration`, `order` | None | None | None | Reconciliation APIs | None | — | **NOT STARTED** |
| **43** | Frontend pages per role | React + Tailwind + shadcn/ui for all 6 roles | Same | Frontend | Starter card in `App.tsx` only | None | Scaffold (Ph 4) | All 6 role UIs & components | None | `frontend/src/app/App.tsx` | **NOT STARTED** |
| **44** | Frontend and API connection | OpenAPI client, SSE/TanStack Query | Same | Frontend | `frontend/src/lib/env.ts` only | None | None | OpenAPI client, TanStack Query, SSE | None | `frontend/src/lib/env.ts` | **NOT STARTED** |
| **45** | Security and audit hardening | End-to-end security & audit hardening | Same | All | Phase 8–20 security baseline exists | Ph 8–20 baseline | Full-app pending | Post-Ph 44 full security audit | None | `SecurityConfig`, `*SecurityTests` | **NOT STARTED** *(Baseline only)* |
| **46** | Performance tuning and load testing | Query plans, caching, batching, load tests | Same | All | Volume tests for Ph 15–21 exist | Ph 15–21 vol tests | Full-app pending | Full load test & caching pass | None | `*Volume*Tests.java` | **NOT STARTED** *(Baseline only)* |
| **47** | Testing | Full unit, integration, Playwright E2E suite | Same | All | 172 backend test files; 0 Playwright E2E | Ph 4–21 tests | Ph 21.3 + E2E | Phases 22–44 tests + Playwright E2E | None | `backend/src/test/java/` | **NOT STARTED** *(Baseline only)* |
| **48** | Documentation and user guides | Operational runbooks & role user guides | Same | Docs | Phase 1–21 technical docs exist | Tech docs | User guides | Runbooks & 6-role user guides | None | `docs/phase-*` | **NOT STARTED** |
| **49** | CI/CD, Render deployment, backup automation | Prod CI/CD, Render blueprints, backup automation | Same | Infra | `.github/workflows/ci.yml`, `deploy-prod.yml`, `render.yaml` (backend only) | CI/CD + backend `render.yaml` | Frontend & backup | Render frontend service & Neon backup automation | None | `.github/workflows/*`, `render.yaml` | **NOT STARTED** *(CI baseline only)* |
| **50** | Monitoring and maintenance | Prod monitoring, health alerts, maintenance | Same | Infra | Actuator `/actuator/health/**` probes | Health probes | Alerting | Alerts, dashboards, runbooks | None | `HealthProbesTests` | **NOT STARTED** |
| **51** | MERC and Velan Dashboard read access | Read-only analytics integration | Same | `integration` | None | None | None | Read-only analytics API/views | None | — | **NOT STARTED** |

---

## 4. Phase-by-Phase Subtask Status (Phases 1–21)

- **Phases 1–3 (Planning):** `1.1–1.4`, `2.1–2.6`, `3.1–3.7` — **COMPLETED**.
- **Phases 4–8 (Foundation):** `4.1–4.7`, `5.1–5.4`, `6.1–6.4`, `7.1–7.7`, `8.1–8.10` — **COMPLETED** *(with Java 25 drift and frontend UI deferred to 43–44)*.
- **Phases 9–11 (Auth & IAM):** `9.1–9.5`, `10.1–10.5` (absorbing Phase 11 RBAC) — **COMPLETED**.
- **Phase 12 (Master Data):** `12.1–12.7` (units, parameters, options, checklists, machines, vendors, operations) — **COMPLETED** *(`reasons` dropped)*.
- **Phases 13–14 (Connectors):** `13.1–13.7` (RM read connector), `14.1–14.7` (ECR outbox sender) — **COMPLETED** *(live external smoke tests pending real RM/ECR endpoints)*.
- **Phases 15–19 (Production Core):** `15.1–15.6` (Templates), `16.1–16.6` (Manual SC), `17.1–17.7` (Set Split & Dynamic Excel), `18.1–18.6` (RM SC Intake), `19.1–19.7` (Piece Generation) — **COMPLETED**.
- **Phase 20 (Files & Drawings):** `20.1–20.6b` — **COMPLETED**; `20.7` (Live Cloudflare R2 bucket smoke test) — **PENDING VERIFICATION**.
- **Phase 21 (Dynamic Tolerance):** `21.1` (Alignment & `Q21-1`–`Q21-5`) — **COMPLETED**; `21.2` (Tolerance Read API & offline tests) — **COMPLETED**; `21.3` (Neon integration & volume gate) — **PENDING VERIFICATION**; PM pre-start approval & PDF extraction — **DROPPED**; Post-start tolerance revisions — **DEFERRED** (after Phase 27).

---

## 5. Backend Architecture Diagram

```mermaid
flowchart TB
    classDef impl fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef planned fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    subgraph ClientLayer["A. Client Layer"]
        FE["React 19 + Vite 6 + Tailwind 4 Starter (App.tsx only — UI Deferred)"]:::partial
        API["Backend REST API (/api/v1/*)"]:::impl
    end

    subgraph SecurityWeb["B. Security & Web Layer (Implemented)"]
        Corr["CorrelationIdFilter"]:::impl
        Rate["LoginRateLimitFilter"]:::impl
        JWT["JwtService (BearerTokenAuth) + Spring Security"]:::impl
        PwdGate["PasswordChangeGateFilter"]:::impl
        Perm["@PreAuthorize(@permissions.has(...))"]:::impl
        Ctrl["33 REST Controllers (163 Endpoints)"]:::impl
        Ex["GlobalExceptionHandler (Uniform ErrorResponse)"]:::impl
    end

    subgraph AppLayer["C. Application Layer (9-Module Monolith + Shared)"]
        IAM["iam (Full)"]:::impl
        ENG["engineering (Full)"]:::impl
        ORD["order (Full + Ph 21.2)"]:::impl
        INT["integration (RM/ECR Full + Gate Stubs)"]:::impl
        EXEC["execution (Machine Master Only)"]:::partial
        VEND["vendor (Vendor Master Only)"]:::partial
        QUAL["quality (Enums Only)"]:::planned
        QCEX["qcexception (Enums Only)"]:::planned
        NOTIF["notification (Empty Package)"]:::planned
        SH["shared (Security, Audit, Cache, Storage, Idempotency)"]:::impl
    end

    subgraph InfraLayer["D. Infrastructure Layer"]
        JDBC["21 Jdbc*Repository / Store Classes (Spring JDBC)"]:::impl
        PG[("PostgreSQL 18 / Neon (HikariCP)")]:::impl
        FW["Flyway V001–V029 (58 Tables)"]:::impl
        CAF["Caffeine Cache (iam only)"]:::impl
        SL["ShedLock 7.12.0 + 6 Scheduled Workers"]:::impl
        R2["Cloudflare R2 (R2FileStoragePort — 20.7 Live Smoke Pending)"]:::partial
        RM["RM / V-SMART (RmHttpClient: FAKE/DISABLED/LIVE)"]:::impl
        ECR["ECR (EcrHttpClient: FAKE/DISABLED/LIVE)"]:::impl
    end

    FE --> API --> Corr --> Rate --> JWT --> PwdGate --> Perm --> Ctrl
    Ctrl -.-> Ex
    Ctrl --> IAM & ENG & ORD & INT & EXEC & VEND
    IAM & ENG & ORD & INT & EXEC & VEND --> SH
    IAM & ENG & ORD & INT & EXEC & VEND --> JDBC --> PG
    FW --> PG
    IAM --> CAF
    SL --> INT & ENG & ORD & IAM
    ENG --> R2
    INT --> RM & ECR

    subgraph Legend
        L1["Implemented"]:::impl
        L2["Master-Data Only / Pending Gate"]:::partial
        L3["Empty / Enums-Only / Planned"]:::planned
    end
```

---

## 6. Module Dependency Diagram & Module-by-Module Inventory

```mermaid
flowchart LR
    classDef full fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef master fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef empty fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    SH["shared (75 files)"]:::full
    IAM["iam (69 files, 6 ctrls, 32 eps)"]:::full
    ENG["engineering (134 files, 11 ctrls, 68 eps)"]:::full
    ORD["order (133 files, 12 ctrls, 42 eps)"]:::full
    INT["integration (108 files, 2 ctrls, 11 eps)"]:::full
    EXEC["execution (18 files, 1 ctrl, 5 eps)"]:::master
    VEND["vendor (14 files, 1 ctrl, 5 eps)"]:::master
    QUAL["quality (6 files, 0 ctrls)"]:::empty
    QCEX["qcexception (8 files, 0 ctrls)"]:::empty
    NOTIF["notification (4 files, 0 ctrls)"]:::empty

    IAM --> SH
    ENG --> SH
    ENG -->|"StorageDeleteOutboxPort"| INT
    ORD --> SH
    ORD -->|"TemplateSelectionService, ProductTemplateSnapshotService"| ENG
    ORD -->|"RmScInboxPort, SizeCardIntakeNotice"| INT
    EXEC --> SH
    VEND --> SH
    INT --> SH
    INT -->|"VendorDcStatus"| VEND
```

### Module-by-Module Inventory

| Module | Purpose | Controllers / Endpoints | Services / Repos | DB Tables Used | Missing Functionality |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`iam`** | Auth, JWT, users, depts, sections, 6 roles, overrides | 6 / 32 | 6 services / 6 `Jdbc*Repository` | `users`, `departments`, `sections`, `roles`, `role_permissions`, `user_roles`, `user_permission_overrides`, `user_sections`, `refresh_tokens` | Frontend IAM UI (Ph 43–44) |
| **`engineering`** | Master data, process templates, apply engine, drawings, storage cleanup | 11 / 68 | 15 services / 10 `Jdbc*Repository` | `units`, `parameters`, `parameter_options`, `checklists`, `checklist_parameters`, `operations`, `operation_*`, `process_templates`, `process_template_steps`, `template_apply_*`, `drawing_documents` | `20.7` live R2 smoke test |
| **`order`** | PO/SC intake, set split, dynamic Excel, RM intake/revisions, piece gen, tolerance read | 12 / 42 | 35+ services / 3 `Jdbc*Repository` | `purchase_orders`, `sc_headers`, `sc_products`, `products`, `sc_revisions`, `import_batches`, `import_records`, `sc_product_*`, `pieces`, `piece_operations`, `piece_events`, `rm_sc_registry`, `rm_intake_attention` | Completion/dispatch engine (Ph 36), `sc_archive_summary` (Ph 36/40), `21.3` Neon gate |
| **`integration`** | RM polling/inbox, ECR outbox dispatcher, `STORAGE_DELETE` outbox, gate stubs | 2 / 11 | 9 services / 5 `Jdbc*Store/Repository` | `rm_inbox_events`, `rm_sync_cursors`, `rm_sync_history`, `outbox_events` | Live RM/ECR smoke tests; wiring `MaterialIssueGate`, `VendorReturnSource`, `qcexception` -> ECR |
| **`execution`** | **Master Data Only** (`MachineController`) + domain enums (`PieceStatus`, `PieceOperationStatus`, `OperatorValueStatus`, `OperatorValueResult`, `DrawingKind`) | 1 / 5 (`MachineController` only) | `MachineService` / `JdbcMachineRepository` | `machines` (active); `pieces`, `piece_operations`, `piece_events`, `operator_values` (written only by `order` Ph 19 / schema-only) | **All operator execution (Ph 25), priority/assignment (Ph 23–24), PM op controls (Ph 33), scheduling (Ph 41)** |
| **`vendor`** | **Master Data Only** (`VendorController`) + `VendorDcStatus` enum | 1 / 5 (`VendorController` only) | `VendorService` / `JdbcVendorRepository` | `vendors` (active); `vendor_dc_trackers` (schema-only) | **Manual & RM vendor DC tracking & return tagging (Ph 34–35)** |
| **`quality`** | **Enums Only** (`MeasurementResult`, `QcInspectionDecision`) | 0 / 0 | 0 / 0 | `qc_inspections`, `measurement_values` (schema-only) | **All blind QC inspection & validation (Ph 26–27)** |
| **`qcexception`** | **Enums Only** (`EcrSyncStatus`, `PmDispositionType`, `QcExceptionStatus`, `QcExceptionType`) | 0 / 0 | 0 / 0 | `qc_exceptions`, `pm_dispositions`, `piece_replacement_lineage` (schema-only) | **All QC decisions, rework, scrap/replacement, ECR exception producer (Ph 28–32)** |
| **`notification`** | **Empty Package** (`package-info.java` only) | 0 / 0 | 0 / 0 | `user_notifications` (schema-only) | **All in-app & SMTP notifications (Ph 37–38)** |
| **`shared`** | Security, JWT, Audit, Caffeine, Error envelope, Storage, Idempotency, ShedLock | 0 / 0 | Core infra services | `files`, `audit_logs`, `shedlock`, `idempotency_keys` | None |

---

## 7. Actual End-to-End Production Process Diagram (Current Backend)

Scenario: **RM sends `PO 120` → `SC 002` → `APG`, `SRG`, `Jig Feet`**.

```mermaid
flowchart TD
    classDef done fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef inprog fill:#dbeafe,stroke:#2563eb,color:#1e3a8a,stroke-width:2px
    classDef notstarted fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    S1["1–2. Receive PO 120 -> SC 002 -> APG, SRG, Jig Feet\n(Manual API or RmPollingScheduler + RmScIntakeWorker)"]:::done
    S3["3–5. Select Product & Process Template -> Snapshot Steps & Params\n(PUT /size-cards/{scId}/products/{scProductId}/template)"]:::done
    S6["6. Designer Uploads Technical Drawings (PDF/PNG/JPG)\n(POST /size-cards/{scId}/drawings — 20.7 Live R2 Pending)"]:::partial
    S7["7–8. Designer Imports 6-Col Dynamic Tolerance .xlsx\n(POST /dynamic-values/import/preview & /commit)"]:::done
    S9["9. Read Tolerance Values via Phase 21 APIs\n(GET .../tolerances — 21.3 Neon Gate Pending)"]:::inprog
    S10["10–11. Start SC Production & Generate Serialized Pieces + Ops\n(POST /size-cards/{scId}/start -> PieceGenerationService)"]:::done
    S12["12–23. Material Gate -> PM Schedule -> Operator Exec -> QC -> Rework/ECR -> Vendor -> Packing -> Dispatch -> Delivered\n(NOT IMPLEMENTED — Phases 22–36)"]:::notstarted

    S1 --> S3 --> S6 --> S7 --> S9 --> S10 --> S12

    subgraph Legend
        LG["Implemented (Green)"]:::done
        LY["Partial / Pending Verification (Yellow)"]:::partial
        LB["In Progress (Blue)"]:::inprog
        LGR["Not Started / Deferred (Grey)"]:::notstarted
    end
```

---

## 8. Future Intended Production Process Diagram (23-Step Full Lifecycle)

```mermaid
flowchart LR
    classDef done fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef inprog fill:#dbeafe,stroke:#2563eb,color:#1e3a8a,stroke-width:2px
    classDef notstarted fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    subgraph Implemented["Operational Today (Phases 13–21.2)"]
        A1["1-2. PO/SC Intake"]:::done --> A2["3-5. Template Select"]:::done --> A3["6. Drawings (20.7 R2)"]:::partial --> A4["7-8. Dynamic .xlsx"]:::done --> A5["9. Read Tolerances (21.3)"]:::inprog --> A6["10-11. Start & Piece Gen"]:::done
    end

    subgraph PlannedExec["Planned Execution & Quality (Phases 22–36)"]
        B1["12. Material Gate (Ph 22)"]:::notstarted --> B2["13. PM Schedule & Assign (Ph 23-24)"]:::notstarted --> B3["14. Operator Exec (Ph 25)"]:::notstarted --> B4["15. Tolerance Validation (Ph 26)"]:::notstarted --> B5["16. Blind QC (Ph 27)"]:::notstarted
        B5 --> B6["17. PM Disposition / Rework / Scrap / ECR (Ph 28-32)"]:::notstarted
        B3 --> B7["18. Vendor DC Tracking (Ph 34-35)"]:::notstarted --> B5
        B5 --> B8["19-23. Complete -> Final QC -> Pack -> Dispatch -> Deliver (Ph 36)"]:::notstarted
    end

    A6 --> B1
```

---

## 9. Phase 21 Detailed Flow

```mermaid
flowchart TD
    classDef done fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef inprog fill:#dbeafe,stroke:#2563eb,color:#1e3a8a,stroke-width:2px
    classDef dropped fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    subgraph Prereqs["Prerequisites (Completed)"]
        P17["Phase 17 (V025): 6-Col Dynamic .xlsx Import"]:::done
        P19["Phase 19 (V028): Piece & PieceOperation Generation"]:::done
        P20["Phase 20 (V029): Drawing Storage (R2/Local)"]:::done
    end

    subgraph Ph21_1["Phase 21.1: Alignment & Po Decisions (Completed)"]
        D1["Q21-1: No PM pre-start approval (Ph 17 Excel is final)"]:::done
        D2["Q21-2: PDF is reference-only (no extraction)"]:::done
        D3["Q21-3: Post-start revisions deferred after Ph 27"]:::done
        D4["Q21-4: Ph 17 preview/commit is Designer verify"]:::done
        D5["Q21-5: All 6 roles read via SC_STATUS_VIEW"]:::done
    end

    subgraph Ph21_2["Phase 21.2: Tolerance Read API (Completed)"]
        C1["TolerancesReadController\n- GET /size-cards/{scId}/products/{scProductId}/tolerances\n- GET /piece-operations/{pieceOperationId}/tolerances"]:::done
        S1["TolerancesReadService & TolerancesReadMapper"]:::done
        R1["JdbcOrderRepository (5 queries, <=3 SQL/req)"]:::done
        T1["Offline Tests: Mapper, Service, Security, ArchUnit (Green)"]:::done
    end

    subgraph Ph21_3["Phase 21.3: Gate Verification (Pending)"]
        G1["Run TolerancesReadIntegrationTests (Neon)"]:::inprog
        G2["Run TolerancesReadVolumeTests (16x150x15)"]:::inprog
        G3["Regression Suite + 21.3 Gate Report + MASTER_PHASE_LIST.md"]:::inprog
    end

    P17 & P19 & P20 --> Ph21_1 --> Ph21_2 --> Ph21_3
```

---

## 10. API Development Inventory (33 Controllers / 163 Endpoints)

| Module | Controller | Base Path | Endpoints | Capability | Status | Test Coverage |
| :--- | :--- | :--- | :---: | :--- | :--- | :--- |
| `iam` | `AuthController` | `/api/v1/auth` | 5 | Login, refresh, logout, change-password, me | COMPLETED | `Auth*IntegrationTests` |
| `iam` | `DepartmentController` | `/api/v1/departments` | 5 | Department CRUD & status | COMPLETED | `DepartmentAndSection*Tests` |
| `iam` | `SectionController` | `/api/v1/sections` | 5 | Section CRUD & status | COMPLETED | `DepartmentAndSection*Tests` |
| `iam` | `UserController` | `/api/v1/users` | 9 | User CRUD, status, reset-pwd, unlock, role, sections | COMPLETED | `User*Tests` |
| `iam` | `RoleController` | `/api/v1` | 3 | Roles list/detail, permission catalog | COMPLETED | `Phase10HardeningTests` |
| `iam` | `UserAccessController` | `/api/v1/users/{id}` | 5 | Module access & permission overrides | COMPLETED | `UserAccessControllerSecurityTests` |
| `engineering` | `UnitController` | `/api/v1/units` | 5 | Unit master data CRUD | COMPLETED | `Units*Tests` |
| `engineering` | `ParameterController` | `/api/v1/parameters` | 5 | Parameter master data CRUD | COMPLETED | `Parameters*Tests` |
| `engineering` | `ParameterOptionController` | `/api/v1/parameters/{id}/options` | 5 | Parameter options CRUD & reorder | COMPLETED | `ParametersIntegrationTests` |
| `engineering` | `ChecklistController` | `/api/v1/checklists` | 5 | Checklist master data CRUD | COMPLETED | `Checklists*Tests` |
| `engineering` | `ChecklistParameterController` | `/api/v1/checklists/{id}/parameters` | 4 | Checklist parameter links & reorder | COMPLETED | `ChecklistsIntegrationTests` |
| `engineering` | `OperationController` | `/api/v1/operations` | 5 | Operation master data CRUD | COMPLETED | `Operations*Tests` |
| `engineering` | `OperationLinkController` | `/api/v1/operations/{id}` | 11 | Operation checklists, params, machines links | COMPLETED | `OperationsIntegrationTests` |
| `engineering` | `ProcessTemplateController` | `/api/v1/process-templates` | 15 | Template CRUD, lifecycle, clone, steps | COMPLETED | `ProcessTemplates*Tests` |
| `engineering` | `ProcessTemplateApplyController` | `/api/v1/process-templates/{id}` | 4 | Apply preview, apply, reports | COMPLETED | `TemplateApply*Tests` |
| `engineering` | `DrawingController` | `/api/v1` | 6 | Drawing upload, list, replace, delete, link, content | PARTIAL (`20.7` R2) | `DrawingApiIntegrationTests`, `DrawingRbac*` |
| `engineering` | `StorageCleanupAdminController` | `/api/v1/admin/storage/cleanup` | 3 | `STORAGE_DELETE` outbox status, DLQ, retry | COMPLETED | `StorageCleanup*Tests` |
| `execution` | `MachineController` | `/api/v1/machines` | 5 | Machine master data CRUD only | COMPLETED | `Machines*Tests` |
| `vendor` | `VendorController` | `/api/v1/vendors` | 5 | Vendor master data CRUD only | COMPLETED | `Vendors*Tests` |
| `order` | `PurchaseOrderController` | `/api/v1/purchase-orders` | 4 | PO create, list, detail, cancel | COMPLETED | `OrderIntakeIntegrationTests` |
| `order` | `SizeCardController` | `/api/v1/size-cards` | 6 | SC create, list, detail, readiness, start, cancel | COMPLETED | `OrderIntake*`, `PieceGeneration*` |
| `order` | `SizeCardProductController` | `/api/v1/size-cards/{scId}/products` | 4 | Add, update, delete, convert-to-set | COMPLETED | `OrderIntake*`, `RmAttention*` |
| `order` | `ProductResolveController` | `/api/v1/products` | 2 | Resolve product, update `is_extension` | COMPLETED | `OrderIntake*`, `PieceGenerationHardening*` |
| `order` | `ProductTemplateSelectionController` | `/api/v1/size-cards/{scId}/products/{id}` | 2 | List selectable templates, select template | COMPLETED | `ProductTemplateSelectionIntegrationTests` |
| `order` | `DynamicValuesImportController` | `/api/v1/dynamic-values/import` | 3 | Download `.xlsx` template, preview, commit | COMPLETED | `DynamicValuesImport*Tests` |
| `order` | `DynamicValuesImportHistoryController` | `/api/v1/dynamic-values/imports` | 3 | Import batch list, detail, errors CSV | COMPLETED | `DynamicValuesImportHistory*Tests` |
| `order` | `RmIntakeController` | `/api/v1/rm-intake` | 3 | Intake status, available SCs, on-demand import | COMPLETED | `RmOnDemandImportIntegrationTests` |
| `order` | `RmAttentionController` | `/api/v1/rm-intake/attention` | 6 | Attention list, summary, detail, dismiss/resolve/re-eval | COMPLETED | `RmAttentionAndConvertToSetIntegrationTests` |
| `order` | `RmRevisionController` | `/api/v1/size-cards/{scId}/rm-revisions` | 4 | Revision list, detail, acknowledge, dismiss | COMPLETED | `RmScRevisionAndAbsenceIntegrationTests` |
| `order` | `PieceReadController` | `/api/v1` | 3 | Product pieces, piece detail, SC pieces summary | COMPLETED | `PieceRead*Tests` |
| `order` | `TolerancesReadController` | `/api/v1` | 2 | Product tolerances & piece-op tolerances | IN PROGRESS (`21.2`) | Offline tests green (`21.3` Neon pending) |
| `integration` | `RmSyncAdminController` | `/api/v1/admin/integrations/rm` | 6 | RM status, runs, inbox, manual refresh | COMPLETED | `RmSyncAdmin*Tests` |
| `integration` | `EcrOutboxAdminController` | `/api/v1/admin/integrations/ecr` | 5 | ECR status, outbox list/detail, retry, resolve | COMPLETED | `EcrOutboxAdmin*Tests` |

- **Planned / NOT IMPLEMENTED APIs (0 endpoints):** Material gate (Ph 22), PM priority & assignment (Ph 23–24), Operator execution (Ph 25–26), Blind QC & dispositions (Ph 27–30), Replacement release & PM op controls (Ph 32–33), Vendor DC tracking (Ph 34–35), Completion/dispatch (Ph 36), Notifications (Ph 37–38), Dashboard/Reports/Scheduling/Reconciliation (Ph 39–42).

---

## 11. Database Architecture Diagram (`V001`–`V029`, 58 Tables)

```mermaid
flowchart TB
    classDef active fill:#dcfce7,stroke:#16a34a,color:#14532d
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12
    classDef schemaOnly fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    FW["Flyway V001–V029 (PostgreSQL 18 / Neon)"] --> DB[("58 Migrated Tables\n+ trg_operator_values_immutable + purge_sc()")]

    DB --> IAM_T["IAM (9 Active)\nusers, roles, role_permissions, departments,\nsections, user_roles, user_permission_overrides,\nuser_sections, refresh_tokens"]:::active
    DB --> ENG_T["Engineering Master (12 Active)\nunits, parameters, parameter_options, checklists,\nchecklist_parameters, operations, operation_*,\nprocess_templates, process_template_steps,\ntemplate_apply_reports, template_apply_report_items"]:::active
    DB --> ORD_T["Order & Intake (14 Active)\npurchase_orders, sc_headers, sc_products, products,\nsc_revisions, import_batches, import_records,\nsc_product_template_steps, sc_product_step_parameters,\nsc_product_dynamic_values, drawing_documents,\nfiles, rm_sc_registry, rm_intake_attention"]:::active
    DB --> INT_T["Integration & Shared (7 Active)\nrm_inbox_events, rm_sync_cursors, rm_sync_history,\noutbox_events, audit_logs, shedlock, idempotency_keys"]:::active
    DB --> PART_T["Partial (4 Tables)\npieces, piece_operations, piece_events (Ph 19 gen only),\nsc_product_node_statuses (DESIGN node + Ph 21.2 read)"]:::partial
    DB --> PLAN_T["Schema-Only / No Business Workflow (12 Tables)\noperator_values (V007), qc_inspections, measurement_values (V008),\nqc_exceptions, pm_dispositions, piece_replacement_lineage (V009),\nvendor_dc_trackers (V010), user_notifications (V011),\nsc_archive_summary (V005), + machines/vendors (master only)"]:::schemaOnly
```

> **Note:** Persistent Neon `public` schema was noted at `V017` during Phase 19/20 gate reports; `V018`–`V029` are verified on isolated Neon test schemas and CI `postgres:18`.

---

## 12. Background Jobs and Integrations

| Component | Schedule / Lock | Mode Support | Status |
| :--- | :--- | :--- | :--- |
| `RmPollingScheduler` | `@Scheduled` `PT5M` | `FAKE` / `DISABLED` / `LIVE` | Implemented (Ph 13) |
| `RmScIntakeWorker` | `@Scheduled` `PT30S` | Processes `rm_inbox_events` | Implemented (Ph 18) |
| `RmRawPayloadRetentionJob` | `@Scheduled` + `@SchedulerLock` | Retention cleanup | Implemented (Ph 13) |
| `EcrOutboxScheduler` (`EcrOutboxDispatcher`) | `@Scheduled` `PT10S` + `@SchedulerLock` | `FAKE` / `DISABLED` / `LIVE`, `SKIP LOCKED` | Implemented (Ph 14) |
| `StorageDeleteScheduler` (`StorageDeleteDispatcher`) | Dedicated single-thread pool, `PT5S` | `DISABLED` / `LOCAL` / `R2` | Implemented (Ph 20; `20.7` live R2 pending) |
| `RefreshTokenCleanupJob` & `ExcelImportPreviewCleanupJob` | `@Scheduled` + `@SchedulerLock` | Token & preview cleanup | Implemented (Ph 9, 17) |
| `MaterialIssueGate` & `VendorReturnSource` | N/A | `Disabled*` / `Fake*` / `Live*` stubs | **Stubs only (Ph 22, 35)** |

---

## 13. Security Architecture

- **Filter Chain (`SecurityConfig.java`):** `CorrelationIdFilter` → `LoginRateLimitFilter` → `BearerTokenAuthenticationFilter` (`JwtService` HS256/OAuth2 Resource Server) → `PasswordChangeGateFilter` (blocks APIs until `must_change_password` is cleared).
- **Authorization:** Stateless JWT + `@EnableMethodSecurity` with `@PreAuthorize("@permissions.has('...')")` backed by `PermissionCatalog` (39 permissions across 14 modules), 6 fixed roles (`ADMIN`, `PM`, `DESIGNER`, `OPERATOR`, `QC`, `MANAGEMENT`), and per-user module/permission overrides.
- **Data Protection:** XXE-hardened Apache POI (`DynamicValuesExcelParser`), CSV formula sanitization (`CsvFormulaSanitizer`), magic-byte validation (`FileContentValidator`), `X-Content-Type-Options: nosniff` on drawing content, and `AuditRedactor` on `audit_logs`.

---

## 14. Testing, Technology Stack & CI/CD Status

| Stack / Infra Item | Planned | Actual Verified Implementation |
| :--- | :--- | :--- |
| **Java / Spring Boot / Maven** | Java 21 | **Java 25 LTS** / **Spring Boot 4.2.0** / **Maven 3.9.9** (`mvnw`) |
| **Data Access / Pool / Migrations** | Spring JDBC, HikariCP, Flyway | **Spring JDBC** (`Jdbc*Repository`), **HikariCP**, **Flyway `V001`–`V029`** (`spring-boot-starter-data-jpa` only for `@MappedSuperclass`) |
| **Cache / Scheduling / Excel / R2** | Caffeine, ShedLock, POI, R2 | **Caffeine** (`iam` only), **ShedLock 7.12.0**, **POI 5.3.0**, **AWS SDK v2 `s3` 2.31.0** |
| **CI/CD & Render** | GitHub Actions + Render | `ci.yml` runs backend (`postgres:18`, `./mvnw -B clean verify`), frontend (`typecheck` + `build`), and Docker smoke test. `render.yaml` deploys **backend `staging` & `prod` only** (no frontend service). |
| **Test Suite** | Unit, Integration, E2E | **172 backend test files** (including 3 ArchUnit suites + volume drills). Offline & ArchUnit tests for Ph 21.2 verified green; `21.3` Neon gate & `20.7` live R2 pending; **0 Playwright E2E tests**. |

---

## 15. Frontend Development Status

- **Dependencies (`frontend/package.json`):** React `^19.0.0`, TypeScript `~5.7.2`, Vite `^6.2.0`, Tailwind CSS `^4.0.0`.
- **Actual Code (`frontend/src/`):** Only `app/App.tsx` (a static starter card), `main.tsx`, `lib/env.ts`, `styles/index.css`, and empty `features/{engineering,execution,iam,integration,notification,order,qcexception,quality,vendor}/index.ts` placeholders.
- **Status:** **0% feature UI** (all role screens & API integration deferred to Phases 43–44).

---

## 16. Outstanding Work and Technical Gaps

1. **Phase 21.3 Gate:** Execute `TolerancesReadIntegrationTests` and `TolerancesReadVolumeTests` against Neon (`REQUIRE_DB_TESTS=true`).
2. **Phase 20.7 Live R2 Smoke Test:** Verify real Cloudflare R2 upload, presigned URL download, and `STORAGE_DELETE` cleanup.
3. **Neon `public` Schema Migration:** Promote persistent Neon `public` schema beyond `V017` to `V029` when deploying backend features.
4. **Core Shop-Floor & Quality Gap (Phases 22–42):** Zero operational endpoints for material gate, PM scheduling/assignment, operator execution, blind QC, rework/scrap, vendor DC tracking, completion/dispatch, notifications, dashboards, and reports.
5. **Frontend & Render Frontend Gap (Phases 43–44, 49):** No React role pages, no OpenAPI client, no Render frontend deployment configuration.

---

## 17. Next Development Roadmap: Phase 21–51

1. **Immediate (Close Phases 20 & 21):** Run `21.3` Neon gate -> run `20.7` live R2 smoke test -> update `MASTER_PHASE_LIST.md`.
2. **Production Readiness & Assignment (Phases 22–24):** Material-issued gate (`22`), PM daily priority list (`23`), work assignment & worklists (`24`).
3. **Shop-Floor Execution & QC (Phases 25–36):** Operator execution (`25`), tolerance validation (`26`), blind QC (`27`, unlocking post-start tolerance revisions), QC decisions/rework/scrap/ECR/replacement gate (`28–32`), PM op controls (`33`), vendor DC tracking (`34–35`), completion & dispatch (`36`).
4. **Notifications, Analytics & Frontend (Phases 37–44):** In-app/SMTP notifications (`37–38`), dashboard/reports/scheduling/reconciliation (`39–42`), React role pages & API client (`43–44`).
5. **Hardening, Release & Analytics (Phases 45–51):** Security/load/Playwright E2E (`45–47`), runbooks/guides (`48`), Render frontend + backup automation (`49`), monitoring (`50`), MERC/Velan Dashboard read access (`51`).
