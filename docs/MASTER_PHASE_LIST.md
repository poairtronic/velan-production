# Velan Production — Master Phase List (Single Source of Truth)

**Purpose:** Single source of truth for the Velan Production development roadmap. Phases may be added, merged, or removed over time under the governance rules below.  
**Last Updated:** 2026-12-07  
**Totals:** **51** roadmap phases (**50** active: **18** `DONE`, **1** `IN PROGRESS`, **31** `NOT STARTED`; **1** `MERGED`; **0** `REMOVED`; **0** `ADDED`).

---

## 1. Rules for Changing This List

1. **Immutable IDs:** Phase IDs are never renumbered or reused.
2. **Removing a phase:** Set status to `REMOVED` with the reason and date; never delete the row.
3. **Adding a phase:** Use the next free integer ID (`52`, `53`, ...), or a letter suffix to insert after an existing phase (for example, `21A`).
4. **Merging a phase:** Set status to `MERGED` with a pointer to the phase that absorbed it.
5. **Change log mandatory:** Every change to this file requires a row in Section 5 (date, change, reason, decided by Po).
6. **Authority:** Only **Po** decides phase additions, removals, merges, and scope changes.

---

## 2. Master Phase Table

*Primary source: `docs/phase-1/15_Application_Master_Plan.md` (Section 6, lines 77–146).*

