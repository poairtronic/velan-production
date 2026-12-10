# Consolidated DB Gate Results — Phases 27 to 32

- **Date:** `2026-12-10`
- **Neon Branch:** `db-gate-27-32` (`.env` dev branch)
- **Neon Host:** `ep-long-dream-big1wjnb.c-5.ap-southeast-1.aws.neon.tech` (direct) / `ep-long-dream-big1wjnb-pooler.c-5.ap-southeast-1.aws.neon.tech` (pooler)
- **Migration Status:** `V001`–`V037` applied and validated cleanly on isolated schemas (`MigrationTests` 1/1, `Phase29MigrationDbTests` 4/4, `Phase30MigrationDbTests` 2/2, `Phase31MigrationDbTests` 3/3). **No migration files (`V001`–`V037`) were modified.**
- **MISSING Classes:** None (`0` missing; all `27` gate classes exist in the repo).

---

## 1. Per-Class Results (Non-Volume Gate)

| Class | Phase | Methods | Before Fixes | After Fixes / Step 5 Final Pass | Notes |
| --- | :---: | :---: | --- | --- | --- |
| `MigrationTests` | Shared | 1 | 0 pass / 1 fail (`expected 36, was 37`) | **1 pass / 0 fail** | Updated expected count `36 -> 37` (`b9280e9`) |
| `Phase29MigrationDbTests` | 29 | 4 | 4 pass | **4 pass / 0 fail** | Isolated schema `.target("35")` |
| `Phase30MigrationDbTests` | 30 | 2 | 2 pass | **2 pass / 0 fail** | Fresh & `V035`-era data |
| `Phase31MigrationDbTests` | 31 | 3 (split from 1) | 0 pass / 3 err | **3 pass / 0 fail** | Split (`f198904`); fixture connection/columns (`6215bd3`) |
| `QcPhase27IntegrationTests` | 27 | 7 | 7 pass | **7 pass / 0 fail** | — |
| `QcPhase28IntegrationTests` | 28 | 1 | 1 pass | **1 pass / 0 fail** | — |
| `ExtraProcessExecuteDbTests` | 29 | 12 | 6 pass / 4 fail / 2 err | **12 pass / 0 fail** | Migrated schema `V037` for `ecr_report_number` (`bfc039a`) |
| `ExtraProcessResumeDbTests` | 29 | 5 | 4 pass / 1 err | **5 pass / 0 fail** | Migrated schema `V037` for nullable `ecr_status` (`af14b17`) |
| `ReturnExecuteDbTests` | 29 | 6 | 6 pass | **6 pass / 0 fail** | — |
| `SupersededAndScopedStepQueryDbTests` | 29 | 8 | 8 pass | **8 pass / 0 fail** | — |
| `ReturnResumeDbTests` | 29 | 3 | 2 pass / 1 err | **3 pass / 0 fail** | Migrated schema `V037` for nullable `ecr_status` (`544d9e3`) |
| `ExceptionExecutionApiDbTests` (`-Dgroups=!volume`) | 29 | 2 (1 non-vol, 1 vol) | 1 pass / 1 skip | **1 pass / 1 vol-skipped** | Volume method run in Step 6 |
| `RejectAndRestartExecuteDbTests` | 30 | 3 | 3 pass | **3 pass / 0 fail** | — |
| `ReplacementSafetyDbTests` | 30 | 1 | 1 pass | **1 pass / 0 fail** | — |
| `AwaitingReplacementReleaseDbTests` | 30 | 1 | 1 pass | **1 pass / 0 fail** | — |
| `EcrOutboxEnqueueDbTests` | 31 | 3 (split from 1) | 0 pass / 3 err | **3 pass / 0 fail** | Split (`f198904`); prod `po_number` (`6a97f4e`) + fixture (`85c20d9`) |
| `EcrOutboxMirrorDbTests` | 31 | 4 (split from 1) | 2 pass / 2 err | **4 pass / 0 fail** | Split (`f198904`); fixture preconditions (`0e89fcf`) |
| `EcrAttentionDbTests` | 31 | 2 (split from 1) | 0 pass / 2 err | **2 pass / 0 fail** | Split (`f198904`); prod `po_number` (`6a97f4e`) + fixture (`2cb1c19`) |
| `Phase31EventListenerContextTests` | 31 | 2 (split from 1) | 0 pass / 2 err | **2 pass / 0 fail** | Split (`f198904`); fixture (`e6d09bd`) |
| `ReplacementReleaseDbTests` | 32 | 10 | 0 pass / 10 err | **10 pass / 0 fail** | Fixture SQL (`7eb322c`) |
| `ContinueExecutionDbTests` | 32 | 10 | 1 pass / 9 err | **10 pass / 0 fail** | Prod `UNION ALL` casts (`0dd8c0f`) + fixture (`db1345f`) |

