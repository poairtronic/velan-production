# 51-Phase Development Status Audit

**Audit Date:** 2026-12-07  
**Authoritative Roadmap:** [`docs/MASTER_PHASE_LIST.md`](../MASTER_PHASE_LIST.md) & [`docs/phase-1/15_Application_Master_Plan.md`](../phase-1/15_Application_Master_Plan.md)  
**Verification Basis:** Direct inspection of `backend/src/main/java`, `backend/src/main/resources/db/migration` (`V001`–`V029`), `backend/src/test/java` (172 test files), `frontend/src`, `.github/workflows`, `render.yaml`, and live test execution (`ModuleBoundaryTests`, `LayeringTests`, `EntityRulesTests`, `TolerancesRead*Tests`).

---

## 1. Visual Roadmaps & Progress Flowcharts

### 1.1 Complete 51-Phase Roadmap Flowchart

```mermaid
flowchart LR
    classDef done fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef inprog fill:#dbeafe,stroke:#2563eb,color:#1e3a8a,stroke-width:2px
    classDef notstarted fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-width:1px

    subgraph A["Stage A: Planning"]
        P1["1. Req Analysis"]:::done --> P2["2. System Design"]:::done --> P3["3. Standards & Spec"]:::done
    end

    subgraph B["Stage B: Foundation"]
        P4["4. Create Project"]:::done --> P5["5. Modular Monolith"]:::done --> P6["6. Configuration"]:::done --> P7["7. DB & Flyway V001-V017"]:::done --> P8["8. Backend Foundation"]:::done
    end

    subgraph C["Stage C: Security & Master Data"]
        P9["9. Auth & JWT"]:::done --> P10["10. Users & RBAC (incl. 11)"]:::done --> P12["12. Master Data"]:::done
    end

    subgraph D["Stage D: Integration"]
        P13["13. RM Read Connector"]:::done
        P14["14. ECR Sender"]:::done
    end

    subgraph E["Stage E: Production Core"]
        P15["15. Process Templates"]:::done --> P16["16. SC Manual Intake"]:::done --> P17["17. Dynamic Excel & Set Split"]:::done --> P18["18. RM SC Intake"]:::done --> P19["19. Piece Generation"]:::done --> P20["20. Files & Drawings (20.7 R2 pending)"]:::partial --> P21["21. Dynamic Tolerance (Read API)"]:::inprog --> P22["22. Material Gate"]:::notstarted --> P23["23. PM Daily Priority"]:::notstarted --> P24["24. Work Assignment"]:::notstarted
    end

    subgraph F["Stage F: Execution & Quality"]
        P25["25. Operator Execution"]:::notstarted --> P26["26. Tolerance Validation"]:::notstarted --> P27["27. QC Module"]:::notstarted --> P28["28. QC Decision"]:::notstarted --> P29["29. Rework / Extra Op"]:::notstarted --> P30["30. Rejection & Restart"]:::notstarted --> P31["31. ECR Exception"]:::notstarted --> P32["32. Replacement Gate"]:::notstarted
        P25 --> P33["33. PM Op Controls"]:::notstarted
        P25 --> P34["34. Vendor Manual"]:::notstarted --> P35["35. Vendor RM"]:::notstarted
        P27 --> P36["36. Completion Engine"]:::notstarted
    end

    subgraph G["Stage G: Management & UI"]
        P37["37. Notifications"]:::notstarted --> P38["38. Email"]:::notstarted
        P36 --> P39["39. Dashboard"]:::notstarted --> P40["40. Reports & 9AM"]:::notstarted --> P41["41. Scheduling & Forecast"]:::notstarted
        P35 --> P42["42. Reconciliation"]:::notstarted --> P43["43. Frontend Role Pages"]:::notstarted --> P44["44. Frontend API Wiring"]:::notstarted
    end

    subgraph H["Stage H & I: Quality, Release & Analytics"]
        P44 --> P45["45. Security Hardening"]:::notstarted --> P47["47. Full Testing"]:::notstarted --> P48["48. Docs & Guides"]:::notstarted
        P44 --> P46["46. Performance Tuning"]:::notstarted --> P47 --> P49["49. CI/CD & Render"]:::notstarted --> P50["50. Monitoring"]:::notstarted --> P51["51. MERC & Velan Dashboard"]:::notstarted
    end

    A --> B --> C --> D --> E --> F --> G --> H

    subgraph Legend
        L1["COMPLETED"]:::done
        L2["PARTIALLY COMPLETED"]:::partial
        L3["IN PROGRESS"]:::inprog
        L4["NOT STARTED"]:::notstarted
    end
```

