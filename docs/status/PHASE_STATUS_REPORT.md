# Velan Production — Phase 1 to 30 Status Audit Report

## 1. Header & Repository State

- **Audit Date:** 2026-12-09
- **Branch:** `main`
- **`HEAD` Commit:** `ec3280378d0c41205597bab89b7647892d7e48d0` (`test(phase-29.8): add remaining Phase 29 DB gate classes and expand gate plan`)
- **`HEAD == origin/main`:** **YES** (`0` unpushed commits on `main`).
- **Working Tree Clean:** **NO** — `7` untracked files from parallel Phase 30.6 work exist in the working tree (untouched by this audit):
  - `backend/src/test/java/com/velan/production/quality/AwaitingReplacementReleaseDbTests.java`
  - `backend/src/test/java/com/velan/production/quality/Phase30MigrationDbTests.java`
  - `backend/src/test/java/com/velan/production/quality/Phase30VolumeDbTests.java`
  - `backend/src/test/java/com/velan/production/quality/RejectAndRestartExecuteDbTests.java`
  - `backend/src/test/java/com/velan/production/quality/ReplacementSafetyDbTests.java`
  - `docs/DB_GATE_PHASES_27_30.md`
  - `docs/phase-30/30.6-db-gate-plan.md`

---

## 2. Phase 1 to 30 Summary Table

> **Rule applied:** A phase is marked `DONE` only when its code is on `main` AND its latest gate/completion report proves its targeted offline and DB tests passed (or, for docs-only Phases 1–3, its completion docs are committed). Phases with unexecuted DB gates or uncommitted parts are marked `PARTIAL`.