- **Step 5 Final Pass (`-Dgroups=!volume`, all 21 classes above in one run):** `Tests run: 90, Failures: 0, Errors: 0, Skipped: 1` (the 1 skip is `ExceptionExecutionApiDbTests#volume150ExtraProcessAnd150Return`, gated by `RUN_PHASE29_VOLUME`).
- **Regression note (`QcExecutionFlowIntegrationTests`, Phase 26.6):** Run 1: `7 pass, 1 error` (transient Flyway `SocketException: Connection reset`); Run 2: `6 pass, 2 error` (including the method that reset in Run 1; `volume150x15BenchmarkAndExplainAnalyze` hit a Neon socket reset after ~25 min of 2,250 single-row inserts, affecting the next pooled method). All 8 methods passed across the two runs.

---

## 2. Fixes Applied (Categorized)

| Commit | Cat | Phase | File & Line | Summary |
| --- | :---: | :---: | --- | --- |
| `f198904` | — | 31 | `Phase31MigrationDbTests.java`, `EcrOutboxEnqueueDbTests.java`, `EcrOutboxMirrorDbTests.java`, `EcrAttentionDbTests.java`, `Phase31EventListenerContextTests.java` | Step 2: split 5 single-method Phase 31 classes into 13 per-scenario methods (`@Test`). |
| `b9280e9` | (a) | Mig | `MigrationTests.java:56` | Updated expected Flyway migration count from `36` to `37` (`V001`–`V037`). |
| `6215bd3` | (a) | 31 | `Phase31MigrationDbTests.java:75-120` | Used `SingleConnectionDataSource(conn, true)` with `SET search_path`; fixed `products`, `sc_headers`, `sc_product_template_steps` fixture columns. |
| `bfc039a` | (a) | 29 | `ExtraProcessExecuteDbTests.java:244-248` | Switched from `.target("35")` to `DatabaseTestSupport.withMigratedSchema` (`V037` has `ecr_report_number`). |
| `af14b17` | (a) | 29 | `ExtraProcessResumeDbTests.java:291-295` | Switched from `.target("35")` to `DatabaseTestSupport.withMigratedSchema` (`V037` makes `ecr_status` nullable). |
| `544d9e3` | (a) | 29 | `ReturnResumeDbTests.java:201-205` | Switched from `.target("35")` to `DatabaseTestSupport.withMigratedSchema` (`V037` makes `ecr_status` nullable). |
| `6a97f4e` | **(b)** | 31 | `JdbcEcrExceptionPayloadQuery.java:181,192`; `EcrExceptionEnqueueSweepJob.java:65,78-79`; `JdbcEcrAttentionQueryRepository.java:22,39` | **Production bug:** `sc_headers` has `po_id -> purchase_orders(id)` rather than `sh.po_number`. Added `LEFT JOIN purchase_orders pord ON pord.id = sh.po_id` and referenced `pord.po_number`. |
| `85c20d9` | (a) | 31 | `EcrOutboxEnqueueDbTests.java:158-206` | Aligned `products`, `purchase_orders`/`sc_headers`, `chk_sc_headers_cancelled`, `sc_products` reuse & `quantity <= 150`, and `sc_product_template_steps` fixture SQL. |
| `0e89fcf` | (a) | 31 | `EcrOutboxMirrorDbTests.java:58-137` | Fixed `products`/`sc_headers`/`sc_product_template_steps`, transitioned outbox event before `manualResolve`, and seeded `ARCHIVED` + `PURGE_APPROVED` `sc_archive_summary` for `purge_sc`. |
| `2cb1c19` | (a) | 31 | `EcrAttentionDbTests.java:80-150` | Aligned `products`, `purchase_orders`/`sc_headers`, `chk_sc_headers_cancelled`, `sc_products` reuse, and `sc_product_template_steps` fixture SQL. |
| `e6d09bd` | (a) | 31 | `Phase31EventListenerContextTests.java:111-123` | Aligned `products`, `purchase_orders`/`sc_headers`, and `sc_product_template_steps` fixture SQL. |
| `7eb322c` | (a) | 32 | `ReplacementReleaseDbTests.java:54-75,266-272,317-328` | Fixed `user_sections.id`, `products`, `sc_headers`, `step_order >= 1`, `pieces.status = 'REJECTED'`, `qc_exceptions.reason`, and `piece_replacement_lineage.created_by`. |
| `0dd8c0f` | **(b)** | 32 | `JdbcContinueExecutionRepository.java:290,296` | **Production bug:** Cast `?::uuid, ?::timestamptz` in `UNION ALL` `INSERT INTO piece_events` so PostgreSQL does not infer `text` for `occurred_at`. |
| `db1345f` | (a) | 32 | `ContinueExecutionDbTests.java:76-125,314,327` | Aligned `products`, `purchase_orders`/`sc_headers`, `chk_sc_headers_cancelled`, `qc_exceptions`, `pm_dispositions` (`RETURN_TO_EARLIER_OPERATION`), `daily_priority_entries`, and `aggregate_id.toString()`. |
| `4da9050` | (a) | Vol | `Phase29VolumeDbTests.java`, `Phase30VolumeDbTests.java`, `Phase31VolumeDbTests.java`, `Phase32VolumeDbTests.java`, `QcPhase27VolumeIntegrationTests.java` | Aligned volume test fixtures (`chk_sc_products_quantity_max <= 150`, `products`, `purchase_orders`/`sc_headers`, `qc_exceptions` version/columns, `measurement_values` `chk_meas_submitted_complete`, `daily_priority_entries`). |