| ID | Name (Exact Roadmap Wording) | Goal (One Line) | Stage | Status | Depends On | Built As (Folders / Commits) | Source File & Line |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | Requirement analysis | Complete requirements, business rules, SRS, and decision log. | A Planning | DONE | — | `docs/phase-1/`, `docs/updates/` | `15_Application_Master_Plan.md:79` |
| 2 | System design | Complete architecture, domain data model, and state machines (2.1–2.6). | A Planning | DONE | 1 | `docs/phase-2/` | `15_Application_Master_Plan.md:80` |
| 3 | Standards and tech spec | Complete coding, API, DB, security, and testing standards (3.1–3.7). | A Planning | DONE | 2 | `docs/phase-3/` | `15_Application_Master_Plan.md:81` |
| 4 | Create project | Bootstrap backend (Spring Boot) and frontend (React, Vite) projects. | B Foundation | DONE | 3 | `docs/phase-4/`, `backend/`, `frontend/` (Java 25 used; see §3) | `15_Application_Master_Plan.md:84` |
| 5 | Folder structure and modular monolith packages | Establish 9-module backend monolith and frontend feature folders. | B Foundation | DONE | 4 | `docs/phase-5/` | `15_Application_Master_Plan.md:85` |
| 6 | Configuration | Configure Neon Postgres, Cloudflare R2, and Render profiles/envs. | B Foundation | DONE | 5 | `docs/phase-6/` | `15_Application_Master_Plan.md:86` |
| 7 | Database design and Flyway migrations | Create Flyway migrations `V001`–`V017` and seed roles/permissions (`V014`). | B Foundation | DONE | 6 | `docs/phase-7/`, `V001`–`V017` (`b09193b`) | `15_Application_Master_Plan.md:87` |
| 8 | Backend foundation | Error envelope, auditing, caching, security core, storage, outbox stubs, CI/CD. | B Foundation | DONE | 7 | `docs/phase-8/` (`a3a47cf`..`6799f02`) | `15_Application_Master_Plan.md:88` |
| 9 | Authentication | Individual login, password policy, JWT/refresh rotation, lockout, `V018`. | C Security and master data | DONE | 8 | `docs/phase-9/`, `V018` (`e39bdc3`..`805adb0`) | `15_Application_Master_Plan.md:91` |
| 10 | Users and employees management | Manage departments, sections, users, roles, and per-user module access. | C Security and master data | DONE | 9 | `docs/phase-10/` (`77dfe87`..`5372233`, gate `b395230`) | `15_Application_Master_Plan.md:92` |
| 11 | RBAC | Six fixed roles (`ADMIN`, `PM`, `DESIGNER`, `OPERATOR`, `QC`, `MANAGEMENT`) and per-user overrides. | C Security and master data | MERGED | 10 | Merged into Phase 10 (`V014`, `10.4a`/`10.4b` `3aa4140`, `10.5` `b395230`) | `15_Application_Master_Plan.md:93` |
| 12 | Master data | Departments, operations, machines, units (`departments`/`sections` done in 10.2). | C Security and master data | DONE | 10 | `docs/phase-12/`, `V019`–`V020`, `engineering`/`execution`/`vendor` APIs (`departments`/`sections` in 10.2 `cd22550`) | `15_Application_Master_Plan.md:94` |
| 13 | RM read connector | Polling, service account, JWT, and RM endpoint mapping verification. | D Integration adapter | DONE | 8, 12 | `docs/phase-13/`, `V021`, `integration` RM read client, inbox, scheduler, admin APIs (`13.1`–`13.7`) | `15_Application_Master_Plan.md:97` |
| 14 | ECR sender | HTTP intake client, secret header, and payload formatting. | D Integration adapter | DONE | 8 | `docs/phase-14/`, `V022`, `integration` ECR client, outbox dispatcher, ShedLock, admin APIs (`14.1`–`14.7`) | `15_Application_Master_Plan.md:98` |
| 15 | Process templates and operation sequences | Reusable process templates and ordered operation sequences. | E Production core | DONE | 12 | `docs/phase-15/`, `V023`, `engineering` templates/steps/apply/selection APIs (`15.1`–`15.6`) | `15_Application_Master_Plan.md:101` |
| 16 | SC intake manual entry | Manual SC, PO, customer, and product line entry. | E Production core | DONE | 15 | `docs/phase-16/`, `V024`, `order` PO/SC/product/template-selection/start/cancel APIs (`16.1`–`16.6`) | `15_Application_Master_Plan.md:102` |
| 17 | Dynamic interval values Excel import & set product splitting | **SC/PO/Product Excel import dropped** (SCs enter only via Manual Phase 16 or RM Phase 18, Po 2026-12-02). Delivered: `SetProductSplitter` (`hm`/`lm`), `8 -> 16` product cap, additive manual `set` flag, and 6-column Dynamic Interval Values `.xlsx` import (`SC`/`PO` scope, preview/cleanup, batched commit, history/CSV error export, `products.is_extension` flag; `V025`). | E Production core | DONE | 16 | `docs/phase-17/`, `V025`, `order` (`17.1`–`17.7`) | `15_Application_Master_Plan.md:103` |
| 18 | SC intake from RM | RM sync worker, deduplication, `Set` split `hm`/`lm`, SC clash flag, diff-based revisions, attention queue, pre-start convert-to-set, and PM on-demand import. | E Production core | DONE | 13, 16 | `docs/phase-18/`, `V026`–`V027`, `order` & `integration` (`18.1`–`18.6`) | `15_Application_Master_Plan.md:104` |
| 19 | Piece generation | Generate individual pieces with unique serials linked to products. | E Production core | DONE | 16 | `docs/phase-19/`, `V028`, `PieceGeneration*`, `PieceRead*` (`19.1`–`19.6`) | `15_Application_Master_Plan.md:105` |
| 20 | Files and drawings | Cloudflare R2 attachment management for drawings and documents. | E Production core | IN PROGRESS | 8, 16 | `docs/phase-20/`, `V029` (unapplied), `StorageProperties`, `FileContentValidator`, `StorageKeyBuilder`, `R2FileStoragePort`, `DrawingController`/`DrawingService` (`20.1`–`20.4`) | `15_Application_Master_Plan.md:106` |
| 21 | Dynamic tolerance | Designer verification (`TOLERANCE_VERIFY`), PM tolerance review & approval (`TOLERANCE_REVIEW`, `TOLERANCE_APPROVE`), tolerance revisions, and PDF drawing handling via R2 from Phase 20 (6-column Dynamic Interval Values `.xlsx` import, `sc_product_step_parameters` snapshotting, `products.is_extension`, and `min <= target <= max` DB constraints delivered in Phase 17 `V025`; updated 2026-12-02, Po decision). | E Production core | NOT STARTED | 15, 17, 20 | `docs/phase-21/21-requirements-input.md` | `15_Application_Master_Plan.md:107` |
| 22 | Material-issued gate | Read RM issue status, manual override, and piece blocking. | E Production core | NOT STARTED | 13, 19 | — | `15_Application_Master_Plan.md:108` |
| 23 | PM daily priority list | PM daily priority list per operator. | E Production core | NOT STARTED | 19 | — | `15_Application_Master_Plan.md:109` |
| 24 | Work assignment and worklists | Assign/reassign work and build operator/QC worklists. | E Production core | NOT STARTED | 23 | — | `15_Application_Master_Plan.md:110` |
| 25 | Operator execution | Bulk entry grid, paste from Excel, and ready/opened/submitted timestamps. | F Execution | NOT STARTED | 21, 22, 24 | — | `15_Application_Master_Plan.md:113` |
| 26 | Tolerance validation engine | Evaluate measurements against active approved tolerance revisions. | F Execution | NOT STARTED | 21, 25 | — | `15_Application_Master_Plan.md:114` |
| 27 | QC module | Independent blind QC inspection on every process. | F Execution | NOT STARTED | 25, 26 | — | `15_Application_Master_Plan.md:115` |
| 28 | QC decision | Non-blocking alerts and piece waiting for PM disposition. | F Execution | NOT STARTED | 27 | — | `15_Application_Master_Plan.md:116` |
| 29 | Extra process and return to earlier operation | Rework iterations via extra process or rewind to earlier operation. | F Execution | NOT STARTED | 28 | — | `15_Application_Master_Plan.md:117` |
| 30 | Rejection and restart | Scrap piece and create linked replacement piece (`replaced_piece_id`). | F Execution | NOT STARTED | 28 | — | `15_Application_Master_Plan.md:118` |
| 31 | ECR exception sending | Database outbox once-only delivery to ECR and report number storage. | F Execution | NOT STARTED | 14, 29, 30 | — | `15_Application_Master_Plan.md:119` |
| 32 | Replacement release gate | RM ECR material issue matching and PM manual release. | F Execution | NOT STARTED | 13, 30, 31 | — | `15_Application_Master_Plan.md:120` |
| 33 | PM operation controls | Add, skip, resequence, and reopen operations with mandatory reason. | F Execution | NOT STARTED | 25 | — | `15_Application_Master_Plan.md:121` |
| 34 | Vendor tracking manual entry | Manual vendor tracking fallback where needed. | F Execution | NOT STARTED | 25 | — | `15_Application_Master_Plan.md:122` |
| 35 | Vendor tracking from RM | Read RM DC details, return status, and tag returned pieces. | F Execution | NOT STARTED | 13, 27, 34 | — | `15_Application_Master_Plan.md:123` |
| 36 | Completion engine | Piece Packed, product complete, and SC Delivered automatically. | F Execution | NOT STARTED | 27 | — | `15_Application_Master_Plan.md:124` |
| 37 | Notifications | In-app notifications, priorities, and Admin-managed notification policy. | G Management and UI | NOT STARTED | 10 | — | `15_Application_Master_Plan.md:127` |
| 38 | Email notifications | SMTP email dispatch with database queue. | G Management and UI | NOT STARTED | 37 | — | `15_Application_Master_Plan.md:128` |
| 39 | Dashboard | Live metrics for machines, vendors, out-of-tolerance, and progress. | G Management and UI | NOT STARTED | 36 | — | `15_Application_Master_Plan.md:129` |
| 40 | Reports and daily 9 AM report | Role-controlled exports and scheduled 9 AM Excel report with charts. | G Management and UI | NOT STARTED | 39 | — | `15_Application_Master_Plan.md:130` |
| 41 | Scheduling, targets, bottleneck detection and forecast engine | Calendar, capacity, targets, bottlenecks, and 7/15/30-day forecasts. | G Management and UI | NOT STARTED | 23, 39 | — | `15_Application_Master_Plan.md:131` |
| 42 | Reconciliation screen | Cross-system reconciliation of Production vs RM and ECR. | G Management and UI | NOT STARTED | 18, 31, 35 | — | `15_Application_Master_Plan.md:132` |
| 43 | Frontend pages per role | React + Tailwind + shadcn/ui screens for all 6 roles. | G Management and UI | NOT STARTED | 42 | — | `15_Application_Master_Plan.md:133` |
| 44 | Frontend and API connection | Connect frontend to backend OpenAPI client and SSE/TanStack Query. | G Management and UI | NOT STARTED | 43 | — | `15_Application_Master_Plan.md:134` |
| 45 | Security and audit hardening | End-to-end security and audit hardening across all modules. | H Quality and release | NOT STARTED | 44 | — | `15_Application_Master_Plan.md:137` |
| 46 | Performance tuning and load testing | Query plans, caching, batching, and load verification. | H Quality and release | NOT STARTED | 44 | — | `15_Application_Master_Plan.md:138` |
| 47 | Testing | Full unit, integration, and Playwright E2E regression suite. | H Quality and release | NOT STARTED | 45, 46 | — | `15_Application_Master_Plan.md:139` |
| 48 | Documentation and user guides | Operational runbooks and role user guides. | H Quality and release | NOT STARTED | 47 | — | `15_Application_Master_Plan.md:140` |
| 49 | CI/CD, Render deployment, backup automation | Production CI/CD, Render blueprints, and backup automation. | H Quality and release | NOT STARTED | 47 | CI/CD & `render.yaml` started in 8.10 (`a85dda8`) | `15_Application_Master_Plan.md:141` |
| 50 | Monitoring and maintenance | Production monitoring, health alerts, and maintenance procedures. | H Quality and release | NOT STARTED | 49 | — | `15_Application_Master_Plan.md:142` |
| 51 | MERC and Velan Dashboard read access | Read-only analytics integration (write only if required in future; D-12). | I Later | NOT STARTED | 50 | — | `15_Application_Master_Plan.md:145` |