| Phase / Part | Name | Status | Evidence (Commit & Report) | Offline Tests | DB Tests | Open Items |
| --- | --- | --- | --- | --- | --- | --- |
| **1** | Requirement analysis | `DONE` | `0c01280`..`cdb9882`; `docs/phase-1/README.md`, `docs/updates/UPDATE_REPORT.md` | N/A (docs only) | N/A (docs only) | Some `15_Application_Master_Plan.md` notes superseded by later phases |
| **2** | System design & state machines | `DONE` | `d0e7a93`; `docs/phase-2/README.md` | N/A (docs only) | N/A (docs only) | Updated in Phase 22.4 (`T03R`) |
| **3** | Standards & tech spec | `DONE` | `daf3941`; `docs/phase-3/3.8-quality-process/05-phase-3-closure.md` | N/A (docs only) | N/A (docs only) | None |
| **4** | Project foundation | `DONE` | `44cc12e`, `3cc56b9`; `docs/phase-4/Phase-4-Accumulated-Master-Report.md` | PASSED (per Phase 4 report) | N/A (no Flyway DB schema yet) | None |
| **5** | Modular monolith skeleton & ArchUnit | `DONE` | `fe6ec11`, `2f1bc54`; `docs/phase-5/Phase-5-Completion-Report.md` | PASSED (ArchUnit skeleton, per Phase 5 report) | N/A | None |
| **6** | Environment & configuration | `DONE` | `aecd791`, `ba2846a`; `docs/phase-6/Phase-6-Completion-Report.md` | PASSED (config validation tests, per Phase 6 report) | `NeonConnectivityTests` (`SELECT 1` verified) | None |
| **7** | Database design & Flyway `V001`–`V017` | `DONE` | `b09193b`, `327f5a6`; `docs/phase-7/Phase-7-Completion-Report.md` | PASSED (per Phase 7 report) | VERIFIED on Neon (`V001`–`V017` applied to persistent `public`) | None |
| **8** | Backend foundation (API, security, cache, storage, outbox, CI) | `DONE` | `a85dda8`, `6799f02`, `2c1b397`; `docs/ci/CI_TEST_FIX_REPORT.md` | PASSED (`150/150` full verify in `CI_TEST_FIX_REPORT.md`) | VERIFIED on isolated schema (`V001`–`V018` in `CI_TEST_FIX_REPORT.md`) | None |
| **9** | Authentication & sessions (`V018`) | `DONE` | `e06fc5e`; `docs/phase-9/9.5-phase-gate-report.md` | PASSED (per `9.5-phase-gate-report.md`) | VERIFIED on isolated Neon schema (`9.5-phase-gate-report.md`) | None |
| **10** | Users, departments, sections, RBAC (`10.1`–`10.5`) | `DONE` | `b395230`; `docs/phase-10/10.5-phase-10-gate-report.md` | PASSED (per `10.5-phase-10-gate-report.md`) | VERIFIED on isolated Neon schema (`10.5-phase-10-gate-report.md`) | `ADMIN` has no automatic permission bypass |
| **11** | RBAC | `MERGED` | `7afacba`; `docs/phase-11/11.0-phase-definition.md`, `docs/MASTER_PHASE_LIST.md` | Merged into Phase 10 | Merged into Phase 10 | None |
| **12** | Master data (`V019`–`V020`) | `DONE` | `a4bcb45`, `afb2453`; `docs/phase-12/12.7-phase-12-gate-report.md` | PASSED (per `12.7-phase-12-gate-report.md`) | VERIFIED on isolated Neon schema (`12.7-phase-12-gate-report.md`) | None |
| **13** | RM read connector (`V021`) | `DONE` | `e167eda`, `faa8e7a`; `docs/phase-13/13.7-phase-13-gate-report.md` | PASSED (per `13.7-phase-13-gate-report.md`) | VERIFIED on isolated Neon schema (`13.7-phase-13-gate-report.md`) | LIVE RM smoke test against real RM host |
| **14** | ECR sender (`V022`) | `DONE` | `a6d0791`, `b67fe97`; `docs/phase-14/14.7-phase-14-gate-report.md` | PASSED (per `14.7-phase-14-gate-report.md`) | VERIFIED on isolated Neon schema (`14.7-phase-14-gate-report.md`) | LIVE ECR smoke test against real ECR host |
| **15** | Process templates & sequences (`V023`) | `DONE` | `4b21082`, `43f8deb`; `docs/phase-15/15.6-phase-15-gate-report.md` | PASSED (per `15.6-phase-15-gate-report.md`) | VERIFIED on isolated Neon schema (`15.6-phase-15-gate-report.md`) | None |
| **16** | SC intake manual entry (`V024`) | `DONE` | `642eecd`; `docs/phase-16/16.6-phase-16-gate-report.md` | PASSED (per `16.6-phase-16-gate-report.md`) | VERIFIED on isolated Neon schema (`16.6-phase-16-gate-report.md`) | None |
| **17** | Dynamic interval values & set split (`V025`) | `DONE` | `40bf298`, `f33b985`; `docs/phase-17/17.6-phase-17-gate-report.md` | PASSED (per `17.6-phase-17-gate-report.md`) | VERIFIED on isolated Neon schema (`17.6-phase-17-gate-report.md`) | `17-owner-decisions.md` §§1–3 stale (superseded) |
| **18** | RM SC intake & revisions (`V026`–`V027`) | `DONE` | `37f94d0`, `8095ffa`; `docs/phase-18/18.6-phase-18-gate-report.md`, `docs/ci-triage-2026-12-07.md` | PASSED (per `18.6` & `ci-triage-2026-12-07.md`) | VERIFIED on isolated Neon schema (`ci-triage-2026-12-07.md`) | None |
| **19** | Piece generation (`V028`) | `DONE` | `6437910`, `332620d`; `docs/phase-19/19.6-phase-19-gate-report.md` | PASSED (per `19.6-phase-19-gate-report.md`) | VERIFIED on isolated Neon schema (`19.6-phase-19-gate-report.md`) | None |
| **20** | Files & drawings (`V029`) | `DONE` | `c2a8066`, `c73d318`; `docs/phase-20/20.6-phase-20-gate-report.md` | PASSED (per `20.6-phase-20-gate-report.md`) | VERIFIED on isolated Neon schema (`20.6-phase-20-gate-report.md`) | Live R2 bucket smoke test (`20.7`) pending |
| **21** | Dynamic tolerance read API | `DONE` | `1dbe223`; `docs/phase-21/21.3-phase-21-gate-report.md` | PASSED (per `21.3-phase-21-gate-report.md`) | VERIFIED on isolated Neon schema (`21.3-phase-21-gate-report.md`) | Post-start tolerance revisions deferred (`Q21-3`) |
| **22** | Material-issued gate (`V030`) | `DONE` | `cb7d248`; `docs/phase-22/22.4-phase-22-gate-report.md` | PASSED (per `22.4-phase-22-gate-report.md`) | VERIFIED on isolated Neon schema (`22.4-phase-22-gate-report.md`) | None |
| **23** | PM daily priority list (`V031`) | `DONE` | `96b802f`; `docs/phase-23/23.5-phase-23-gate-report.md` | PASSED (per `23.5-phase-23-gate-report.md`) | VERIFIED on isolated Neon schema (`23.5-phase-23-gate-report.md`) | None |
| **24** | Work assignment & worklists | `DONE` | `d6d0c29`, `270528a`; `docs/phase-24/24.4-phase-24-gate-report.md` | PASSED (per `24.4-phase-24-gate-report.md`) | VERIFIED on isolated Neon schema (`24.4-phase-24-gate-report.md`) | None |
| **25** | Operator execution (`V032`) | `DONE` | `b1b5d28`, `2e0f678`; `docs/phase-25/25.6-phase-25-gate-report.md` | PASSED (per `25.6-phase-25-gate-report.md`) | VERIFIED on isolated Neon schema (`25.6-phase-25-gate-report.md`, `16/16` DB tests) | None |
| **26** | QC execution & review (`V033`) | `DONE` | `ea6cbf9`, `1049551`; `docs/phase-26/26.6-phase-26-gate-report.md` | PASSED (`79/79` offline in `26.6-phase-26-gate-report.md`) | VERIFIED on isolated Neon schema (`22/22` DB tests in `26.6-phase-26-gate-report.md`) | None |
| **27.1–27.3** | Vendor QC flow, claim release, independence | `DONE` | `57c7555`, `2f3316c`, `9c26387`; `docs/phase-27/27.3-endpoints.md` | PASSED (offline unit/controller/ArchUnit tests) | Covered by `27.4` | None (code on `main`) |
| **27.4** | Phase 27 DB & volume gate | `PARTIAL` | `c0f33ef`, `8095ffa`; `docs/phase-27/27.4-phase-27-gate-plan.md` | `UNKNOWN` (not re-run independently) | **WRITTEN NOT RUN** (`QcPhase27IntegrationTests`, `QcPhase27VolumeIntegrationTests`) | Needs isolated Neon DB gate (`V001`–`V033`+) |
| **28.1–28.3** | QC quarantine, exceptions & PM disposition (`V034`) | `DONE` | `b57b9dc`, `fc83de7`, `7593a41`; `docs/phase-28/28.3-endpoints.md` | PASSED (offline unit/controller tests) | Covered by `28.4` | None (code on `main`) |
| **28.4** | Phase 28 DB gate | `PARTIAL` | `8b4d6fa`, `8095ffa`; `docs/phase-28/28.4-phase-28-gate-plan.md` | PASSED (extended offline tests in `8b4d6fa`) | **WRITTEN NOT RUN** (`QcPhase28IntegrationTests`) | Needs isolated Neon DB gate (`V001`–`V034`) |
| **29.1–29.1b** | `EXTRA_PROCESS` & `RETURN` alignment | `DONE` | `16e0dea`, `e2c58bf`; `docs/phase-29/29.1-alignment-report.md`, `29.1b-fact-check.md` | N/A (docs only) | N/A | `Q29-2`, `Q29-6` still `OPEN` |
| **29.2** | Phase 29 foundation (`V035`) | `DONE` | `57ca848`, `54d7db3` | PASSED (offline) | **WRITTEN NOT RUN** (`Phase29MigrationDbTests`) | `V035` unverified on Neon |
| **29.3–29.3b** | `SUPERSEDED` & scoped-step query audit | `DONE` | `4778ff6`, `0c30665`; `docs/phase-29/29.3b-verification.md` | PASSED (offline audit & unit tests) | **WRITTEN NOT RUN** (`SupersededAndScopedStepQueryDbTests`) | Needs Neon DB gate |
| **29.4** | `EXTRA_PROCESS` execution engine | `DONE` | `3350b9f` | PASSED (`ExtraProcessExecutionServiceTests`) | **WRITTEN NOT RUN** (`ExtraProcessExecuteDbTests`) | 29.9 fixed missing columns; needs DB gate |
| **29.5–29.5b** | `EXTRA_PROCESS` QC pass/fail resume | `DONE` | `da5d71a`, `3436cfb`; `docs/phase-29/29.5b-proof.md` | PASSED (`ExtraProcessResumeTests`) | **WRITTEN NOT RUN** (`ExtraProcessResumeDbTests`) | `29.8` §4 flags `attempt_no` / `findNextPending` blockers |
| **29.6** | `RETURN` execution engine | `DONE` | `2208d77` | PASSED (`ReturnExecutionServiceTests`) | **WRITTEN NOT RUN** (`ReturnExecuteDbTests`) | `29.8` §4 flags `'RETURN'` vs `'RETURN_TO_EARLIER_OPERATION'` blocker |
| **29.6b** | `RETURN` QC pass/fail resume | `DONE` | `6b6543d` | PASSED (`ReturnResumeTests`) | **WRITTEN NOT RUN** (`ReturnResumeDbTests`) | `ReturnResumeDbTests` seeds `'RETURN'` (needs fix) |
| **29.7** | Unified `/execute` API, bulk `EXTRA_PROCESS`, `/awaiting-assignment` | `DONE` | `8c48247` | PASSED (`ExceptionExecutionControllerTests`, `ExtraProcessBulkExecutionTests`) | **WRITTEN NOT RUN** (`ExceptionExecutionApiDbTests`, `Phase29VolumeDbTests`) | `ExceptionExecutionApiDbTests` seeds `'RETURN'` |
| **29.8–29.8b** | Phase 29 DB gate & tests | `PARTIAL` | `2ae84bd`, `ec32803`; `docs/phase-29/29.8-db-gate-plan.md` | `38/38` skip proof + `ModuleBoundaryTests` (`4/4`) in `29.8-db-gate-plan.md` | **WRITTEN NOT RUN** (`8` classes, `43` DB tests) | `4` production blockers in `29.8` §4; never run on Neon |
| **29.9–29.9b** | Schema-column fixes (`Q29-17`) & static SQL schema audits | `DONE` | `cabb667`, `78cce8d` | PASSED (`SchemaColumnAuditTests` `1/1`, `SchemaColumnAuditAllRepositoriesTests` `1/1` in today's run) | Needs Phase 29/30 DB gate | Column fixes unverified against live Postgres |
| **30.1** | `REJECT_AND_RESTART` alignment | `DONE` | `6c78c13`; `docs/phase-30/30.1-alignment-report.md`, `30-owner-decisions.md`, `30.2-to-30.6-plan.md` | N/A (docs only) | N/A | None |
| **30.2** | `V036`, `PieceStatus`, `ExecutionType`, `PieceSerialFormatter`, event | `DONE` | `cb72c45` | PASSED (`V036Phase30StaticSqlTests` `1/1` in today's run, `PieceSerialFormatterTests`) | **WRITTEN NOT RUN** (`Phase30MigrationDbTests` untracked) | `V036` never run on any DB |
| **30.3** | `REJECT_AND_RESTART` execution engine | `DONE` | `18f2eee` | PASSED (`RejectAndRestartExecutionServiceTests`, `PieceOperationSqlAuditTests`) | **WRITTEN NOT RUN** (`RejectAndRestartExecuteDbTests` untracked) | Needs DB gate |
| **30.4** | Piece-status query safety (`REJECTED`, `AWAITING_REPLACEMENT_RELEASE`) | `DONE` | `d542a23` | PASSED (`PieceStatusQuerySafetyTests`, `PieceOperationSqlAuditTests`) | **WRITTEN NOT RUN** (`ReplacementSafetyDbTests` untracked) | Needs DB gate |
| **30.5** | `REJECT_AND_RESTART` API wiring & `/awaiting-replacement-release` | `DONE` | `9d63d96` | PASSED (`RejectAndRestartApiTests`, `AwaitingReplacementReleaseTests`) | **WRITTEN NOT RUN** (`AwaitingReplacementReleaseDbTests` untracked) | Needs DB gate |
| **30.6** | Phase 30 DB & volume gate | `PARTIAL` | **Untracked** in working tree (`docs/phase-30/30.6-db-gate-plan.md`, `5` DB classes) | Not on `main` | **WRITTEN NOT RUN** (`5` untracked classes, `8` methods) | Must be committed to `main` & executed on Neon; `afterCommit` Spring event listener test pending |

### `docs/MASTER_PHASE_LIST.md` vs Reality Mismatches

1. **Phases 25 & 26:** Marked `DONE` in the `MASTER_PHASE_LIST.md` table, but the **Change Log stops at Phase 24.4 (`2026-12-08`)** with no entries for Phases 25–30.
2. **Phase 27:** Marked `IN PROGRESS` in `MASTER_PHASE_LIST.md`, matching reality (`27.1`–`27.3` on `main`, `27.4` DB gate not run).
3. **Phases 28, 29, 30:** Marked `NOT STARTED` in `MASTER_PHASE_LIST.md`, even though Phases `28.1`–`28.4`, `29.1`–`29.9b`, and `30.1`–`30.5` are committed on `main` (and `30.6` is untracked in the working tree). Real status for Phases 28, 29, and 30 is **`PARTIAL`** (code + offline tests complete, DB gates unexecuted, plus `29.8` §4 blockers).

---

## 3. Migrations (`V001` to `V036`)

| Range | Introducing Phase | Persistent Neon `public` | Isolated Test Schemas | Staging |
| --- | --- | --- | --- | --- |
| `V001`–`V017` | Phase 7 | **Applied** (`PUBLIC_MAX_VERSION=017`) | Applied in every DB test | Not deployed |
| `V018` | Phase 9 | Not applied | Applied (`Phase 9.5`+ isolated Neon gates) | Not deployed |
| `V019`–`V020` | Phase 12 | Not applied | Applied (`Phase 12.7`+ isolated Neon gates) | Not deployed |
| `V021` | Phase 13 | Not applied | Applied (`Phase 13.7`+ isolated Neon gates) | Not deployed |
| `V022` | Phase 14 | Not applied | Applied (`Phase 14.7`+ isolated Neon gates) | Not deployed |
| `V023` | Phase 15 | Not applied | Applied (`Phase 15.6`+ isolated Neon gates) | Not deployed |
| `V024` | Phase 16 | Not applied | Applied (`Phase 16.6`+ isolated Neon gates) | Not deployed |
| `V025` | Phase 17 | Not applied | Applied (`Phase 17.6`+ isolated Neon gates) | Not deployed |
| `V026`–`V027` | Phase 18 | Not applied | Applied (`Phase 18.6` / CI triage isolated Neon gates) | Not deployed |
| `V028` | Phase 19 | Not applied | Applied (`Phase 19.6`+ isolated Neon gates) | Not deployed |
| `V029` | Phase 20 | Not applied | Applied (`Phase 20.6`+ isolated Neon gates) | Not deployed |
| `V030` | Phase 22 | Not applied | Applied (`Phase 22.4`+ isolated Neon gates) | Not deployed |
| `V031` | Phase 23 | Not applied | Applied (`Phase 23.5`+ isolated Neon gates) | Not deployed |
| `V032` | Phase 25 | Not applied | Applied (`Phase 25.6`+ isolated Neon gates) | Not deployed |
| `V033` | Phase 26 | Not applied | Applied (`Phase 26.6` isolated Neon gate) | Not deployed |
| `V034` | Phase 28 (`fc83de7`) | Not applied | **Never run on Neon** (CI outcome on `8095ffa` `UNKNOWN`) | Not deployed |
| `V035` | Phase 29.2 (`57ca848`) | Not applied | **Never run on Neon** (CI outcome on `8095ffa` `UNKNOWN`) | Not deployed |
| `V036` | Phase 30.2 (`cb72c45`) | Not applied | **Never run on ANY database** | Not deployed |

---

## 4. DB Verification Debt (Written DB Tests Never Run on Neon)

There are **16 DB-dependent test classes** across Phases 27–30 that have been written but **never executed against Neon**: **11 committed on `main`** and **5 untracked in the working tree**.

| Class | Phase | On `main`? | Gate Flag(s) | What It Proves |
| --- | --- | --- | --- | --- |
| `QcPhase27IntegrationTests` | 27.4 | Yes (`c0f33ef`) | `REQUIRE_DB_TESTS=true` | Vendor `markReturned`, manual-route `open`, full vendor QC flow, claim release, independence, worklist, races |
| `QcPhase27VolumeIntegrationTests` | 27.4 | Yes (`c0f33ef`) | `REQUIRE_DB_TESTS=true`, `RUN_PHASE27_VOLUME=true`, `@Tag("volume")` | `150 × 15` vendor QC flow + `200k` background `piece_operations` + `ANALYZE` |
| `QcPhase28IntegrationTests` | 28.4 | Yes (`8b4d6fa`) | `REQUIRE_DB_TESTS=true` | `QC FAIL` -> `qc_exceptions` (`OPEN`), `uq_qc_exceptions_open_piece`, `decide`, race test |
| `Phase29MigrationDbTests` | 29.8 | Yes (`ec32803`) | `REQUIRE_DB_TESTS=true` | `V001`–`V035` isolated migration parity without `V036` |
| `ExtraProcessExecuteDbTests` | 29.8 | Yes (`ec32803`) | `REQUIRE_DB_TESTS=true` | `EXTRA_PROCESS` single/bulk execution, parameter snapshots, dynamic values |
| `ExtraProcessResumeDbTests` | 29.8 | Yes (`ec32803`) | `REQUIRE_DB_TESTS=true` | `EXTRA_PROCESS` QC `PASS` (`RESOLVED_BY_EXTRA`) and `FAIL` resume |
| `ReturnExecuteDbTests` | 29.8 | Yes (`ec32803`) | `REQUIRE_DB_TESTS=true` | `RETURN` rewind, `SUPERSEDED`, `attempt_no + 1`, vendor block |
| `SupersededAndScopedStepQueryDbTests` | 29.8 | Yes (`ec32803`) | `REQUIRE_DB_TESTS=true` | `SUPERSEDED` / `RESOLVED_BY_EXTRA` / `scoped_piece_id` exclusion & completion safety |
| `ReturnResumeDbTests` | 29.8b | Yes (`2ae84bd`) | `REQUIRE_DB_TESTS=true` | `RETURN` QC `PASS`/`FAIL` resume, mixed batch, siblings untouched |
| `ExceptionExecutionApiDbTests` | 29.8b | Yes (`2ae84bd`) | `REQUIRE_DB_TESTS=true` | Bulk `EXTRA_PROCESS`/`RETURN` SQL budget, `/awaiting-assignment` query |
| `Phase29VolumeDbTests` | 29.8 | Yes (`ec32803`) | `REQUIRE_DB_TESTS=true`, `RUN_PHASE29_VOLUME=true`, `@Tag("volume")` | `N=1` vs `N=150` constant SQL for `EXTRA_PROCESS` & `RETURN` + rollback |
| `RejectAndRestartExecuteDbTests` | 30.6 | **NO (untracked)** | `REQUIRE_DB_TESTS=true` | Single/depth-2 (`-R1`, `-R2`) chains, `150`-bulk via dispatcher, concurrent serials |
| `ReplacementSafetyDbTests` | 30.6 | **NO (untracked)** | `REQUIRE_DB_TESTS=true` | Material gate, SC cancel, completion, templates, worklists, capacity safety |
| `AwaitingReplacementReleaseDbTests` | 30.6 | **NO (untracked)** | `REQUIRE_DB_TESTS=true` | `/awaiting-replacement-release` projection, disappearance, filters, `2`-SQL constant |
| `Phase30MigrationDbTests` | 30.6 | **NO (untracked)** | `REQUIRE_DB_TESTS=true` | `V036` fresh & `V035`-era migration, `chk_pieces_status`, composite FK, `purge_sc` |
| `Phase30VolumeDbTests` | 30.6 | **NO (untracked)** | `REQUIRE_DB_TESTS=true`, `RUN_PHASE30_VOLUME=true`, `@Tag("volume")` | `N=1` vs `N=150` constant `10`-SQL budget for `REJECT_AND_RESTART` |

---

## 5. Test Inventory & Today's Allowed Offline Run

### 5.1 Test Class Inventory (`backend/src/test`)

| Package / Area | Total on Disk | `REQUIRE_DB_TESTS` (`DB=True`) | Volume-Gated (`VOL=True`) | Offline (`DB=False`) | Notes |
| --- | ---: | ---: | ---: | ---: | --- |
| `root` | 2 | 1 | 0 | 1 | `NeonConnectivityTests` (DB), `VelanProductionApplicationTests` |
| `architecture` | 3 | 0 | 0 | 3 | `EntityRulesTests`, `LayeringTests`, `ModuleBoundaryTests` |
| `engineering` | 41 | 18 | 1 | 23 | Includes `V019`, `V020`, `V023`, `V029` migration tests |
| `execution` | 19 | 7 | 0 | 12 | Daily priority, operator execution, worklists, machines |
| `iam` | 15 | 9 | 0 | 6 | Auth, departments/sections, users/access |
| `integration` | 21 | 9 | 0 | 12 | RM connector, ECR outbox, `V021`, `V022` |
| `order` | 68 | 32 | 5 | 36 | Intake, set split, dynamic values, RM intake, pieces, material gate |
| `quality` | 42 | 20 | 4 | 22 | **5 DB classes (`1` volume) are untracked Phase 30.6 files** |
| `shared` | 31 | 12 | 0 | 19 | Audit, cache, idempotency, security, storage, SQL/schema audits |
| `vendor` | 2 | 1 | 0 | 1 | `VendorsIntegrationTests`, `VendorServiceTests` |
| **Total on Disk** | **244** | **109** | **10** | **135** | **On `main` (`ec32803`): `239` classes (`104` DB, `9` VOL, `135` offline)** |

### 5.2 Allowed Offline Run Executed During This Audit

Command: `.\mvnw.cmd -B test-compile surefire:test "-Dtest=ModuleBoundaryTests,SchemaColumnAuditTests,SchemaColumnAuditAllRepositoriesTests,V036Phase30StaticSqlTests"`

- **`ModuleBoundaryTests`:** `4` run (`1` + `3`), `0` failures, `0` errors, `0` skipped
- **`SchemaColumnAuditAllRepositoriesTests`:** `1` run, `0` failures, `0` errors, `0` skipped
- **`SchemaColumnAuditTests`:** `1` run, `0` failures, `0` errors, `0` skipped
- **`V036Phase30StaticSqlTests`:** `1` run, `0` failures, `0` errors, `0` skipped
- **Total:** **`7` run, `0` failures, `0` errors, `0` skipped** (`BUILD SUCCESS`)

---

## 6. GitHub Actions CI Status

- **Last Documented Green CI Run on `main`:** Run `46870140854` at commit `008f158` (`2026-12-02T11:19:58Z`, Phase 18.2), per `docs/ci-triage-2026-12-07.md`.
- **Subsequent Documented CI Runs:** `6` failed runs documented in `docs/ci-triage-2026-12-07.md` from `ccbb777` (`46874495539`) through `c2a8066` (`47770506315`, `Tests run: 484, Failures: 6, Errors: 12, Skipped: 0`).
- **Commits Since Last Known Green CI (`008f158`):** **`94` commits** on `main`.
- **Current CI Status on `HEAD` (`ec32803`) / `8095ffa`:** **`UNKNOWN`** (no document in the repository records a green GitHub Actions run after `008f158`; `14` commits have landed since `8095ffa`).

---

## 7. Known Defects, Open Decisions & Risks

1. **4 Production Blockers Documented in `docs/phase-29/29.8-db-gate-plan.md` §4 (static review at `78cce8d`):**
   - `RETURN` disposition mismatch: `JdbcExceptionExecutionRepository` compares `'RETURN'` whereas `V017` `chk_pm_disp_type` enforces `'RETURN_TO_EARLIER_OPERATION'`.
   - Extra-process `FAIL` `attempt_no` handling, `findNextPendingOperationsForPieces` ignoring `RESOLVED_BY_EXTRA`/`SUPERSEDED`, and `readyFirstPendingOperations` `attempt_no = 1` assumptions (per `29.8-db-gate-plan.md` §4).
2. **`29.8b` Test Fixtures Invalid for `V017`:** `ReturnResumeDbTests` and `ExceptionExecutionApiDbTests` seed `'RETURN'` instead of `'RETURN_TO_EARLIER_OPERATION'` (`29.8-db-gate-plan.md` §8.1).
3. **29.9 / 29.9b Schema Fixes Unverified on Live Postgres:** `cabb667` and `78cce8d` passed offline `SchemaColumnAuditTests` / `SchemaColumnAuditAllRepositoriesTests`, not a real PostgreSQL/Neon run.
4. **Open Owner Decisions:** `Q29-2` (allowed operations for `EXTRA_PROCESS`) and `Q29-6` (`daily_priority_entries` handling on `EXTRA_PROCESS`/`RETURN`) remain `OPEN` in `docs/phase-29/29-owner-decisions.md`.
5. **Permission Gap (`ADMIN`):** `PermissionService` has no automatic `ADMIN` bypass, and `V014` does not grant `ADMIN` `QC_DISPOSITION_DECIDE`, `PLANNING_VIEW`, or `PLANNING_MANAGE`.
6. **Documentation Drift:**
   - `docs/MASTER_PHASE_LIST.md` omits Phases 25–30 from its change log and still lists Phases 28–30 as `NOT STARTED`.
   - `docs/phase-17/17-owner-decisions.md` §§1–3 contain superseded SC/PO/Product Excel intake text.
   - `docs/phase-1/15_Application_Master_Plan.md` retains early-phase text (`Java 21`, old Phase 11/12 scope).
   - `docs/phase-30/30.6-db-gate-plan.md` line 87 still states `Q30-9`–`Q30-11` are pending despite Phase 30.5 (`9d63d96`) implementing them.
7. **Pending Live External Integrations:** Live Cloudflare R2 bucket smoke test (`20.7`), live RM API test (Phase 13), and live ECR API test (Phase 14) have not been executed.

---

## 8. Carry-Overs by Phase

| Target Phase | Deferred / Promised Item | Source Document |
| --- | --- | --- |
| **Phase 20.7** | Live Cloudflare R2 bucket upload/presigned-GET/delete smoke test | `docs/phase-20/20.6-phase-20-gate-report.md` |
| **Phase 31** | ECR outbox enqueueing & sweep for `EXECUTED` `REJECT_AND_RESTART` exceptions (`RejectAndRestartExecutedEvent` consumer) | `docs/phase-30/30-owner-decisions.md` (`Q30-5`), `docs/MASTER_PHASE_LIST.md` |
| **Phase 32** | Replacement release gate (RM ECR material issue matching + PM manual release flipping `AWAITING_REPLACEMENT_RELEASE`) | `docs/phase-30/30-owner-decisions.md` (`Q30-1`), `docs/MASTER_PHASE_LIST.md` |
| **Phase 33** | PM operation controls (add, skip, resequence, reopen with mandatory reason) | `docs/MASTER_PHASE_LIST.md` |
| **Phases 34–35** | Vendor tracking manual entry & RM DC inward link | `docs/MASTER_PHASE_LIST.md`, `docs/updates/2026-12-09-vendor-qc-flow.md` |
| **Phase 36** | Completion engine (piece packed, product complete, SC delivered; excludes `REJECTED`, counts replacements) | `docs/phase-30/30-owner-decisions.md` (`Q30-4`), `docs/MASTER_PHASE_LIST.md` |
| **Post-27 / Future** | Post-start tolerance revisions (`BR-026`–`BR-031`, `AC-010`) | `docs/phase-21/21.3-phase-21-gate-report.md` (`Q21-3`) |
| **Spring Integration** | `afterCommit` `RejectAndRestartExecutedEvent` listener verification with Spring `PlatformTransactionManager` | `docs/phase-30/30.6-db-gate-plan.md` §6 |

---

## 9. Readiness Verdict

### Consolidated DB Gate (Phases 27–30) — **NOT READY**

- **Must be true before running:**
  1. `DATABASE_URL` / `DATABASE_DIRECT_URL` with valid password + `REQUIRE_DB_TESTS=true` configured for isolated schema execution (`public` remains at `V017`).
  2. The **4 production blockers** in `docs/phase-29/29.8-db-gate-plan.md` §4 and the `'RETURN'` fixture bug in `29.8b` (`ReturnResumeDbTests`, `ExceptionExecutionApiDbTests`) are fixed.
  3. The `5` untracked Phase 30.6 DB test files + `30.6-db-gate-plan.md` + `DB_GATE_PHASES_27_30.md` are reviewed and committed to `main`.

### First Staging Deploy — **NOT READY**

- **Missing today:**
  1. Consolidated DB gate for Phases 27–30 (`16` DB test classes + `V034`–`V036`) has not passed.
  2. Persistent database schema is still at `V017` (`V018`–`V036` must all be applied cleanly).
  3. Live Cloudflare R2 smoke test (`20.7`) has not run.
  4. Core execution phases `31`–`36` (ECR sending, replacement release, PM controls, vendor tracking, completion engine) are not started.
  5. GitHub Actions CI status on `HEAD` is `UNKNOWN` (`94` commits since last documented green run `008f158`).

---

## 10. Questions for Po

1. **`RETURN` vs `RETURN_TO_EARLIER_OPERATION` (`29.8` §4 Blocker #1):** Should Phase 29 production code (`JdbcExceptionExecutionRepository` / `ReturnExecutionService`) and `29.8b` test fixtures be aligned to `V017`'s `RETURN_TO_EARLIER_OPERATION`, or should a migration broaden `chk_pm_disp_type`?
   - *Option A (Recommended):* Update Java/test string comparisons to `'RETURN_TO_EARLIER_OPERATION'` (no migration change; matches `V017`).
   - *Option B:* Add a migration altering `chk_pm_disp_type` to accept `'RETURN'` (changes schema contract).
2. **Remaining `29.8` §4 Blockers (extra FAIL `attempt_no`, `findNextPendingOperationsForPieces`, `readyFirstPendingOperations`):** Approve a targeted Phase `29.8c` fix commit before running the consolidated DB gate?
   - *Option A (Recommended):* Fix all 4 blockers + `29.8b` fixtures first so the consolidated DB gate can go green cleanly.
   - *Option B:* Run the gate now to capture live PostgreSQL failure logs first.
3. **`Q29-2` (Allowed `EXTRA_PROCESS` operations) & `Q29-6` (`daily_priority_entries` on `EXTRA_PROCESS`/`RETURN`):** Confirm the currently implemented defaults (`IN_HOUSE`/`QC` active operations; `daily_priority_entries` untouched except `markDoneIfCompleted`), or specify changes?
   - *Option A (Recommended):* Confirm current defaults as final in `29-owner-decisions.md`.
   - *Option B:* Change behavior before the DB gate.
4. **`ADMIN` Permission Gap:** Should `ADMIN` remain excluded from `QC_DISPOSITION_DECIDE`, `PLANNING_VIEW`, and `PLANNING_MANAGE` unless individually granted, or should a migration seed them / add an `ADMIN` bypass?
   - *Option A (Recommended):* Keep explicit per-role `V014` grants (no hidden `ADMIN` bypass).
   - *Option B:* Seed `ADMIN` in a future migration.
5. **Untracked Phase 30.6 Files:** Commit the 7 untracked Phase 30.6 / `DB_GATE_PHASES_27_30.md` files to `main` (updating `30.6-db-gate-plan.md` line 87 to reflect `Q30-9`–`Q30-11` closed in 30.5)?
   - *Option A (Recommended):* Commit all 7 files with the minor doc update.
   - *Option B:* Leave uncommitted until Po reviews.
