# Backend Architecture & Module Dependencies

**Audit Date:** 2026-12-07  
**Application:** Velan Production (`velan-production/backend`)  
**Architecture Style:** 9-Module Modular Monolith + `shared` Kernel (enforced by ArchUnit `ModuleBoundaryTests`, `LayeringTests`, `EntityRulesTests`)

---

## 1. Technology Stack Verification

| Layer | Planned / Prompt Stack | Actual Verified Implementation | Evidence |
| :--- | :--- | :--- | :--- |
| **Language** | Java 21 | **Java 25 LTS** (drifted in Phase 4) | `backend/pom.xml` (`<java.version>25</java.version>`), `.github/workflows/ci.yml` |
| **Framework** | Spring Boot | **Spring Boot 4.2.0** | `backend/pom.xml` |
| **Build** | Maven | **Maven Wrapper (`mvnw` / `3.9.9`)** | `backend/mvnw`, `backend/pom.xml` |
| **Data Access** | Spring JDBC (not JPA/Hibernate) | **Spring JDBC (`JdbcTemplate` / `NamedParameterJdbcTemplate`)**; `spring-boot-starter-data-jpa` is in `pom.xml` only for `JpaAuditingConfig` / `@MappedSuperclass` (`0` `@Entity`, `0` `JpaRepository`) | `Jdbc*Repository.java`, `EntityRulesTests.java` |
| **Migrations** | Flyway | **Flyway (`V001`–`V029`)** (`29` SQL files); CI & isolated test schemas at `V029`; persistent Neon `public` schema noted at `V017` | `backend/src/main/resources/db/migration/` |
| **Database** | PostgreSQL / Neon | **PostgreSQL 18** (Neon in dev/staging/prod, `postgres:18` in CI) | `NeonConnectivityTests.java`, `ci.yml` |
| **Pool** | HikariCP | **HikariCP** (Spring Boot JDBC default) | `application*.yml` |
| **Cache** | Caffeine cache | **Caffeine (`SimpleCacheManager`)** — used on `departments`, `sections`, `roles`, `role_permissions`; engineering master data repos are not cached | `CacheConfig.java`, `JdbcDepartmentRepository.java`, `JdbcRoleRepository.java`, `JdbcSectionRepository.java` |
| **Scheduling** | Background jobs | **ShedLock 7.12.0 (JDBC)** + Spring `@Scheduled` + dedicated `StorageDeleteScheduler` | `SchedulingConfig.java`, `EcrOutboxScheduler`, `RmPollingScheduler`, `RmScIntakeWorker`, `StorageDeleteScheduler` |
| **Excel** | Excel parsing | **Apache POI `poi-ooxml` 5.3.0** (XXE-hardened) | `DynamicValuesExcelParser.java`, `pom.xml` |
| **File Storage** | Cloudflare R2 | **AWS SDK v2 `s3` 2.31.0 (`R2FileStoragePort`)** + `LocalDiskFileStorage`, `InMemoryFileStorage`, `DisabledFileStorage` (`20.7` live R2 smoke test pending) | `R2FileStoragePort.java`, `StorageConfig.java` |
| **Frontend** | React, TypeScript, Vite, Tailwind | **React 19, TypeScript 5.7.2, Vite 6.2.0, Tailwind CSS 4.0.0** — **Starter card only** (`App.tsx`); feature folders contain `.gitkeep` / empty `index.ts` | `frontend/package.json`, `frontend/src/app/App.tsx` |
| **CI/CD & Deploy** | GitHub Actions, Render | **GitHub Actions** (`ci.yml`, `deploy-prod.yml`); **Render** (`render.yaml` has backend `staging` & `prod` Docker services only; **no Render frontend service**) | `.github/workflows/ci.yml`, `render.yaml` |

---

## 2. Actual Backend Architecture Flowchart