---

## 3. Reconciliation & Drifts (Phases 1–10 vs Roadmap)

1. **Phase 11 (`RBAC`) merged into Phase 10:** Role seeding (`V014`), 6 fixed roles, `PermissionCatalog`, `RoleController`, and `UserAccessController` (per-user module access) were delivered in Phase 10 (`10.4b` `3aa4140`, `10.5` `b395230`). Phase 11 is marked `MERGED`.
2. **Part of Phase 12 (`Master data`) delivered in Phase 10.2:** `departments` and `sections` CRUD/cache/audit were built in Phase 10.2 (`cd22550`). The remaining items (`operations`, `machines`, `units`, plus `parameters`, `checklists`, `vendors`) are being built in Phase 12 (`reasons` removed per Po decision).
3. **Carry-over doc vs Roadmap numbering:** `docs/phase-10/10.5-carry-over.md` and `docs/phase-11/11.0-phase-definition.md` target `TEMPLATE_MANAGE` and `MASTER_DATA_MANAGE` (Roadmap Phase 12 + Phase 15) for the next build slot, which requires Po's confirmation (see `11.0-phase-definition.md` Q1).
4. **Java version drift in Phase 4:** `15_Application_Master_Plan.md:84` says `Java 21`, whereas actual implementation (`SKILLS.md:62`, `backend/pom.xml`) uses **Java 25 LTS**.
5. **Early foundation delivered in Phase 8:** `Phase 8.9` (`11d5cfe`) already created integration ports/outbox stubs (supporting Phases 13–14), `Phase 8.8` (`c0371fb`) created file storage ports/adapters (supporting Phase 20), and `Phase 8.10` (`a85dda8`) created GitHub Actions CI/CD and `render.yaml` (supporting Phase 49).
6. **Frontend deferral:** Phases 9 and 10 are backend-only; frontend screens for Auth/IAM are deferred to Phases 43–44 (or an earlier frontend phase if Po decides).

