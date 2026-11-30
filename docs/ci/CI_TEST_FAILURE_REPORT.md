# Velan Production — Backend CI Test Failure Report

**Date:** 2026-11-30  
**Scope:** Read-only root-cause investigation of GitHub Actions CI failure (`./mvnw -B clean verify`, `Tests run: 150, Failures: 0, Errors: 5, Skipped: 0`).  
**Status:** Investigation complete; **no application source code, tests, configuration, migrations, or workflows modified**.

---

## 1. Executive Summary

All **5** CI errors occur because **five Phase 8 integration tests** connect directly to the `public` schema of `DATABASE_URL` (`velan_ci` in GitHub Actions) via `DatabaseTestSupport.openDataSource(cfg)` or `DatabaseTestSupport.openJdbcTemplate(cfg)` **without** running Flyway migrations or using `DatabaseTestSupport.withMigratedSchema(...)`.

In GitHub Actions (`.github/workflows/ci.yml`), the `postgres:18` service starts with an **empty** `velan_ci` database and `SPRING_PROFILES_ACTIVE: local` (which disables Flyway). Consequently, every test that uses `DatabaseTestSupport.withMigratedSchema(...)` or `withIsolatedSchema(...)` (145 tests) passes, while the **5 tests** that query `outbox_events`, `audit_logs`, `idempotency_keys`, `shedlock`, and `files` in the unmigrated `public` schema fail with PostgreSQL relation-not-found errors (`PSQLException: ERROR: relation "..." does not exist`).

The SQL fragment `VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)` in the CI log comes directly from `FileMetadataRepository.insert(...)` (`FileMetadataRepository.java:29`), triggered by `FileStorageAndServiceTests.dbUploadDownloadAndDeleteWork()`.

---

## 2. CI Execution Details

From `.github/workflows/ci.yml` (lines 9–52):
- **Runner:** `ubuntu-latest`
- **Service Container:** `postgres:18` on `localhost:5432`, `POSTGRES_DB=velan_ci`, `POSTGRES_USER=velan_ci`, `POSTGRES_PASSWORD=ci_only_password` (empty database on every workflow run)
- **Working Directory:** `backend`
- **Java:** Temurin `25` (`actions/setup-java@v4`)
- **Command:** `./mvnw -B clean verify`
- **Environment Variables:**
  - `SPRING_PROFILES_ACTIVE: local` (`application-local.yml` sets `spring.flyway.enabled: false` and excludes `DataSourceAutoConfiguration` and `FlywayAutoConfiguration`)
  - `DATABASE_URL: jdbc:postgresql://localhost:5432/velan_ci`
  - `DATABASE_DIRECT_URL: jdbc:postgresql://localhost:5432/velan_ci`
  - `DB_USER: velan_ci`
  - `DB_PASSWORD: ci_only_password`
  - `REQUIRE_DB_TESTS: 'true'`
- **Artifact Upload:** `actions/upload-artifact@v4` uploads `backend/target/surefire-reports/` on `if: failure()`.

---

## 3. Test Execution Statistics

- **Reported CI Run:** `Tests run: 150, Failures: 0, Errors: 5, Skipped: 0` (Maven Surefire `3.6.1`, `velan-production-backend`)
- **Local `backend/target/surefire-reports/`:** Contains results from the latest local run against the pre-migrated Neon development database (`Tests run: 150, Failures: 0, Errors: 0, Skipped: 0`); CI failure XML artifacts from `ubuntu-latest` are not present on the local filesystem (and `gh` CLI is not authenticated locally).

---

## 4. The Five Test Errors

| # | Test Class | Test Method | Target Table (`public` schema) | Source Location |
|---|---|---|---|---|
| 1 | `OutboxServiceTests` | `enqueuePersistsInCallerTransactionAndRollsBackCleanly` | `outbox_events` (`V012`) | `backend/src/test/java/com/velan/production/integration/internal/application/OutboxServiceTests.java:65-78` |
| 2 | `AuditServiceIntegrationTests` | `recordAndQueryAndTransactionSemanticsWork` | `audit_logs` (`V001`) | `backend/src/test/java/com/velan/production/shared/audit/AuditServiceIntegrationTests.java:21-45` |
| 3 | `IdempotencyServiceTests` | `beginCompleteReplayAndConflictsWork` | `idempotency_keys` (`V001`) | `backend/src/test/java/com/velan/production/shared/idempotency/IdempotencyServiceTests.java:18-40` |
| 4 | `SchedulingAndShedLockTests` | `shedLockAllowsOnlyOneExecutionAcrossCompetingCallers` | `shedlock` (`V001`) | `backend/src/test/java/com/velan/production/shared/scheduling/SchedulingAndShedLockTests.java:34-55` |
| 5 | `FileStorageAndServiceTests` | `dbUploadDownloadAndDeleteWork` | `files` (`V001`) | `backend/src/test/java/com/velan/production/shared/storage/FileStorageAndServiceTests.java:89-105` |

