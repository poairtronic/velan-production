# Velan Production — Backend Architecture, API, Database & Process Flows

**Audit Date:** 07 December 2026  
**Repository:** `velan-production/backend` (`main` @ `66371cb`)

---

## 1. Backend Architecture & Module Dependencies

- **Style:** 9-module Modular Monolith (`iam`, `order`, `engineering`, `execution`, `quality`, `qcexception`, `vendor`, `notification`, `integration`) + `shared` kernel, enforced by ArchUnit (`ModuleBoundaryTests`, `LayeringTests`, `EntityRulesTests`).
- **Persistence:** **Spring JDBC (`JdbcTemplate` / `NamedParameterJdbcTemplate`)** across 21 `Jdbc*Repository` / store implementations (`0` `@Entity`, `0` `JpaRepository`).
- **Security:** `CorrelationIdFilter` → `LoginRateLimitFilter` → `BearerTokenAuthenticationFilter` (`JwtService`) → `PasswordChangeGateFilter` → `@PreAuthorize(@permissions.has(...))` (39 permissions across 14 modules, 6 roles).
- **Caching:** **Caffeine** (`SimpleCacheManager`) used in `iam` (`departments`, `sections`, `roles`, `role_permissions`).

```mermaid
flowchart LR
    classDef full fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef master fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef empty fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    SH["shared (Security, Audit, Cache, Storage, Idempotency)"]:::full
    IAM["iam (6 ctrls, 32 eps)"]:::full
    ENG["engineering (11 ctrls, 68 eps)"]:::full
    ORD["order (12 ctrls, 42 eps)"]:::full
    INT["integration (2 ctrls, 11 eps)"]:::full
    EXEC["execution (Machine Master Only: 1 ctrl, 5 eps)"]:::master
    VEND["vendor (Vendor Master Only: 1 ctrl, 5 eps)"]:::master
    QUAL["quality (2 Enums Only)"]:::empty
    QCEX["qcexception (4 Enums Only)"]:::empty
    NOTIF["notification (Empty Package)"]:::empty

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

---

## 2. API Surface Summary (33 Controllers / 163 Endpoints)

| Module | Controllers | Endpoints | Coverage |
| :--- | :---: | :---: | :--- |
| `iam` | 6 | 32 | Auth, departments, sections, users, roles, per-user overrides |
| `engineering` | 11 | 68 | Units, parameters, options, checklists, operations, links, templates, apply, drawings (`20.7` R2 pending), storage cleanup |
| `order` | 12 | 42 | POs, Size Cards, SC products, resolve/extension, template selection, dynamic Excel import/history, RM intake/attention/revisions, Piece Read, Tolerance Read (`21.2`) |
| `integration` | 2 | 11 | RM sync admin, ECR outbox admin |
| `execution` | 1 | 5 | `MachineController` master data only (0 operator execution endpoints) |
| `vendor` | 1 | 5 | `VendorController` master data only (0 vendor DC tracking endpoints) |
| `quality`, `qcexception`, `notification` | 0 | 0 | Not implemented |

---

## 3. Database Architecture (`V001`–`V029`, 58 Tables)

- **39 Active Tables:** Read/written by implemented Spring JDBC repositories across `shared`, `iam`, `engineering`, `order`, `integration`, plus `machines` (`execution`) and `vendors` (`vendor`).
- **4 Partial Tables:** `pieces`, `piece_operations`, `piece_events` (generated in Ph 19; execution updates pending Ph 25), `sc_product_node_statuses` (`DESIGN` node + Ph 21.2 read).
- **15 Schema-Only / Planned Tables:** `operator_values` (`V007`), `qc_inspections`, `measurement_values` (`V008`), `qc_exceptions`, `pm_dispositions`, `piece_replacement_lineage` (`V009`), `vendor_dc_trackers` (`V010`), `user_notifications` (`V011`), `sc_archive_summary` (`V005`), etc. — **no business workflow implemented yet**.

---

## 4. Actual vs. Intended Business Process Flow

```mermaid
flowchart TD
    classDef done fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef inprog fill:#dbeafe,stroke:#2563eb,color:#1e3a8a,stroke-width:2px
    classDef planned fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    A["1–2. RM/Manual Intake: PO 120 -> SC 002 -> APG, SRG, Jig Feet (Ph 13, 16, 18)"]:::done
    B["3–5. Product & Process Template Selection -> Snapshot (Ph 15, 16)"]:::done
    C["6. Designer Drawing Uploads (Ph 20 — 20.7 Live R2 Pending)"]:::partial
    D["7–8. Designer 6-Col Dynamic Tolerance .xlsx Import (Ph 17)"]:::done
    E["9. Read Tolerance Values via Ph 21.2 APIs (21.3 Gate Pending)"]:::inprog
    F["10–11. Start SC Production & Generate Serialized Pieces + Ops (Ph 19)"]:::done
    G["12–23. Material Gate -> PM Schedule -> Operator Exec -> Tolerance Validation -> Blind QC -> Rework/Scrap/ECR -> Vendor DC -> Complete -> Pack -> Dispatch -> Deliver (Ph 22–36)"]:::planned

    A --> B --> C --> D --> E --> F --> G
```
