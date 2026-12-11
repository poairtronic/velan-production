# Consolidated Database Gate Plan — Phases 27 to 30

> **Purpose:** Single operational runbook for executing and triaging all PostgreSQL/Neon database integration and volume gates covering Phase 27 through Phase 30 (`27.4`, `28.4`, `29.8`, `30.6`).
> **Note on source files:** Consolidated from `docs/phase-27/27.4-phase-27-gate-plan.md`, `docs/phase-28/28.4-phase-28-gate-plan.md`, `docs/phase-29/29.8-db-gate-plan.md`, and `docs/phase-30/30.6-db-gate-plan.md`. (No `29.8b` file exists in `docs/phase-29/`.)

---

## 1. Preconditions

1. **Database credentials:** `DATABASE_URL` must include the password (or `DB_URL`, `DB_USER`, `DB_PASSWORD` must be exported). `DatabaseTestSupport.loadRequiredConfig()` fails fast if credentials are missing.
2. **Phase 29.9 & 29.10 merged:** The `29.9` schema-column alignment fix in `JdbcExceptionExecutionRepository` and `29.10` (blocker fixes) must be merged on `main` before running the gate.
3. **Neon `public` schema state:** The persistent Neon `public` schema is still at `V017`, meaning the first staging deploy will apply `V018` through `V036` together. All DB gate tests below run in isolated temporary schemas migrated `V001`..`V036` via `DatabaseTestSupport` (`withMigratedSchema` / `withIsolatedSchema`) and drop those schemas on completion without modifying `public`.

---

## 2. Environment Variables

| Variable | Value | Scope |
| --- | --- | --- |
| `REQUIRE_DB_TESTS` | `"true"` | Required for all DB gate classes across Phases 27–30. |
| `RUN_PHASE27_VOLUME` | `"true"` | Enables Phase 27 volume gate (`QcPhase27VolumeIntegrationTests`). |
| `RUN_PHASE29_VOLUME` | `"true"` | Enables Phase 29 volume test (`ExceptionExecutionApiDbTests#volume150ExtraProcessAnd150Return`). |
| `RUN_PHASE30_VOLUME` | `"true"` | Enables Phase 30 volume gate (`Phase30VolumeDbTests`). |
| `DATABASE_URL` | `postgres://...` (with password) | Target PostgreSQL / Neon connection string (or `DB_URL`, `DB_USER`, `DB_PASSWORD`). |

---

## 3. Run Order by Phase

Execute all commands from `velan-production/backend`.

### Step 1 — Phase 27 Gate (QC Inspection, Claim/Release, Vendor & Manual Route)
Source: `docs/phase-27/27.4-phase-27-gate-plan.md`

```powershell
$env:REQUIRE_DB_TESTS = "true"
.\mvnw.cmd -B test "-Dtest=QcPhase27IntegrationTests"
```

Phase 27 Volume:
```powershell
$env:REQUIRE_DB_TESTS = "true"
$env:RUN_PHASE27_VOLUME = "true"
.\mvnw.cmd -B test "-Dtest=QcPhase27VolumeIntegrationTests"
```

### Step 2 — Phase 28 Gate (QC Exceptions & PM Dispositions)
Source: `docs/phase-28/28.4-phase-28-gate-plan.md`

```powershell
$env:REQUIRE_DB_TESTS = "true"
.\mvnw.cmd -B test "-Dtest=QcPhase27IntegrationTests,QcPhase28IntegrationTests"
```

### Step 3 — Phase 29 Gate (`EXTRA_PROCESS` & `RETURN` Execution + Resume)
Source: `docs/phase-29/29.8-db-gate-plan.md`

Standard (non-volume):
```powershell
$env:REQUIRE_DB_TESTS = "true"
.\mvnw.cmd -B test "-Dgroups=!volume" "-Dtest=ReturnResumeDbTests,ExceptionExecutionApiDbTests,QcPhase28IntegrationTests,QcExecutionFlowIntegrationTests"
```