### 1.2 Phases 1–20 Implementation Progress Flowchart

```mermaid
flowchart TD
    classDef done fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef merged fill:#e0e7ff,stroke:#4f46e5,color:#312e81,stroke-width:2px

    P1_3["Phases 1–3: BRD, SRS, Architecture, Standards (docs/phase-1..3)"]:::done
    P4_6["Phases 4–6: Java 25 / Spring Boot 4.2.0 / React 19 Scaffold / Env Profiles"]:::done
    P7_8["Phases 7–8: V001–V017 Schema, Error Envelope, Audit, Caffeine, Security Core, CI"]:::done
    P9["Phase 9: Auth, Lockout, Refresh Token Rotation (V018)"]:::done
    P10_11["Phase 10 + 11 (Merged): 6 Roles, 39 Permissions, Users/Depts/Sections/Overrides"]:::done
    P11_Note["Phase 11 RBAC Merged into Phase 10 (V014)"]:::merged
    P12["Phase 12: Units, Parameters, Checklists, Operations, Machines, Vendors (V019–V020)"]:::done
    P13["Phase 13: RM Read Connector, FAKE/DISABLED/LIVE, Inbox & Retention (V021)"]:::done
    P14["Phase 14: ECR Sender, Outbox Dispatcher, ShedLock, DLQ (V022)"]:::done
    P15["Phase 15: Process Templates, Steps, Apply Engine, Clone (V023)"]:::done
    P16["Phase 16: Manual PO/SC/Product Intake, Template Selection, Start/Cancel (V024)"]:::done
    P17["Phase 17: Set Split (hm/lm), 16-Product Cap, 6-Col Dynamic Excel Import (V025)"]:::done
    P18["Phase 18: RM SC Sync Worker, Revisions, Attention Queue, On-Demand Import (V026–V027)"]:::done
    P19["Phase 19: Piece Generation, Serial Formatter, Cancel Cascade, Piece Read API (V028)"]:::done
    P20["Phase 20: R2 Adapter, Drawing API, STORAGE_DELETE Outbox (V029) — 20.7 Live R2 Test Pending"]:::partial

    P1_3 --> P4_6 --> P7_8 --> P9 --> P10_11 --> P12
    P10_11 -.-> P11_Note
    P12 --> P13 & P14 & P15
    P15 --> P16 --> P17 --> P18 --> P19 --> P20

    subgraph Legend
        LD["COMPLETED"]:::done
        LP["PARTIALLY COMPLETED"]:::partial
        LM["MERGED"]:::merged
    end
```

### 1.3 Phases 22–51 Planned Development Flow

