# Velan Production — Phase Status Summary (Management Report)

**Audit Date:** 07 December 2026  
**Repository:** `velan-production/` (`main` @ `66371cb`)  
**Full Technical Report:** [`VELAN_COMPLETE_DEVELOPMENT_STATUS.md`](./VELAN_COMPLETE_DEVELOPMENT_STATUS.md)

---

## 1. Snapshot at a Glance

| Metric | Verified Result |
| :--- | :--- |
| **Total Phases** | **51** (`50` active + `1` merged: Phase 11 merged into Phase 10) |
| **Completed Phases** | **18** (`Phases 1–10, 12–19`) — Backend, DB & Gates Complete (Frontend UI deferred to Ph 43–44) |
| **Partially Completed Phases** | **1** (`Phase 20`) — Backend & Neon Gate Complete; **`20.7` Live R2 Smoke Test Pending** |
| **In-Progress Phases** | **1** (`Phase 21`) — `21.1` Alignment & `21.2` Read API Complete; **`21.3` Neon Gate Pending** |
| **Not-Started Phases** | **30** (`Phases 22–51`) — Early alignment docs exist for Phase 22; CI/CD starter in Ph 8.10 |
| **Backend APIs** | **33 Controllers / 163 Endpoints** (Phases 9–21.2) |
| **Database Schema** | **29 Flyway Migrations (`V001`–`V029`), 58 Tables** (`39` active, `19` schema-only/partial) |
| **Frontend UI** | **0% Feature UI** (React 19 + Vite 6 + Tailwind 4 starter card only) |

---

## 2. Three-View Separation

### What Is Actually Developed & Working Today (Backend)
- **IAM & RBAC (Phases 9–11):** Login, JWT, refresh token rotation, lockout, rate limit, password-change gate, 6 roles, 39 permissions, per-user overrides.
- **Master Data & Process Templates (Phases 12, 15):** Units, parameters, checklists, operations, machines, vendors, versioned templates, locked-prefix apply engine.
- **RM & ECR Integration Infra (Phases 13–14):** RM polling/inbox (`FAKE`/`DISABLED`/`LIVE`), ECR outbox dispatcher with ShedLock + `SKIP LOCKED`.
- **PO/SC Intake, Dynamic Excel, RM Intake & Pieces (Phases 16–19):** Manual & RM SC intake, set splitting (`hm`/`lm`), 6-column dynamic tolerance `.xlsx` import, serialized piece generation, cancel cascade, Piece Read APIs.
- **Drawings Backend (Phase 20):** Upload, list, replace, delete, presigned download, inline content, `STORAGE_DELETE` outbox.

### What Is Currently Under Development (Phase 21)
- **Phase 21.1 & 21.2 (Done):** Re-scoped by Po (`Q21-1`–`Q21-5`) to read-only tolerance endpoints (`TolerancesReadController`); offline unit, security, and ArchUnit tests pass.
- **Phase 21.3 (Pending):** Neon integration (`TolerancesReadIntegrationTests`) and volume (`TolerancesReadVolumeTests`) gate run.
- **Deferred / Dropped in Phase 21:** PM pre-start tolerance approval & PDF extraction (**DROPPED**); post-start tolerance revisions (**DEFERRED** until after Phase 27).

### What Still Needs to Be Developed (Phases 22–51)
- **Shop-Floor & Quality Core (Phases 22–36):** Material-issued gate, PM priority & work assignment, operator execution bulk grid, tolerance validation engine, blind QC inspection, QC disposition/rework/scrap/replacement, ECR exception sending, vendor DC tracking, automatic completion & dispatch.
- **Notifications, Analytics, Frontend & Release (Phases 37–51):** In-app/email notifications, live dashboard, 9 AM Excel report, scheduling/forecast, reconciliation, **all 6-role React UIs**, Playwright E2E, Render frontend deployment, and MERC/Velan Dashboard read access.

---

## 3. Phase-Wise Status Summary

| Phase Range | Stage | Status | Notes |
| :--- | :--- | :--- | :--- |
| **1–3** | A: Planning | **COMPLETED** | BRD, SRS, architecture, standards |
| **4–8** | B: Foundation | **COMPLETED** | Java 25 (drifted from 21), Spring Boot 4.2.0, `V001`–`V017`, CI/CD |
| **9–11** | C: Security & IAM | **COMPLETED** | Phase 11 merged into Phase 10 (`V014`, `V018`) |
| **12** | C: Master Data | **COMPLETED** | `reasons` master table dropped |
| **13–14** | D: Connectors | **COMPLETED** | RM & ECR adapters (`FAKE`/`DISABLED`/`LIVE`) |
| **15–19** | E: Production Core | **COMPLETED** | Templates, Manual SC, Dynamic Excel, RM Intake, Pieces (`V023`–`V028`) |
| **20** | E: Files & Drawings | **PARTIALLY COMPLETED** | `20.1`–`20.6b` done; **`20.7` live R2 smoke test pending** |
| **21** | E: Dynamic Tolerance | **IN PROGRESS** | `21.1`–`21.2` done; **`21.3` Neon gate pending** |
| **22–36** | E/F: Gate, Exec, QC, Vendor, Dispatch | **NOT STARTED** | Stubs/enums/schema tables only; `docs/phase-22/` alignment draft |
| **37–44** | G: Notifications, BI, Frontend | **NOT STARTED** | Frontend is starter card only |
| **45–51** | H/I: Hardening, Release, Analytics | **NOT STARTED** | CI/CD & backend `render.yaml` started in Ph 8.10 |

---

## 4. Immediate Next Steps

1. Run **Phase 21.3** Neon integration & volume gate (`REQUIRE_DB_TESTS=true`) and close Phase 21.
2. Execute **Phase 20.7** live Cloudflare R2 bucket smoke test and close Phase 20.
3. Promote persistent Neon `public` schema from `V017` to `V029` ahead of staging/prod deployment.
4. Begin **Phase 22** (Material-Issued Gate) backend implementation.