```mermaid
flowchart TB
    classDef impl fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef planned fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    Client["User / Client (React 19 Starter Only — UI Deferred to Phases 43–44)"]:::partial

    subgraph WebLayer["Web & Security Layer (Implemented)"]
        Filters["CorrelationIdFilter -> LoginRateLimitFilter -> BearerTokenAuth (JwtService) -> PasswordChangeGateFilter"]:::impl
        Controllers["33 REST Controllers (/api/v1/*) + @PreAuthorize(@permissions.has(...))"]:::impl
        ExHandler["GlobalExceptionHandler (Uniform ErrorResponse Envelope)"]:::impl
    end

    subgraph AppLayer["Application & Business Logic Layer"]
        ImplServices["Implemented Services: iam, engineering, order, integration, machine/vendor master data"]:::impl
        PlannedServices["Planned Services (Not Implemented): execution ops, quality, qcexception, vendor DC, notification"]:::planned
        Cache["Caffeine Cache (departments, sections, roles, role_permissions) + CacheInvalidator"]:::impl
        Audit["AuditService & AuditQueryService (audit_logs)"]:::impl
        Idem["IdempotencyService (idempotency_keys)"]:::impl
    end

    subgraph JobsLayer["Background Jobs & Schedulers (ShedLock + Dedicated Pool)"]
        J1["RmPollingScheduler (PT5M)"]:::impl
        J2["RmScIntakeWorker (PT30S)"]:::impl
        J3["EcrOutboxScheduler (PT10S, SKIP LOCKED)"]:::impl
        J4["StorageDeleteScheduler (Dedicated Single-Thread, PT5S)"]:::impl
        J5["Cleanup Jobs: RefreshTokenCleanupJob, RmRawPayloadRetentionJob, ExcelImportPreviewCleanupJob"]:::impl
    end

    subgraph DataLayer["Persistence & Migrations (Spring JDBC + Flyway)"]
        Repos["21 Jdbc*Repository / Store Implementations (Spring JDBC)"]:::impl
        Flyway["Flyway Migrations V001–V029 (58 Tables, Trigger, Purge Fn)"]:::impl
        DB[("PostgreSQL 18 / Neon (HikariCP)")]:::impl
    end

    subgraph ExtLayer["External Integrations"]
        RM["RM / V-SMART Connector (RmHttpClient: FAKE / DISABLED / LIVE)"]:::impl
        ECR["ECR Connector (EcrHttpClient: FAKE / DISABLED / LIVE)"]:::impl
        R2["Cloudflare R2 (R2FileStoragePort: Offline Tested, 20.7 Live Smoke Pending)"]:::partial
        SMTP["SMTP Email Dispatch (Phase 38)"]:::planned
    end

    Client --> Filters --> Controllers
    Controllers -.-> ExHandler
    Controllers --> ImplServices
    Controllers -.-> PlannedServices
    ImplServices --> Cache
    ImplServices --> Audit
    ImplServices --> Idem
    ImplServices --> Repos
    JobsLayer --> ImplServices
    JobsLayer --> Repos
    Repos --> DB
    Flyway --> DB
    ImplServices --> RM & ECR & R2
    PlannedServices -.-> SMTP

    subgraph Legend
        L1["Implemented & Verified"]:::impl
        L2["Partially Implemented / Pending Live Gate"]:::partial
        L3["Planned (Not Implemented)"]:::planned
    end
```

---

## 3. API & Backend Module Dependency Diagram

Dependencies below are verified directly from Java `import com.velan.production.*` statements and enforced by `ModuleBoundaryTests.java`:

```mermaid
flowchart LR
    classDef active fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef masterOnly fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef stub fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    Shared["shared (75 files)\nSecurity, JWT, Audit, Cache, Error, Storage, Idempotency"]:::active
    IAM["iam (69 files, 6 controllers)\nAuth, Users, Depts, Sections, Roles, Overrides"]:::active
    Eng["engineering (134 files, 11 controllers)\nMaster Data, Templates, Drawings, Cleanup Admin"]:::active
    Order["order (133 files, 12 controllers)\nPO/SC, Products, Excel Import, RM Intake, Pieces, Tolerances"]:::active
    Integ["integration (108 files, 2 controllers)\nRM Connector, ECR Outbox, StorageDeleteOutboxPort, Stubs"]:::active
    Exec["execution (18 files, 1 controller)\nMachine Master Data + Domain Enums Only"]:::masterOnly
    Vendor["vendor (14 files, 1 controller)\nVendor Master Data + VendorDcStatus Enum Only"]:::masterOnly
    Quality["quality (6 files, 0 controllers)\n2 Enums Only"]:::stub
    QcExc["qcexception (8 files, 0 controllers)\n4 Enums Only"]:::stub
    Notif["notification (4 files, 0 controllers)\npackage-info.java Only"]:::stub

    IAM --> Shared
    Eng --> Shared
    Eng -->|"StorageDeleteOutboxPort"| Integ
    Order --> Shared
    Order -->|"TemplateSelectionService, ProductTemplateSnapshotService"| Eng
    Order -->|"RmScInboxPort, SizeCardIntakeNotice"| Integ
    Exec --> Shared
    Vendor --> Shared
    Integ --> Shared
    Integ -->|"VendorDcStatus"| Vendor

    subgraph Legend
        LA["Active Business Module"]:::active
        LM["Master Data Only (Execution/Vendor Core Pending)"]:::masterOnly
        LS["Empty / Enums-Only Module"]:::stub
    end
```
