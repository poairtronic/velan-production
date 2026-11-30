# Velan Production — Backend CI Test Fix Report

**Date:** 2026-11-30  
**Scope:** Fix the five Phase 8 integration test errors on fresh PostgreSQL databases and improve GitHub Actions CI failure diagnostics.  
**Status:** Completed and verified (`Tests run: 150, Failures: 0, Errors: 0, Skipped: 0`).

---

## 1. Five Test Fixes Implemented

All five integration tests that previously queried the unmigrated `public` schema via `DatabaseTestSupport.requireDatabaseUrl()` and `openDataSource(...)` / `openJdbcTemplate(...)` were refactored to use `DatabaseTestSupport.requireDirectOrPooledUrl()`, `DatabaseTestSupport.withMigratedSchema(...)`, and `DatabaseTestSupport.getSharedDataSource(cfg, schema)`:

1. `OutboxServiceTests.enqueuePersistsInCallerTransactionAndRollsBackCleanly`
2. `AuditServiceIntegrationTests.recordAndQueryAndTransactionSemanticsWork`
3. `IdempotencyServiceTests.beginCompleteReplayAndConflictsWork`
4. `SchedulingAndShedLockTests.shedLockAllowsOnlyOneExecutionAcrossCompetingCallers`
5. `FileStorageAndServiceTests.dbUploadDownloadAndDeleteWork`

---

## 2. Files Modified

- `backend/src/test/java/com/velan/production/integration/internal/application/OutboxServiceTests.java`
- `backend/src/test/java/com/velan/production/shared/audit/AuditServiceIntegrationTests.java`
- `backend/src/test/java/com/velan/production/shared/idempotency/IdempotencyServiceTests.java`
- `backend/src/test/java/com/velan/production/shared/scheduling/SchedulingAndShedLockTests.java`
- `backend/src/test/java/com/velan/production/shared/storage/FileStorageAndServiceTests.java`
- `.github/workflows/ci.yml`

`git status --short` confirms only these 6 tracked files were modified (plus `docs/ci/` reports).

---

## 3. Explanation of Each Correction

Each of the five tests was updated to follow the established `DatabaseTestSupport` isolated-schema pattern used by the rest of the test suite:

- **`OutboxServiceTests` (`OutboxServiceTests.java:65-132`):** Wrapped `enqueuePersistsInCallerTransactionAndRollsBackCleanly` in `DatabaseTestSupport.withMigratedSchema(cfg, "velan_outbox_test", (conn, schema) -> { ... })`, obtaining the pooled `DataSource` via `DatabaseTestSupport.getSharedDataSource(cfg, schema)`. `JdbcTemplate` and `DataSourceTransactionManager` / `TransactionTemplate` now share the schema-scoped pool (`SET search_path TO <schema>`), preserving transaction commit, `status.setRollbackOnly()` rollback assertions, and `outbox_events` verification.
- **`AuditServiceIntegrationTests` (`AuditServiceIntegrationTests.java:21-70`):** Wrapped `recordAndQueryAndTransactionSemanticsWork` in `DatabaseTestSupport.withMigratedSchema(cfg, "velan_audit_test", (conn, schema) -> { ... })` using `getSharedDataSource(cfg, schema)`, preserving `AuditService.record(...)`, `AuditQueryService.search(...)`, rollback behavior, and invalid sort-column rejection.
- **`IdempotencyServiceTests` (`IdempotencyServiceTests.java:18-44`):** Wrapped `beginCompleteReplayAndConflictsWork` in `DatabaseTestSupport.withMigratedSchema(cfg, "velan_idemp_test", (conn, schema) -> { ... })` with `new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema))`, preserving `begin`, `complete`, replay, and `ConflictException` assertions.
- **`SchedulingAndShedLockTests` (`SchedulingAndShedLockTests.java:34-65`):** Wrapped `shedLockAllowsOnlyOneExecutionAcrossCompetingCallers` in `DatabaseTestSupport.withMigratedSchema(dbCfg, "velan_shedlock_test", (conn, schema) -> { ... })` with `new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(dbCfg, schema))`, so `JdbcTemplateLockProvider` targets `shedlock` in the migrated isolated schema while preserving competing-caller exclusion assertions.
- **`FileStorageAndServiceTests` (`FileStorageAndServiceTests.java:89-115`):** Wrapped `dbUploadDownloadAndDeleteWork` in `DatabaseTestSupport.withMigratedSchema(cfg, "velan_files_test", (conn, schema) -> { ... })` with `new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema))`, so `FileMetadataRepository` executes against `files` in the migrated isolated schema while preserving upload, download, storage key, and delete assertions.