```mermaid
flowchart TD
    classDef notstarted fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-width:1px
    classDef inprog fill:#dbeafe,stroke:#2563eb,color:#1e3a8a,stroke-width:2px

    P21["Phase 21 Gate (In Progress)"]:::inprog
    P22["22. Material-Issued Gate (RM + Override)"]:::notstarted
    P23["23. PM Daily Priority List"]:::notstarted
    P24["24. Work Assignment & Worklists"]:::notstarted
    P25["25. Operator Execution Grid"]:::notstarted
    P26["26. Tolerance Validation Engine"]:::notstarted
    P27["27. Blind QC Module"]:::notstarted
    P28["28. QC Decision & PM Disposition"]:::notstarted
    P29["29. Extra Process & Rework"]:::notstarted
    P30["30. Rejection & Replacement"]:::notstarted
    P31["31. ECR Exception Outbox"]:::notstarted
    P32["32. Replacement Release Gate"]:::notstarted
    P33["33. PM Operation Controls"]:::notstarted
    P34_35["34–35. Vendor Tracking (Manual & RM)"]:::notstarted
    P36["36. Completion & Dispatch Engine"]:::notstarted
    P37_38["37–38. In-App & Email Notifications"]:::notstarted
    P39_42["39–42. Dashboard, 9AM Report, Scheduling, Reconciliation"]:::notstarted
    P43_44["43–44. React Role UI & API Integration"]:::notstarted
    P45_50["45–50. Hardening, Load Test, E2E, Docs, Prod Deploy, Monitoring"]:::notstarted
    P51["51. MERC & Velan Dashboard Read Access"]:::notstarted

    P21 --> P22 & P23
    P23 --> P24
    P22 & P24 --> P25 --> P26 --> P27 --> P28
    P28 --> P29 & P30
    P29 & P30 --> P31 --> P32
    P25 --> P33 & P34_35
    P27 & P34_35 --> P36 --> P37_38 & P39_42 --> P43_44 --> P45_50 --> P51

    subgraph Legend
        LI["IN PROGRESS"]:::inprog
        LN["NOT STARTED"]:::notstarted
    end
```

---

## 2. Detailed 51-Phase & Subtask Audit Table

> **Statuses:** `COMPLETED` | `PARTIALLY COMPLETED` | `IN PROGRESS` | `NOT STARTED` | `BLOCKED` | `NEEDS VERIFICATION`