Phase 29 Volume:
```powershell
$env:REQUIRE_DB_TESTS = "true"
$env:RUN_PHASE29_VOLUME = "true"
.\mvnw.cmd -B test "-Dtest=ExceptionExecutionApiDbTests#volume150ExtraProcessAnd150Return"
```

### Step 4 — Phase 30 Gate (`REJECT_AND_RESTART`, Replacement Safety, `V036` Migration)
Source: `docs/phase-30/30.6-db-gate-plan.md`

Standard (non-volume):
```powershell
$env:REQUIRE_DB_TESTS = "true"
.\mvnw.cmd -B test "-Dgroups=!volume" "-Dtest=RejectAndRestartExecuteDbTests,ReplacementSafetyDbTests,AwaitingReplacementReleaseDbTests,Phase30MigrationDbTests"
```

Phase 30 Volume:
```powershell
$env:REQUIRE_DB_TESTS = "true"
$env:RUN_PHASE30_VOLUME = "true"
.\mvnw.cmd -B test "-Dtest=Phase30VolumeDbTests"
```

---

## 4. Expected Results & Pass Targets

| Phase | Source Plan | Targeted Classes | Key Pass Targets & SQL / Latency Criteria |
| :---: | --- | --- | --- |
| 27 | `27.4-phase-27-gate-plan.md` | `QcPhase27IntegrationTests`, `QcPhase27VolumeIntegrationTests` | All targeted tests pass (0 failures/errors/skipped when flags enabled); bulk/volume SQL and latency targets per `27.4-phase-27-gate-plan.md` pass. |
| 28 | `28.4-phase-28-gate-plan.md` | `QcPhase28IntegrationTests` (plus `QcPhase27IntegrationTests`) | `createForFailedOperations` `<= 3` SQL, `decide` `4 + 1` SQL, `submit` `<= 16` / `<= 13` SQL (per `28.4-phase-28-gate-plan.md`). |
| 29 | `29.8-db-gate-plan.md` | `ReturnResumeDbTests`, `ExceptionExecutionApiDbTests`, `QcPhase28IntegrationTests`, `QcExecutionFlowIntegrationTests` | All non-volume tests pass with `-Dgroups=!volume`; `volume150ExtraProcessAnd150Return` passes with `RUN_PHASE29_VOLUME=true`. |
| 30 | `30.6-db-gate-plan.md` | `RejectAndRestartExecuteDbTests` (3), `ReplacementSafetyDbTests` (1), `AwaitingReplacementReleaseDbTests` (1), `Phase30MigrationDbTests` (2), `Phase30VolumeDbTests` (1) | 7 non-volume tests + 1 volume test = **8 methods** pass; `AwaitingReplacementReleaseDbTests` asserts **2 SQL** constant; `Phase30VolumeDbTests` asserts **10 SQL** constant for `N=1` and `N=150`. |
| 31 | `docs/phase-31/31.6-db-gate-plan.md` | `Phase31MigrationDbTests` (1), `EcrOutboxEnqueueDbTests` (1), `EcrOutboxMirrorDbTests` (1), `EcrAttentionDbTests` (1), `Phase31EventListenerContextTests` (1), `Phase31VolumeDbTests` (1) | 5 non-volume tests + 1 volume test = **6 methods** pass; `Phase31VolumeDbTests` asserts `query <= 2` SQL and `enqueue <= 4` SQL for `N=150`. |

---

## 5. Overall Pass Criteria

1. Every phase executes cleanly in order (`27 -> 28 -> 29 -> 30`) with `0` failures and `0` errors.
2. Every volume gate (`RUN_PHASE27_VOLUME`, `RUN_PHASE29_VOLUME`, `RUN_PHASE30_VOLUME`) passes its SQL-count/latency assertions.
3. Temporary schemas are cleaned up after each run and Neon `public` remains untouched until staging deployment.