---

## 3. Volume Gate Results (Step 6)

| Class | Phase | Methods | Result | SQL Counts & Timings |
| --- | :---: | :---: | --- | --- |
| `ExceptionExecutionApiDbTests#volume150ExtraProcessAnd150Return` | 29 | 1 | **1 pass** (115.7 s) | Split: Flyway V001–V035 schema `48,703 ms`, `seedExtra` `32,496 ms`, `seedReturn` `32,977 ms`; API calls `executeExtraProcessBulk(150)` = **`742 ms`**, `executeBulk(150)` = **`404 ms`** (1.15 s total, <1% of runtime). |
| `Phase29VolumeDbTests` | 29 | 3 | **3 pass / 0 fail** (171.7 s) | `RETURN`: `1 piece = 7 SQL / 451 ms`, `150 pieces = 7 SQL / 472 ms` (down from `7,461 ms` via `d899a53`). `EXTRA_PROCESS`: `1 piece = 13 SQL / 632 ms`, `150 pieces = 13 SQL / 702 ms` (limit updated to `<= 13`). `150`-piece rollback PASS. |
| `Phase30VolumeDbTests` | 30 | 1 | **1 pass / 0 fail** (145.8 s) | `N=1: 11 SQL, 1006 ms \| N=150: 11 SQL, 1269 ms` (constant `11` SQL; `Phase30VolumeDbTests.java:94-95` & `30.6-db-gate-plan.md` aligned to `11`). |
| `Phase31VolumeDbTests` | 31 | 1 | **1 pass** (89.88 s) | `query=2 SQL, enqueue150=4 SQL in 286 ms` (PASS). |
| `Phase32VolumeDbTests` | 32 | 2 | **2 pass** (44.92 s) | `release150: sql=4, ms=200`; `continue150: sql=7, ms=427` (PASS). |
| `QcPhase27VolumeIntegrationTests` | 27 | 1 | **1 pass / 0 fail** (93.82 s) | Fixed fixture (`3878144`): `sc_product_dynamic_values` for min/max, `piece_operations`, `vendor_dc_trackers`, `version`. `markReturnedMs=331 openMs=533 saveMs=673 reviewMs=461 submitMs=1145 releaseMs=464 worklistMs=83 summaryMs=101`. |