---

## 5. Exception Details & SQL Statement Analysis

> [!NOTE]
> Exact CI XML stack traces are in the GitHub Actions `surefire-reports` artifact (not locally cached; `gh` CLI is unauthenticated). However, the exact failing SQL and Spring/JDBC exception mechanism are confirmed from source inspection:

1. **`FileStorageAndServiceTests.dbUploadDownloadAndDeleteWork` → `FileMetadataRepository.insert` (`FileMetadataRepository.java:27-39`):**
   ```sql
   INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by, uploaded_at)
   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
   ```
   - **Confirmed match:** This is the **only** 9-parameter `VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)` SQL statement in `backend/src/main/java`.
   - **Exception:** Spring `BadSqlGrammarException` wrapping `org.postgresql.util.PSQLException: ERROR: relation "files" does not exist`.
2. **`OutboxServiceTests.enqueuePersistsInCallerTransactionAndRollsBackCleanly` (`OutboxServiceTests.java:72-78`):**
   - Executes `INSERT INTO outbox_events (...) VALUES (?, ?, ?, ?, ?::jsonb, ?, 0, ?, ?, ?)` on `velan_ci.public` → `BadSqlGrammarException` / `PSQLException: ERROR: relation "outbox_events" does not exist`.
3. **`AuditServiceIntegrationTests.recordAndQueryAndTransactionSemanticsWork` (`AuditServiceIntegrationTests.java:22-45`):**
   - Calls `AuditService.record(...)` → `AuditLogRepository.insert(...)` (`AuditLogRepository.java:41`) on `velan_ci.public` → `BadSqlGrammarException` / `PSQLException: ERROR: relation "audit_logs" does not exist`.
4. **`IdempotencyServiceTests.beginCompleteReplayAndConflictsWork` (`IdempotencyServiceTests.java:19-40`):**
   - Calls `IdempotencyService.begin(...)` (`IdempotencyService.java:36-45`) on `velan_ci.public` → `BadSqlGrammarException` / `PSQLException: ERROR: relation "idempotency_keys" does not exist`.
5. **`SchedulingAndShedLockTests.shedLockAllowsOnlyOneExecutionAcrossCompetingCallers` (`SchedulingAndShedLockTests.java:35-55`):**
   - Calls `JdbcTemplateLockProvider.lock(...)` targeting `"shedlock"` on `velan_ci.public` → `UncategorizedSQLException` / `BadSqlGrammarException` / `PSQLException: ERROR: relation "shedlock" does not exist`.

*(Note: `CacheAndInvalidatorTests.evictAfterCommitRespectsTransactionCommitAndRollback` also uses `openDataSource(cfg)` at line 92, but only for `DataSourceTransactionManager` commit/rollback callbacks without querying any table, so it passes on an empty database.)*

---

## 6. Root Cause Analysis

- **Primary Root Cause (Test Code — Phase 8 Legacy Pattern):**
  - These 5 Phase 8 tests predate `DatabaseTestSupport.withMigratedSchema(...)` (added later in Phase 8.10 / Phase 9). They call `DatabaseTestSupport.requireDatabaseUrl()` + `openDataSource(cfg)` / `openJdbcTemplate(cfg)`, which assumes the target database's `public` schema has already been migrated.
  - Every other DB test in the repository uses either `DatabaseTestSupport.withMigratedSchema(...)` (which creates a dedicated schema and runs Flyway `V001`–`V018`) or `DatabaseTestSupport.withIsolatedSchema(...)` (e.g., `AuditingTests`, `MigrationTests`), or runs `SELECT 1` (`NeonConnectivityTests`).
- **Why Local Passed While CI Failed:**
  - Locally, `.env` points to a persistent Neon development database whose `public` schema already had `V001`–`V018` applied.
  - In CI, `postgres:18` is ephemeral and starts completely empty on every run, with `SPRING_PROFILES_ACTIVE: local` (`spring.flyway.enabled: false`).

---

## 7. Supporting Evidence