---

## 4. Count Check

- **Roadmap phase count:** `docs/phase-1/15_Application_Master_Plan.md` (lines 77–146) contains **51** sequentially numbered phases (`1` through `51`), with **no gaps** or duplicate numbers, matching Po's working number of 51.
- **No conflicts** in phase numbering across `docs/PROJECT_CONTEXT_FOR_CLAUDE.md` and `15_Application_Master_Plan.md`.

---

## 5. Change Log

| Date | Change | Reason | Decided By |
| --- | --- | --- | --- |
| 2026-11-30 | Created `docs/MASTER_PHASE_LIST.md` with all 51 phases from `15_Application_Master_Plan.md`; marked Phases 1–10 `DONE`, Phase 11 `MERGED` into Phase 10, Phases 12–51 `NOT STARTED`. | Establish single living source of truth for roadmap tracking after Phase 10 completion. | Po |
| 2026-11-30 | Removed `reasons` from Phase 12 scope in `MASTER_PHASE_LIST.md` and `15_Application_Master_Plan.md` (IDs unchanged). | Align roadmap with Phase 12.1 alignment review (no `reasons` master table; reasons are inline fields). | Po |
| 2026-11-30 | Marked Phase 12 (`Master data`) `DONE` (`11` `DONE`, `39` `NOT STARTED`). | Completed Phases 12.1–12.7 (`V019`–`V020`, units, parameters, checklists, machines, vendors, operations, gate). | Po |
| 2026-12-01 | Marked Phase 13 (`RM read connector`) `DONE` (`12` `DONE`, `38` `NOT STARTED`). | Completed Phases 13.1–13.7 (`V021`, normalized DTOs, FAKE/DISABLED/LIVE modes, `RmHttpClient`, polling/inbox/retention, admin APIs, gate). | Po |
| 2026-12-01 | Marked Phase 14 (`ECR sender`) `DONE` (`13` `DONE`, `37` `NOT STARTED`). | Completed Phases 14.1–14.7 (`V022`, `EcrRequestMapper`, FAKE/DISABLED/LIVE modes, `EcrHttpClient`, ShedLock outbox dispatcher/retry/DLQ/stale recovery, admin APIs, drills, gate). | Po |
| 2026-12-01 | Marked Phase 15 (`Process templates and operation sequences`) `DONE` (`14` `DONE`, `36` `NOT STARTED`). | Completed Phases 15.1–15.6 (`V023`, `TEMPLATE_VIEW`/`TEMPLATE_MANAGE`/`TEMPLATE_DEACTIVATE`, template/step CRUD, locked-prefix preview & apply engine, clone/usage/startability, `OperationService` deactivation reporting, `TemplateSelectionService` & `ProductTemplateSnapshotService`, Neon volume/failure drills, gate). | Po |
| 2026-12-01 | Marked Phase 16 (`SC intake manual entry`) `DONE` (`15` `DONE`, `35` `NOT STARTED`). | Completed Phases 16.1–16.6 (`V024`, `SC_EDIT`/`SC_START`, PO/SC/product APIs, Designer template selection per product moved into Phase 16, customer name & due date excluded due to no columns, steps-only copy with parameters deferred to Phases 19/21, explicit PM start production action + `SizeCardStarted` event, Admin cancel, concurrency/volume hardening, gate). | Po |
| 2026-12-02 | Updated Phases 17, 18, and 21 scope notes (no renumbering): set products (`<name> hm` / `<name> lm` even split via shared `SetProductSplitter`), product cap raised `8` -> `16`, additive `set` flag on Phase 16 manual intake, initial Excel SC import proposal (later dropped in `17.3`), and 6-column dynamic-values Excel capture; marked Phase 17 `IN PROGRESS` (`17.1`). | Po decision 2026-12-02 during Phase 17.1 alignment. | Po |
| 2026-12-02 | Marked Phase 17 (`Dynamic interval values Excel import & set product splitting`) `DONE` (`16` `DONE`, `34` `NOT STARTED`) and clarified Phase 21 split. | Completed Phases 17.1–17.6 (`V025`, `SetProductSplitter`, `8 -> 16` cap, additive `set` flag & `pairedProduct`, 6-column Dynamic Interval Values `.xlsx` parser/template/preview/cleanup, batched commit with `Idempotency-Key` & `DESIGN` completion, history & formula-safe CSV error export, concurrency/100×16 Neon benchmark, gate `17.6`). Phase 21 retains Designer verification, PM review/approval, tolerance revisions, and PDF drawing handling via Phase 20 R2. | Po |
| 2026-12-02 | Phase 17.7 close-out fixes: `PATCH /api/v1/products/{productId}/extension` (`SC_EDIT`), `confirmOverwriteDynamicValues=true` + 500-row-capped audit on `selectTemplate`/`deleteProduct`, parser XXE guard & full rule coverage, and Phase 17 docs cleanup (renamed Phase 17 goal/name keeping ID `17`, closed `O-03` & `D17-1`, removed duplicate `2026-11-30` Phase 12 row). | Po decisions (`17.7` close-out). | Po |
| 2026-12-02 | Completed Phase `18.1` read-only alignment (`18.1-alignment-report.md`, `18-owner-decisions.md` `Q1`–`Q15`, `18.1-rm-payload-contract.md` frozen `GET /api/integration/sc` contract, updated Phase 18 note & marked Phase 18 `IN PROGRESS`: `16` `DONE`, `1` `IN PROGRESS`, `33` `NOT STARTED`). | Po decisions (`18.1` alignment: `part_name`-only, mandatory `rm_sc_id`, `BR-069` baseline vs. auto-intake, `PM`/`ADMIN` attention queue, `17.7` wipe protection on revisions & `updateProduct`, FAKE-first frozen contract). | Po |
| 2026-12-02 | Marked Phase 18 (`SC intake from RM`) `DONE` (`17` `DONE`, `0` `IN PROGRESS`, `33` `NOT STARTED`). | Completed Phases `18.2`–`18.6` (`V026`–`V027`, zero-silent-drop `LEGACY`/`V1` mappers & `Q14` guard, `SYSTEM` actor + baseline/auto-intake worker, `/api/v1/rm-intake/attention` + `convert-to-set`, diff-based `sc_revisions` + post-start proposals + tombstone/absence flagging, `/api/v1/rm-intake/status` & `/available/{rmScId}/import`, ArchUnit/unit tests green; DB-backed integration/security/100-SC volume tests compiled and ready for Neon gate run). | Po |
| 2026-12-07 | Completed Phase `19.1` read-only alignment (`19.1-alignment-report.md`, `19-owner-decisions.md` `D19-1`–`D19-11` PROPOSED, `Q19-1`–`Q19-5`); marked Phase 19 `IN PROGRESS` (`17` `DONE`, `1` `IN PROGRESS`, `32` `NOT STARTED`). | Read-only alignment before Phase 19 piece generation implementation; identified `V028` needs (`serial_number` width, `serial_no`, `CANCELLED` status) and `SizeCardStarted` / `selectTemplate` alignment items awaiting Po confirmation. | Po |
| 2026-12-07 | Completed Phase `19.2` foundation (`V028__piece_generation_foundation.sql` unapplied, `PieceStatus.CANCELLED`, `MigrationTests` `27 -> 28`, `PieceGenerationConstants`, `PieceSerialFormatter` + unit tests, `19-owner-decisions.md` `D19-1`–`D19-11` & `Q19-1`–`Q19-5` `CONFIRMED`, `Q19-6` `OPEN`). | Build Phase 19 schema/enum/serial-formatter foundation per Po's confirmed decisions without running DB tests or applying `V028`. | Po |
| 2026-12-07 | Completed Phase `19.3` piece generation engine (`PieceGenerationPlanner`, `PieceGenerationService`, `JdbcOrderRepository` 500-row chunked multi-row `INSERT`s, unit tests, `PieceGenerationIntegrationTests` unexecuted, `docs/phase-19/19.3-notes.md`). | Build generation engine + batch repository methods (not yet wired into `startProduction`, deferred to `19.4`). | Po |
| 2026-12-07 | Completed Phase `19.4` wiring & guards (`Q19-6 = A` `CONFIRMED`, `startProduction` -> `PieceGenerationService`, `selectTemplate` `hasPiecesForSizeCard` guard, `TemplateApplyService` `PIECES_GENERATED` skip, `SizeCardService.cancel` cascade + `piece_events`, `> 10` char cancel reason, unit tests + `PieceGenerationLifecycleIntegrationTests` unexecuted, `docs/phase-19/19.4-notes.md`). | Wire Phase 19 generation into `startProduction`, enforce Step 0 guards, and cascade Size Card cancel to non-terminal pieces/operations. | Po |
| 2026-12-07 | Completed Phase `19.5` piece read API (`PieceReadController`, `PieceReadService`, `PieceReadMapper`, `JdbcOrderRepository` fixed-query-count reads, `PieceReadMapperTests`/`PieceReadServiceTests` green, `PieceReadControllerSecurityTests` & `PieceReadIntegrationTests` compiled for `19.6`, `docs/phase-19/19.5-notes.md`). | Expose read-only piece list, piece detail, and SC summary endpoints under `SC_STATUS_VIEW`. | Po |
| 2026-12-07 | Marked Phase 19 (`Piece generation`) `DONE` (`18` `DONE`, `0` `IN PROGRESS`, `32` `NOT STARTED`). | Completed Phase `19.6` gate (`V028MigrationTests`, `MigrationTests`, `EnumToDatabaseTests`, Phase 19 integration/security/hardening/volume tests, Step 0 regression classes all green on isolated Neon schemas; `16×150×15` `startProduction` `p50 = 5,907 ms`; persistent `public` schema verified at `V017` with `0` pieces/operations; `docs/phase-19/19.6-phase-19-gate-report.md`). | Po |
| 2026-12-07 | Completed Phase `19.7` close-out (`Q19-7 = A` `CONFIRMED`: `SizeCardProductService.updateProductExtension` `422` guard via `existsPiecesForProduct`; 6 dedicated drill methods in `PieceGenerationHardeningAndDrillTests`; drill coverage table in `19.6-phase-19-gate-report.md`; Phase 19 remains `DONE`). | Close out `Q19-7` extension guard and per-drill test mapping on isolated Neon schemas. | Po |
| 2026-12-07 | Completed Phase `20.1` read-only alignment (`20.1-alignment-report.md`, `20-owner-decisions.md` `Q20-1`–`Q20-6` `OPEN`); marked Phase 20 `IN PROGRESS` (`18` `DONE`, `1` `IN PROGRESS`, `31` `NOT STARTED`). Noted overlaps for Phases 21–25 (Phase 21 dynamic values/params in Phase 17 `V025`; Phase 22 RM polling/contract/`AWAITING_MATERIAL` pieces in Phases 13, 18, 19; Phase 25 `operator_values` table/trigger in `V007`). | Read-only Phases 20–25 roadmap & Phase 20 alignment awaiting Po confirmation on `Q20-1`–`Q20-6`. | Po |
| 2026-12-07 | Completed Phase `20.2` foundation (`Q20-1`–`Q20-12` `CONFIRMED`, `V029__files_and_drawings_foundation.sql` unapplied, `MigrationTests` `28 -> 29`, `StorageProperties` fail-fast validation, `FileContentValidator`, `StorageKeyBuilder`, unit tests, `docs/phase-20/20.2-notes.md`). | Build Phase 20 schema/validation/key-builder foundation per Po's confirmed decisions without adding R2 adapter or running DB tests. | Po |
| 2026-12-07 | Completed Phase `20.3` R2 storage adapter (`software.amazon.awssdk:bom:2.31.0` + `s3` + `url-connection-client`, `R2FileStoragePort`, `FileStoragePort` 4-arg `presignedGetUrl`, `StorageConfig` `r2` wiring, `R2Config.toString()` secret masking, `StorageKeyBuilder` `sc/{scId}/products/{scProductId}/drawings/{uuid}.{ext}`, `.env.example`, `docs/phase-20/r2-setup.md`, `docs/phase-20/20.3-notes.md`, offline unit tests). | Implement and offline-test Cloudflare R2 adapter per Po's Option A decision (`Q20-13`) without network/DB calls. | Po |
| 2026-12-07 | Completed Phase `20.4` drawing service & API (`Q20-14`–`Q20-20` `CONFIRMED`, `DrawingController`, `DrawingService`, `JdbcDrawingRepository`, `FileService.recordUploadedFile`, multipart `20MB`/`21MB`, `413`/`422` mapping, `DrawingServiceTests`, `DrawingControllerSecurityTests`, unexecuted `DrawingApiIntegrationTests`, `docs/phase-20/20.4-notes.md`). | Build engineering drawing upload/list/replace/delete/download-link/content APIs and non-DB tests without running DB or live R2 tests. | Po |