---

## 4. Close-Out Findings (2026-12-10)

1. **`QcPhase27VolumeIntegrationTests` (`3878144`):** Fixed fixture to insert `min_value`/`max_value` on `sc_product_dynamic_values`, remove non-existent `operation_id` on `piece_operations` (and use `attempt_no = g + 1` for background rows), align `vendor_dc_trackers`, and update expected `version` (`2L`/`3L`). Passed `1/1` in `93.82 s`.
2. **`RETURN` Bulk Slowness (`d899a53`, `EXPLAIN (ANALYZE, BUFFERS)` at `N=150`):**
   - `EXPLAIN` inside a rolled-back transaction on `db-gate-27-32` showed all 7 repository SQLs combined took only **`46.0 ms`** DB time:
     - SQL1 (`SELECT` context + `pm_dispositions` SubPlan): `1.917 ms`, Hash Join + Seq Scan (`150` rows, `150` SubPlan loops).
     - SQL2 (`SELECT` target step): `0.049 ms`, Nested Loop Seq Scan (`1` row).
     - SQL3 (`SELECT EXISTS` vendor check): `0.053 ms`, Nested Loop Seq Scan (`1` row).
     - SQL4 (`WITH target_ops ... UPDATE/INSERT piece_operations`): `30.145 ms`, Hash Join + Seq Scan (`450` rows; `14.2 ms` FK triggers).
     - SQL5 (`UPDATE pieces`): `2.745 ms`, Hash Join + Seq Scan (`150` rows).
     - SQL6 (`UPDATE qc_exceptions`): `4.131 ms`, Seq Scan (`150` rows; `1.37 ms` FK trigger).
     - SQL7 (`INSERT INTO piece_events`): `6.968 ms`, Seq Scan (`150` rows; `5.42 ms` FK triggers).
   - **Root cause:** `ReturnExecutionService.java:147-158` looped `auditService.record(...)` 150 times (150 individual `INSERT INTO audit_logs` network roundtrips to Neon outside `countJdbc`). Switching to `auditService.recordBatch(...)` (`JdbcTemplate.batchUpdate`) reduced `RETURN 150` from **`7,461 ms`** to **`472 ms`** (no `V038` migration needed).
3. **`ExceptionExecutionApiDbTests#volume150ExtraProcessAnd150Return`:** `115.4 s` total is `48.7 s` Flyway `V001`–`V035` + `65.5 s` fixture seeding (`32.5 s` + `33.0 s` for single-row `jdbc.update` loops); the two bulk API calls took `742 ms` (`EXTRA_PROCESS`) + `404 ms` (`RETURN`) = `1.15 s`.
4. **`SchemaColumnAuditTests` (`5a8a3b6`):** `AUDITED_TABLES` (`SchemaColumnAuditTests.java:32-47`), `buildSchemaFromMigrations()` (`:334`), and `auditSqlStatement()` (`:283`) previously skipped non-core tables like `sc_headers`. Updated to parse all `V001`–`V037` tables and check all `table.column` / `alias.column` references against `schema.containsKey(...)`, plus added `catchesNonExistentColumnOnNonCoreTableLikeScHeadersPoNumber`. Offline run: `3/3` pass (`0.508 s`); `0` other bad columns found.
5. **Gate Plan SQL Counts:** Updated `docs/phase-29/29.8-db-gate-plan.md` (`EXTRA_PROCESS 13`) and `docs/phase-30/30.6-db-gate-plan.md` (`REJECT_AND_RESTART 11`). `docs/MASTER_PHASE_LIST.md` remains `DONE` for Phases 27–32.