| Phase | Module | Subtask | Implementation Evidence | Backend Status | Database Status | API Status | Test Status | Remaining Work |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **1** | Planning | 1.1–1.4 BRD, SRS, Scope, Feature List, User Stories, Role Matrix, Workflows, Business Rules, Master Plan | `docs/phase-1/00_DECISION_LOG.md` through `15_Application_Master_Plan.md`, `docs/updates/` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | None |
| **2** | Planning | 2.1–2.6 System architecture, domain model, state machines, ERD | `docs/phase-2/` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | None |
| **3** | Planning | 3.1–3.7 Coding, API, DB, security, testing standards | `docs/phase-3/` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | None |
| **4** | Foundation | 4.1–4.2 Backend Spring Boot project (`pom.xml`: Spring Boot 4.2.0, **Java 25** — drifted from planned Java 21) | `backend/pom.xml`, `VelanProductionApplication.java` | COMPLETED | N/A | N/A | COMPLETED | None (Java 25 documented in `MASTER_PHASE_LIST.md`) |
| **4** | Foundation | 4.3 Frontend React/Vite/Tailwind starter | `frontend/package.json`, `frontend/src/app/App.tsx` (starter card only) | N/A | N/A | N/A | COMPLETED | Actual UI pages deferred to Phases 43–44 |
| **4** | Foundation | 4.4–4.7 Neon Postgres connectivity, Docker, initial CI | `NeonConnectivityTests.java`, `backend/Dockerfile`, `docker-compose.yml` | COMPLETED | COMPLETED | N/A | COMPLETED | None |
| **5** | Foundation | 5.1–5.4 9-module monolith packages + `shared`, ArchUnit rules | `com.velan.production.{iam,order,engineering,execution,quality,qcexception,vendor,notification,integration,shared}`, `ModuleBoundaryTests`, `LayeringTests`, `EntityRulesTests` | COMPLETED | N/A | N/A | COMPLETED | `quality`, `qcexception`, `notification` contain only `package-info.java`/enums until Phases 27–38 |
| **6** | Foundation | 6.1–6.4 Profiles (`local`, `local-db`, `staging`, `prod`, `test`), `@ConfigurationProperties`, `.env.example` | `application*.yml`, `AppProperties`, `DatabaseProperties`, `SecurityProperties`, `.env.example` | COMPLETED | N/A | N/A | COMPLETED | None |
| **7** | Foundation | 7.1–7.7 Core schema Flyway migrations `V001`–`V017`, `EnumToDatabaseTests` | `V001`–`V017` (49 initial tables + constraint normalization + role/permission seeds `V014`), `MigrationTests`, `EnumToDatabaseTests` | COMPLETED | COMPLETED | N/A | COMPLETED | Note: Persistent Neon `public` schema noted at `V017`; `V018`–`V029` verified on isolated test schemas & CI Postgres 18 |
| **8** | Foundation | 8.1–8.4 Error envelope, Correlation ID, OpenAPI, Health probes | `GlobalExceptionHandler`, `ErrorResponse`, `CorrelationIdFilter`, `OpenApiTests`, `HealthProbesTests` | COMPLETED | N/A | COMPLETED | COMPLETED | None |
| **8** | Foundation | 8.5–8.7 Security core, Audit logging, Caffeine Cache, ShedLock, Idempotency | `SecurityConfig`, `JwtService`, `AuditService`, `CacheConfig`, `CacheInvalidator`, `SchedulingConfig`, `IdempotencyService` | COMPLETED | COMPLETED | N/A | COMPLETED | None |
| **8** | Foundation | 8.8–8.10 Storage ports, Integration stubs, CI/CD & `render.yaml` | `FileStoragePort`, `LocalDiskFileStorage`, `InMemoryFileStorage`, `Disabled*` stubs, `.github/workflows/ci.yml`, `render.yaml` | COMPLETED | N/A | N/A | COMPLETED | `render.yaml` covers backend only; frontend Render service pending Phase 49 |
| **9** | `iam` | 9.1–9.5 Login, password policy, JWT/refresh token rotation, lockout, rate limit, `V018` | `AuthController`, `AuthService`, `JdbcAuthRepository`, `LoginRateLimitFilter`, `PasswordChangeGateFilter`, `RefreshTokenCleanupJob`, `V018` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | Frontend login UI deferred to Phases 43–44 |
| **10** | `iam` | 10.1–10.5 Departments, Sections, Users CRUD, password reset/unlock, Roles & Per-User Module/Permission overrides (absorbs **Phase 11 RBAC**) | `DepartmentController`, `SectionController`, `UserController`, `RoleController`, `UserAccessController`, `V002`, `V014` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | Frontend IAM UI deferred to Phases 43–44 |
| **11** | `iam` | RBAC (6 fixed roles & per-user overrides) | Merged into Phase 10 (`V014`, `PermissionCatalog`, `RoleController`, `UserAccessController`) | COMPLETED | COMPLETED | COMPLETED | COMPLETED | Merged — no separate work |
| **12** | `engineering`, `execution`, `vendor` | 12.1–12.7 Units, Parameters, Parameter Options, Checklists, Machines, Vendors, Operations & Links (`V019`–`V020`) | `UnitController`, `ParameterController`, `ParameterOptionController`, `ChecklistController`, `ChecklistParameterController`, `OperationController`, `OperationLinkController`, `MachineController`, `VendorController` + services & `Jdbc*Repository` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | Note: Master data repos do not use `@Cacheable` (only `departments`/`sections`/`roles` do); frontend UI deferred |
| **13** | `integration` | 13.1–13.7 RM Read Connector (`FAKE`/`DISABLED`/`LIVE`), `RmHttpClient`, `RmInboxService`, `RmPollingScheduler`, `RmRawPayloadRetentionJob`, Admin APIs (`V021`) | `RmSyncAdminController`, `RmSyncService`, `RmHttpClient`, `FakeSizeCardIntakeSource`, `JdbcRmInboxRepository`, `V021` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | Live RM credentials/endpoint smoke test against real RM environment when available |
| **14** | `integration` | 14.1–14.7 ECR Sender (`FAKE`/`DISABLED`/`LIVE`), `EcrHttpClient`, `EcrOutboxDispatcher` (ShedLock + `SKIP LOCKED`), Retry/DLQ, Admin APIs (`V022`) | `EcrOutboxAdminController`, `EcrOutboxAdminService`, `EcrOutboxDispatcher`, `EcrHttpClient`, `EcrRequestMapper`, `JdbcOutboxEventStore`, `V022` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | Live ECR endpoint smoke test when available |
| **15** | `engineering` | 15.1–15.6 Process Templates, Steps CRUD, Clone, Activate/Deactivate/Reactivate, Locked-Prefix Apply Preview & Apply Engine, Startability & Usage (`V023`) | `ProcessTemplateController`, `ProcessTemplateApplyController`, `ProcessTemplateService`, `TemplateApplyService`, `JdbcProcessTemplateRepository`, `JdbcTemplateApplyRepository`, `V023` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | None |
| **16** | `order` | 16.1–16.6 Manual PO/SC/Product intake, Product Resolve, Template Selection per product, Start Production (`DRAFT_INTAKE` -> `ACTIVE`), Admin Cancel (`V024`) | `PurchaseOrderController`, `SizeCardController`, `SizeCardProductController`, `ProductResolveController`, `ProductTemplateSelectionController`, `SizeCardService`, `JdbcOrderRepository`, `V024` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | None |
| **17** | `order` | 17.1–17.7 Set Product Splitter (`hm`/`lm`), 16-product cap, `is_extension` flag, 6-column Dynamic Interval Values `.xlsx` template/preview/commit/history/CSV error export (`V025`) | `DynamicValuesImportController`, `DynamicValuesImportHistoryController`, `SetProductSplitter`, `DynamicValuesExcelParser`, `DynamicValuesImportCommitService`, `JdbcImportBatchRepository`, `V025` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | None (SC/PO Excel import intentionally dropped per Po 2026-12-02) |
| **18** | `order`, `integration` | 18.1–18.6 RM SC Intake Worker (`RmScIntakeWorker`), `LEGACY`/`V1` mappers, `rm_sc_registry`, Attention Queue, `convert-to-set`, Diff-based `sc_revisions`, Absence flagging, On-demand import (`V026`–`V027`) | `RmIntakeController`, `RmAttentionController`, `RmRevisionController`, `RmScIntakeService`, `RmScRevisionService`, `RmAttentionService`, `RmOnDemandImportService`, `JdbcRmIntakeRepository`, `V026`–`V027` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | None |
| **19** | `order` | 19.1–19.7 Piece Generation (`PieceGenerationPlanner`, `PieceGenerationService`, 500-row chunked inserts), `PieceSerialFormatter`, `startProduction` wiring, `selectTemplate`/extension guards, Cancel cascade, Piece Read API (`V028`) | `PieceReadController`, `PieceReadService`, `PieceGenerationService`, `PieceGenerationPlanner`, `PieceSerialFormatter`, `JdbcOrderRepository`, `V028` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | None |
| **20** | `engineering`, `integration`, `shared` | 20.1–20.6b R2 Adapter (`R2FileStoragePort`), `FileContentValidator`, `StorageKeyBuilder`, `DrawingController`/`DrawingService`/`JdbcDrawingRepository`, `STORAGE_DELETE` outbox dispatcher & admin retry API (`V029`) | `DrawingController`, `StorageCleanupAdminController`, `DrawingService`, `StorageDeleteDispatcher`, `StorageDeleteScheduler`, `R2FileStoragePort`, `JdbcDrawingRepository`, `JdbcStorageDeleteOutboxStore`, `V029` | COMPLETED | COMPLETED | COMPLETED | COMPLETED | Verified on Neon isolated schemas (`20.6`/`20.6b`) |
| **20** | `shared`, `engineering` | **20.7 Live Cloudflare R2 Bucket Smoke Test** | `R2FileStoragePort` offline tests pass; live R2 bucket upload/presign/download/delete not yet executed | PARTIALLY COMPLETED | N/A | COMPLETED | NEEDS VERIFICATION | Run live R2 smoke test with real Cloudflare R2 credentials (`20.7`) |
| **21** | `order` | 21.1–21.2 Read-only alignment (`Q21-1`–`Q21-5` confirmed) & Tolerance Read API (`GET /size-cards/{scId}/products/{scProductId}/tolerances`, `GET /piece-operations/{pieceOperationId}/tolerances`) | `TolerancesReadController`, `TolerancesReadService`, `TolerancesReadMapper`, `JdbcOrderRepository` | COMPLETED | COMPLETED | COMPLETED | PARTIALLY COMPLETED | Offline tests pass; `TolerancesReadIntegrationTests` & `TolerancesReadVolumeTests` await Phase 21.3 Neon gate (`REQUIRE_DB_TESTS=true`) |
| **21** | `order`, `quality` | 21.x Original scope items: PM approval (`TOLERANCE_REVIEW`/`TOLERANCE_APPROVE`), PDF tolerance extraction, Post-start tolerance revisions (`BR-027`–`BR-031`) | Re-scoped/deferred by Po (`Q21-1`–`Q21-4`): Designer Phase 17 Excel import is final; PDF is reference-only; post-start revisions deferred after Phase 27 | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Post-start tolerance revisions deferred until after Phase 27 |
| **22** | `integration`, `execution` | Material-issued gate (read RM issue status, manual override, piece blocking) | `MaterialIssueGate` interface + `DisabledMaterialIssueGate` / `FakeMaterialIssueGate` / `LiveMaterialIssueGate` stubs in `integration`; `PieceStatus.AWAITING_MATERIAL` enum exists | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement gate evaluation, PM override endpoint, and piece `AWAITING_MATERIAL` -> `READY` transition |
| **23** | `execution` | PM daily priority list per operator | None | NOT STARTED | NOT STARTED | NOT STARTED | NOT STARTED | Schema migration, priority service, controller, tests |
| **24** | `execution` | Work assignment and operator/QC worklists | None | NOT STARTED | NOT STARTED | NOT STARTED | NOT STARTED | Schema migration, assignment service, worklist queries, APIs |
| **25** | `execution` | Operator execution (bulk entry grid, paste from Excel, ready/opened/submitted timestamps) | `pieces`, `piece_operations`, `piece_events`, `operator_values` (with immutability trigger) exist in `V007`; Java enums (`PieceStatus`, `PieceOperationStatus`, `OperatorValueStatus`, `OperatorValueResult`) exist | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement `execution` repositories, services, controllers, and tests |
| **26** | `execution`, `quality` | Tolerance validation engine (evaluate measurements against active tolerance values) | None | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement tolerance evaluation engine |
| **27** | `quality` | QC module (independent blind QC inspection on every process) | `qc_inspections`, `measurement_values` exist in `V008`/`V017`; `MeasurementResult`, `QcInspectionDecision` enums exist | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement `quality` repositories, services, controllers, tests |
| **28** | `quality`, `qcexception` | QC decision (non-blocking alerts, piece waiting for PM disposition) | `qc_exceptions`, `pm_dispositions` exist in `V009`/`V017`; `QcExceptionStatus`, `QcExceptionType`, `PmDispositionType` enums exist | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement `qcexception` repositories, services, controllers, tests |
| **29** | `qcexception`, `execution` | Extra process and return to earlier operation (rework iterations) | `piece_operations.attempt_no` / `kind` in `V007` | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement rework/extra-op state transitions & APIs |
| **30** | `qcexception`, `order` | Rejection and restart (scrap piece, create linked replacement piece) | `piece_replacement_lineage` exists in `V009` | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement scrap & replacement piece creation |
| **31** | `qcexception`, `integration` | ECR exception sending (outbox once-only delivery, report number storage) | Phase 14 `EcrOutboxDispatcher` & `EcrGateway` ready; no `qcexception` producer yet | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Wire `qcexception` events to `outbox_events` & store `ecr_report_number` |
| **32** | `qcexception`, `integration` | Replacement release gate (RM ECR material issue matching, PM manual release) | `EcrReplacementIssueNotice` DTO exists in `integration.api` | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement replacement release gate & PM override |
| **33** | `execution` | PM operation controls (add, skip, resequence, reopen with mandatory reason) | None | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement PM operation control APIs & audit/events |
| **34** | `vendor` | Vendor tracking manual entry | `vendor_dc_trackers` exists in `V010`; `VendorDcStatus` enum exists | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement manual vendor DC tracking APIs |
| **35** | `vendor`, `integration` | Vendor tracking from RM (read DC details, return status, tag returned pieces) | `VendorReturnSource` + `DisabledVendorReturnSource` / `FakeVendorReturnSource` / `LiveVendorReturnSource` exist in `integration` | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement RM vendor DC sync & piece tagging |
| **36** | `order`, `execution` | Completion engine (piece Packed, product complete, SC Delivered automatically) | `sc_archive_summary` exists in `V005` | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement automatic completion & dispatch lifecycle |
| **37** | `notification` | Notifications (in-app, priorities, Admin-managed policy) | `user_notifications` exists in `V011`; `notification` module is empty (`package-info.java` only) | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Implement notification service, policy, & APIs |
| **38** | `notification` | Email notifications (SMTP dispatch with database queue) | None | NOT STARTED | NOT STARTED | NOT STARTED | NOT STARTED | Schema, SMTP adapter, email queue worker |
| **39** | `order`, `execution`, `quality` | Dashboard (live metrics for machines, vendors, out-of-tolerance, progress) | None | NOT STARTED | NOT STARTED | NOT STARTED | NOT STARTED | Aggregation queries & dashboard endpoints |
| **40** | `order`, `shared` | Reports and daily 9 AM report (role-controlled exports + scheduled Excel with charts) | `sc_archive_summary` exists in `V005`; `poi-ooxml` already in `pom.xml` | NOT STARTED | PARTIALLY COMPLETED | NOT STARTED | NOT STARTED | Report endpoints & 9 AM ShedLock job |
| **41** | `execution`, `order` | Scheduling, targets, bottleneck detection and forecast engine | None | NOT STARTED | NOT STARTED | NOT STARTED | NOT STARTED | Calendar, shifts, capacity, targets, forecast engine |
| **42** | `integration`, `order` | Reconciliation screen (Production vs RM and ECR) | None | NOT STARTED | NOT STARTED | NOT STARTED | NOT STARTED | Cross-system reconciliation endpoints |
| **43** | Frontend | Frontend pages per role (React + Tailwind + shadcn/ui for all 6 roles) | Only `frontend/src/app/App.tsx` starter card + empty `features/*` folders exist | N/A | N/A | N/A | NOT STARTED | Build all 6 role UIs, routing, auth, forms, grids |
| **44** | Frontend | Frontend and API connection (OpenAPI client, SSE/TanStack Query) | `frontend/src/lib/env.ts` only | N/A | N/A | N/A | NOT STARTED | Generate API client, wire TanStack Query & SSE |
| **45** | Quality/Release | Security and audit hardening (end-to-end across all modules) | Phase 8–20 security baseline exists; full-app hardening pending Phases 22–44 | PARTIALLY COMPLETED | N/A | PARTIALLY COMPLETED | PARTIALLY COMPLETED | Full security & audit review after feature completion |
| **46** | Quality/Release | Performance tuning and load testing | Volume tests exist for Phases 15–21; full load test pending | PARTIALLY COMPLETED | N/A | N/A | PARTIALLY COMPLETED | Full query plan tuning, caching & load tests |
| **47** | Quality/Release | Testing (full unit, integration, Playwright E2E regression suite) | 172 backend test files exist; Playwright E2E not started | PARTIALLY COMPLETED | N/A | N/A | PARTIALLY COMPLETED | Phases 22–44 tests + Playwright E2E suite |
| **48** | Quality/Release | Documentation and user guides | Phase docs `1`–`21` exist; operational runbooks & role user guides pending | N/A | N/A | N/A | N/A | Operational runbooks & end-user guides |
| **49** | Quality/Release | CI/CD, Render deployment, backup automation | `.github/workflows/ci.yml`, `deploy-prod.yml`, `render.yaml` (backend staging/prod only) | COMPLETED (CI) | N/A | N/A | COMPLETED (CI) | Add Render frontend deployment, Neon backup automation |
| **50** | Quality/Release | Monitoring and maintenance | Actuator liveness/readiness probes exist (`HealthProbesTests`) | PARTIALLY COMPLETED | N/A | PARTIALLY COMPLETED | PARTIALLY COMPLETED | Alerting, dashboards, maintenance runbooks |
| **51** | Later | MERC and Velan Dashboard read access | None | NOT STARTED | NOT STARTED | NOT STARTED | NOT STARTED | Read-only analytics integration |
