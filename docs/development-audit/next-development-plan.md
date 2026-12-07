# Next Development Plan (Phase 21 Onward)

**Audit Date:** 2026-12-07  
**Baseline:** Phases 1–19 backend complete; Phase 20 backend/Neon complete (`20.7` live R2 pending); Phase 21 in progress (`21.2` complete, `21.3` Neon gate pending); Frontend starter only; Phases 22–51 not started.

---

## 1. Immediate Gate & Operational Actions (Before Phase 22)

1. **Complete Phase 21.3 Neon Gate:**
   - Run `TolerancesReadIntegrationTests`, `TolerancesReadVolumeTests`, and regression suite with `REQUIRE_DB_TESTS=true` against Neon.
   - Publish `docs/phase-21/21.3-phase-21-gate-report.md` and mark Phase 21 `DONE` in `docs/MASTER_PHASE_LIST.md`.
2. **Close Phase 20.7 Live Cloudflare R2 Smoke Test:**
   - Execute live R2 bucket upload, presigned `GET`, content download, and `STORAGE_DELETE` outbox cleanup verification with real Cloudflare R2 credentials.
3. **Sync Persistent Neon `public` Schema (When Promoting Beyond `V017`):**
   - `MASTER_PHASE_LIST.md` notes the persistent Neon `public` schema remained at `V017` during Phase 19/20 isolated-schema gates. Run Flyway migration on staging/prod databases (`V018`–`V029`) before deploying APIs that depend on `V018+`.

---

## 2. Sequenced Roadmap (Phases 22–51)

### Track A — Production Readiness & Assignment (Phases 22–24)
- **Phase 22 (Material-Issued Gate):** Implement `MaterialIssueGate` orchestration, PM manual override API (`MATERIAL_ISSUED_SET_MANUAL`), and piece `AWAITING_MATERIAL` -> `READY` transition.
- **Phase 23 (PM Daily Priority List):** Create priority tables/migrations, PM priority ranking service, and operator priority endpoints (`PLANNING_MANAGE`, `PLANNING_VIEW`).
- **Phase 24 (Work Assignment & Worklists):** Implement operator/QC worklists and assignment/reassignment APIs (`WORK_ASSIGN`).

### Track B — Shop-Floor Execution, QC & Rework (Phases 25–36)
- **Phase 25 (Operator Execution):** Implement `execution` repositories/services/controllers for `pieces`, `piece_operations`, `piece_events`, and `operator_values` (bulk grid & Excel paste).
- **Phase 26 (Tolerance Validation Engine):** Evaluate submitted numeric/bool/select measurements against `sc_product_step_parameters` and `sc_product_dynamic_values`.
- **Phase 27 (Blind QC Module):** Implement `quality` module (`qc_inspections`, `measurement_values`) with blind inspection enforcement; unlock post-start tolerance revisions (`BR-027`–`BR-031`) deferred from Phase 21.
- **Phase 28–32 (QC Decision, Rework, Rejection, ECR, Replacement Gate):** Implement `qcexception` module (`qc_exceptions`, `pm_dispositions`, `piece_replacement_lineage`), extra-op/rewind flows, scrap/replacement piece creation, wire `qcexception` to Phase 14 `outbox_events`, and implement replacement release gate.
- **Phase 33–36 (PM Op Controls, Vendor Tracking, Completion Engine):** Implement add/skip/resequence/reopen operation controls, manual & RM-synced vendor DC tracking (`vendor_dc_trackers`), and automatic completion/dispatch (`Building -> ... -> Delivered`).

### Track C — Notifications, Analytics, Frontend & Release (Phases 37–51)
- **Phases 37–38 (Notifications & Email):** Implement `notification` module (`user_notifications`), policy management, and SMTP queue worker.
- **Phases 39–42 (Dashboard, Reports, Scheduling, Reconciliation):** Live metrics, 9 AM Excel report (`poi-ooxml`), calendar/capacity/forecast engine, and Production vs RM/ECR reconciliation.
- **Phases 43–44 (Frontend Role UIs & API Connection):** Build React 19 + TypeScript + Tailwind + shadcn/ui pages for all 6 roles (`ADMIN`, `PM`, `DESIGNER`, `OPERATOR`, `QC`, `MANAGEMENT`), OpenAPI client, TanStack Query, and SSE.
- **Phases 45–51 (Hardening, E2E, Deployment, Analytics):** Full security/performance audit, Playwright E2E suite, user guides, Render frontend deployment & Neon backup automation, monitoring, and MERC/Velan Dashboard read access.