**Schema migration & cleanup guarantees:**
- `DatabaseTestSupport.withMigratedSchema` runs Flyway migrations `V001`–`V018` against the isolated `velan_test_shared_*` schema.
- Before every test execution, `withMigratedSchema` acquires an exclusive lock and truncates all non-seed tables (`RESTART IDENTITY CASCADE`), ensuring isolation even if a preceding test failed.
- A JVM shutdown hook closes the `HikariDataSource` and executes `DROP SCHEMA IF EXISTS <schema> CASCADE`.

---

## 4. Fresh PostgreSQL Test Results

Validated locally against a completely fresh, empty PostgreSQL 18 database (`velan_ci`, owned by `velan_ci`, verified with `\dt` showing zero tables in `public` prior to test execution) using the exact GitHub Actions CI environment variables:

- `SPRING_PROFILES_ACTIVE=local`
- `DATABASE_URL=jdbc:postgresql://localhost:5432/velan_ci`
- `DATABASE_DIRECT_URL=jdbc:postgresql://localhost:5432/velan_ci`
- `DB_USER=velan_ci`
- `DB_PASSWORD=ci_only_password`
- `REQUIRE_DB_TESTS=true`

Post-test verification with `psql` confirmed:
- `public` schema remained empty (`Did not find any tables.`).
- Isolated `velan_test_shared_*` schema was cleanly dropped on JVM shutdown (`\dn` showed only `public`).

---

## 5. Full Maven Build Result

Command executed in `backend/`:

```powershell
.\mvnw.cmd -B clean verify
```

Result:
- **Tests run:** `150`
- **Failures:** `0`
- **Errors:** `0`
- **Skipped:** `0`
- **Build Status:** `BUILD SUCCESS` (`02:26 min`)

---

## 6. GitHub Actions Workflow Changes

Updated `.github/workflows/ci.yml` in the `backend` job:
1. Added `Print surefire failure details` (`if: failure()`) immediately after `./mvnw -B clean verify` to print any `target/surefire-reports/*.txt` files containing `FAILURE` or `ERROR` directly to the GitHub Actions log.
2. Added `retention-days: 14` to the `Upload surefire reports on failure` (`actions/upload-artifact@v4`) step while keeping `path: backend/target/surefire-reports/`.
3. **Spring profile evaluation:** Kept `SPRING_PROFILES_ACTIVE: local` unchanged. Inspection of `application-local.yml` and `application-test.yml` confirms both intentionally exclude `DataSourceAutoConfiguration` and `FlywayAutoConfiguration` (`spring.flyway.enabled: false`) for Spring Boot context tests, while DB-backed tests manage their own Flyway-migrated schemas via `DatabaseTestSupport`.

---

## 7. Confirmation of No Production Business Logic Changes

No files under `backend/src/main/java/`, `backend/src/main/resources/`, or `frontend/` were modified. No Flyway migrations (`V001`–`V018`) were modified. All existing test assertions and coverage were preserved without weakening or skipping any tests.

---

## 8. Remaining Issues

- **None for backend tests or CI configuration.** Changes are currently local in the working tree (not committed or pushed, per instructions). Once committed and pushed to `main` or a pull request, GitHub Actions `backend`, `frontend`, and `docker` jobs can execute end-to-end.