---

## 6. Failure Triage

| Failure Type | How to Identify | Owner / Resolution |
| --- | --- | --- |
| **Test bug** | `BadSqlGrammar` or constraint violation caused by outdated fixture `INSERT` columns or wrong seed state in a test class. | Fix the test fixture against the authoritative `V001`..`V036` migration DDL; do not weaken assertions. |
| **Production bug** | Repository SQL fails against migrated schema, produces wrong state, leaks rejected/unreleased pieces into worklists/capacity, or exceeds SQL budget. | Fix the `Jdbc*Repository` or service logic, add/verify regression coverage, and re-run the phase gate. |
| **Decision change needed from Po** | Behavior matches neither existing spec nor test expectation due to an open/changed business rule. | Stop and present options with consequences and a recommendation to Po before editing production or test logic. |

---

## 7. Consolidated Carry-Over Table (Phases 27–30)

| Phase | Source Document | Carry-Over / Deferred Item | Covered By / Current Status |
| :---: | --- | --- | --- |
| 27 | `docs/phase-27/27.4-phase-27-gate-plan.md` | Deferred PostgreSQL DB & volume verification for QC inspection, claim/release, vendor & manual route | `QcPhase27IntegrationTests`, `QcPhase27VolumeIntegrationTests` (awaiting `REQUIRE_DB_TESTS=true` + `RUN_PHASE27_VOLUME=true` execution). |
| 28 | `docs/phase-28/28.4-phase-28-gate-plan.md` | Deferred PostgreSQL DB verification for QC exceptions, PM dispositions, and SQL budgets (`createForFailedOperations`, `decide`, `submit`) | `QcPhase28IntegrationTests` (awaiting `REQUIRE_DB_TESTS=true` execution). |
| 29 | `docs/phase-29/29.8-db-gate-plan.md` | Deferred PostgreSQL DB & volume verification for `EXTRA_PROCESS`, `RETURN` execution, return-resume, and 150-bulk volume | `ReturnResumeDbTests`, `ExceptionExecutionApiDbTests`, `QcExecutionFlowIntegrationTests`, `ExceptionExecutionApiDbTests#volume150ExtraProcessAnd150Return` (requires `29.9` merged + `REQUIRE_DB_TESTS=true`). |
| 30 | `docs/phase-30/30.6-db-gate-plan.md` | `REJECT_AND_RESTART` via `ExceptionExecutionDispatcherService`, depth-1/depth-2 (`-R1`/`-R2`), step copy, lineage, rollbacks | `RejectAndRestartExecuteDbTests#singleAndDepthTwoChainRejectAndRestart`, `RejectAndRestartExecuteDbTests#bulk150ViaDispatcherAndInvalidStatesRollbackCleanly` |
| 30 | `docs/phase-30/30.6-db-gate-plan.md` | Serial uniqueness under concurrency of two bulk requests on same product | `RejectAndRestartExecuteDbTests#concurrentBulkRejectAndRestartOnSameProductPreservesUniqueSerials` |
| 30 | `docs/phase-30/30.6-db-gate-plan.md` | Material gate, SC cancel cascade, `areAllPieceOperationsQcCompleted`, `markDoneIfCompleted` roundtrip, template in-use/apply, worklists/board exclusion, 11-status summary, capacity exclusion | `ReplacementSafetyDbTests#materialGateCancelCascadeCompletionTemplatesWorklistsSummaryAndCapacitySafety` |
| 30 | `docs/phase-30/30.6-db-gate-plan.md` | `findAwaitingReplacementRelease` listing, filters, paging, status-leave, 2-SQL constant | `AwaitingReplacementReleaseDbTests#listFilterPagingStatusChangeAndTwoSqlConstant` |
| 30 | `docs/phase-30/30.6-db-gate-plan.md` | `V036` fresh & `V035`-era migration, `chk_pieces_status`, composite FK, `lineage_depth` check/default, `purge_sc` delete order | `Phase30MigrationDbTests#v036FreshSchemaConstraintsCompositeFkLineageDepthAndPurgeSc`, `Phase30MigrationDbTests#v036AppliesCleanlyOnSchemaHoldingV035EraData` |
| 30 | `docs/phase-30/30.6-db-gate-plan.md` | Bulk `N=1` vs `N=150` constant `10`-SQL volume verification | `Phase30VolumeDbTests#bulkRejectAndRestartOneVs150HasConstant10SqlCount` |
| 30 | `docs/phase-30/30.6-db-gate-plan.md` | `afterCommit` `RejectAndRestartExecutedEvent` firing verification | **Pending / Not covered in 30.6** — needs a Spring context test with active transaction synchronization. |
| 30 | `docs/phase-30/30.6-db-gate-plan.md` | HTTP controller integration tests (`POST /api/v1/qc/exceptions/execute`, `GET /api/v1/qc/exceptions/awaiting-replacement-release`) | **Not covered in 30.6** — endpoints are built in `30.5` (`9d63d96`), but no HTTP controller integration tests are included in the DB gate. |
| 31 | `docs/phase-31/31.6-db-gate-plan.md` | `V037` migration, idempotent enqueue (`1..150`, missing PO, cancelled SC), outbox-to-exception mirror, `ecr-attention`, Spring listener context, and `150` volume | `Phase31MigrationDbTests`, `EcrOutboxEnqueueDbTests`, `EcrOutboxMirrorDbTests`, `EcrAttentionDbTests`, `Phase31EventListenerContextTests`, `Phase31VolumeDbTests` (awaiting `REQUIRE_DB_TESTS=true` + `RUN_PHASE31_VOLUME=true`). |
| 32 | `docs/phase-32/32.6-db-gate-plan.md` | Replacement release (`1..150`, `409`/`422`, all-or-nothing, `piece_events`, awaiting list, daily priority candidates), `CONTINUE` concession execution (`COMPLETED`, `VENDOR` next step, `markDoneIfCompleted`, ECR exclusion), and `150` volume | `ReplacementReleaseDbTests` (10), `ContinueExecutionDbTests` (10), `Phase32VolumeDbTests` (2) (awaiting `REQUIRE_DB_TESTS=true` + `RUN_PHASE32_VOLUME=true`). |
| 33 | `docs/phase-33/33.6-db-gate-plan.md` | PM operation controls (`V038` `OPERATION_CONTROL` never applied to `public`): bypass, reopen, add, resequence, `Q33-19` template re-apply guard, API idempotency, and `150` volume (`<= 7` / `5` / `<= 11` / `5` SQLs) | `Phase33MigrationDbTests`, `OperationBypassDbTests`, `OperationReopenDbTests`, `OperationAddDbTests`, `OperationResequenceDbTests`, `TemplateApplyQ33DbTests`, `OperationControlApiDbTests`, `Phase33VolumeDbTests` (written only; skipped without `REQUIRE_DB_TESTS=true` + `RUN_PHASE33_VOLUME=true`). |
| 34 | `docs/phase-34/34.6-db-gate-plan.md` | Vendor DC manual entry (`V039` never applied to `public`): `V039` schema/grants, DC create/concurrency, incremental inward/tagging/QC hook, short-close/SC cancel, `Q34-8`/`Q34-15` guards, `Q34-10` readiness, read views/attention/QC grid, API E2E, and `150`/`500` volume | `Phase34MigrationDbTests` (4), `VendorDcCreateDbTests` (5), `VendorDcInwardDbTests` (6), `VendorDcCloseCancelDbTests` (3), `VendorDcGuardsDbTests` (6), `Q34TenReadinessDbTests` (3), `VendorDcReadDbTests` (6), `VendorDcApiDbTests` (2), `Phase34VolumeDbTests` (2) (written only; skipped without `REQUIRE_DB_TESTS=true`). |