- `.github/workflows/ci.yml:13-37` — fresh `postgres:18` container (`velan_ci`) with `REQUIRE_DB_TESTS: 'true'` and `SPRING_PROFILES_ACTIVE: local`.
- `backend/src/main/resources/application-local.yml:3-15` — excludes `FlywayAutoConfiguration` and sets `spring.flyway.enabled: false`.
- `backend/src/test/java/com/velan/production/shared/persistence/DatabaseTestSupport.java:130-139, 184-202` — `openDataSource` / `openJdbcTemplate` do not run Flyway; `withMigratedSchema` creates and migrates an isolated schema.
- `backend/src/main/java/com/velan/production/shared/storage/FileMetadataRepository.java:27-39` — exact match for `VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`.

---

## 8. Files & Line Numbers Involved

- `.github/workflows/ci.yml` (lines 13–52)
- `backend/src/test/java/com/velan/production/integration/internal/application/OutboxServiceTests.java` (lines 65–138)
- `backend/src/test/java/com/velan/production/shared/audit/AuditServiceIntegrationTests.java` (lines 20–68)
- `backend/src/test/java/com/velan/production/shared/idempotency/IdempotencyServiceTests.java` (lines 17–42)
- `backend/src/test/java/com/velan/production/shared/scheduling/SchedulingAndShedLockTests.java` (lines 33–63)
- `backend/src/test/java/com/velan/production/shared/storage/FileStorageAndServiceTests.java` (lines 88–113)
- `backend/src/main/java/com/velan/production/shared/storage/FileMetadataRepository.java` (lines 27–39, SQL statement only; application code itself is valid)

---

## 9. Local Reproduction Results

- **Local full suite (`.env` with pre-migrated Neon dev DB):** `Tests run: 150, Failures: 0, Errors: 0, Skipped: 0` (from `backend/target/surefire-reports/`).
- **Empty `postgres:18` reproduction:** Not executed locally (no local `postgres:18` instance running; production/Neon DB not modified, per strict read-only rules). Exact failure mechanism is deterministically confirmed from `ci.yml` + `DatabaseTestSupport` + the 5 test files.

---

## 10. Recommended Fixes (Separated from Confirmed Findings)

1. **Migrate the 5 tests to `DatabaseTestSupport.withMigratedSchema(...)` (Recommended, Primary Fix):**
   - Update `OutboxServiceTests`, `AuditServiceIntegrationTests`, `IdempotencyServiceTests`, `SchedulingAndShedLockTests`, and `FileStorageAndServiceTests.dbUploadDownloadAndDeleteWork` to wrap their DB calls in `DatabaseTestSupport.withMigratedSchema(DatabaseTestSupport.requireDirectOrPooledUrl(), ..., (conn, schema) -> { ... })` using `DatabaseTestSupport.getSharedDataSource(cfg, schema)`.
   - Benefit: makes all 150 tests 100% self-contained against any empty PostgreSQL database (CI `postgres:18`, Testcontainers, or fresh Neon branch) without relying on a pre-migrated `public` schema.
   - *(Note: also verify `CacheAndInvalidatorTests.evictAfterCommitRespectsTransactionCommitAndRollback` and `HealthProbesTests` remain green; they do not require schema tables.)*

---

## 11. Priority Classification

- **Priority:** **Critical** — Blocks the `backend` CI job on `main`, which in turn blocks `docker` and `deploy-staging` in `.github/workflows/ci.yml`.

---

## 12. GitHub Actions Diagnostic Improvements

1. **Print failed test details to CI logs on failure:** Add a `if: failure()` step in `.github/workflows/ci.yml` that prints `TEST-*.xml` / `*.txt` failure/error blocks from `backend/target/surefire-reports/` so root causes are immediately visible in the GitHub Actions log without downloading artifacts.
2. **Set `retention-days` on `surefire-reports` artifact:** E.g., `retention-days: 14`.
3. **Use `SPRING_PROFILES_ACTIVE: test` in CI `backend` job** (or keep `local` intentionally if testing `local` profile defaults, though `test` is purpose-built for automated test runs).

---

## 13. Final Assessment

- **Classification:** **Test Code + CI Environment Interaction** (not an application code bug). All production Java code, Flyway migrations (`V001`–`V018`), and SQL statements (`FileMetadataRepository`, `AuditLogRepository`, `IdempotencyService`, `OutboxService`, ShedLock) are valid; the 5 tests simply need to use `DatabaseTestSupport.withMigratedSchema(...)` like the rest of the suite.
