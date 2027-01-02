# Velan Production — Release Readiness Checklist

> **Audit Mode:** Read-only. No code changes, no deployments, no live RM calls.
> **Generated:** 2027-01-02 (`velan-production` @ `0912417`, `rm-workflow-system` @ `ed1fae6` local vs `701a6ec` `origin/main`).
> **Local Test Environment:** Backend running on `http://localhost:8080` (`local-db` / `velan_dev`), Frontend running on `http://localhost:5173`.

---

## Executive Summary — Blockers First

| Status | Area | Item | Action Required Before Release |
| --- | --- | --- | --- |
| **BLOCKER** | RM Deployment | **3 local RM vendor-DC commits are NOT pushed/live** (`859c9e5`, `b30cd00`, `ed1fae6`) | Rebase/merge with `origin/main` (`701a6ec`), push, and deploy RM backend + frontend **before** turning on Production vendor flow. |
| **BLOCKER** | RM Env Flags | **RM `render.yaml` is missing integration/vendor flags** (`INTEGRATION_VENDOR_REQUEST_ENABLED`, `INTEGRATION_VENDOR_DC_ENABLED`, `INTEGRATION_QC_VERDICT_ENABLED`, `VENDOR_DC_V2_ENABLED`, `INTEGRATION_API_KEY`, `INTEGRATION_SC_FROM_DATE`) | Verify these exist in Render dashboard for RM; add explicitly if missing. |
| **BLOCKER** | Production `render.yaml` | **Missing RM & Vendor env vars** (`RM_API_BASE_URL`, `RM_INTEGRATION_KEY`, `RM_CONTRACT_VERSION`, `RM_SYNC_MODE`, `RM_INTAKE_ENABLED`, `VENDOR_REQUEST_ENABLED`, `VENDOR_RETURN_QC_ENABLED`, `RM_VENDOR_DC_LIVE`) and **`VENDOR_DC_V2_ENABLED` hardcoded to `"false"`** | Configure required vars in Render dashboard (`staging` and `prod`) and remove/override hardcoded `"false"` when enabling vendor flow. |
| **BLOCKER** | Database Gate | **Pending migrations on `staging` and `prod` could not be verified locally** (no credentials, `psql` not installed) | Run the read-only `flyway_schema_history` + **V100 duplicate queries** below on `staging` and `prod` **before** deploy. |
| **WARNING** | `V100` Index Risk | `V100__work_release_two_step.sql` creates unique indexes on released and unreleased `daily_priority_entries` | Must pass zero-row duplicate check before migrating `staging`/`prod`. |
| **WARNING** | RM Branch Divergence | Local RM is **1 commit behind** `origin/main` (`701a6ec feat(rm): make PO Received Date mandatory on RM creation`) | Pull/merge carefully so PO Received Date validation is preserved. |
| **WARNING** | Production Secrets & Storage | `STORAGE_TYPE` defaults to `disabled` in `staging`/`prod`; `render.yaml` omits R2/SMTP/NOTIFICATIONS vars | Confirm whether R2 attachments and email notifications are intended for this release. |
| **WARNING** | Security Hygiene | `rm-workflow-system/render.yaml` commits literal `ECR_INTERNAL_SECRET` / `RM_INTERNAL_SECRET` values | Rotate secrets and move to `sync: false` in Render dashboard. |
| **WARNING** | Untracked Local File | `scripts/e2e/sc450/last-vendor-proof.json` is untracked in `velan-production` | Do **not** commit; leave excluded from release. |
| **OK** | `velan_dev` Migrations | Backend booted cleanly against `velan_dev` (`local-db`, Flyway enabled, JPA `validate` passed) | `V100`–`V102` are compatible with the running dev schema. |
| **OK** | Localhost Smoke | Frontend (`:5173`) and Backend (`:8080`, `/actuator/health` `200`) running cleanly | Ready for manual testing (see `docs/release/manual-test.md`). |
| **OK** | Recent SQL Fixes | `2126769` (`u.name` fix) and `0912417` (`:runIdORDER` SQL fix, RM-mode open rework stage classification) are on `origin/main` | Already included in this release commit range. |

---

## 1. Pending Migrations Per Database & V100 Duplicate Checks

Recent migrations in `backend/src/main/resources/db/migration/` (tail):
- `V095__vendor_dc_s2_lines_and_vendor_change.sql`
- `V096__vendor_dc_s4_hold_and_rework_actions.sql`
- `V097__vendor_dc_s3_rework_statuses_and_line_closed.sql`
- `V098__vendor_dc_s4_admin_closure.sql`
- `V099__remove_low_notification_priority.sql`
- `V100__work_release_two_step.sql`
- `V101__vendor_return_inward_receipts.sql`
- `V102__reconciliation_ack_category_and_management_view.sql`

### Migration Status by Database

| Database / Schema | Status | Verification Notes |
| --- | --- | --- |
| `velan_dev` (Neon dev branch) | **OK (Verified via Boot)** | Backend started with `SPRING_PROFILES_ACTIVE=local-db`, `FLYWAY_ENABLED=true`, `ddl-auto=validate`, and passed Hibernate validation + live API calls (`/api/v1/dashboard/app`, `/api/v1/worklists/qc/summary`, `/api/v1/notifications/stream`). Run SQL below if you need exact row-by-row history. |
| `staging` | **BLOCKER (Not Checked)** | Staging DB credentials are not present locally and `psql` is not installed on this workstation. Run the SQL queries below against `staging` before deploying. |
| `prod` | **BLOCKER (Not Checked)** | Production DB credentials are not present locally and `psql` is not installed on this workstation. Run the SQL queries below against `prod` before deploying. |

### SQL to Check Applied & Pending Migrations (`staging`, `prod`, or `velan_dev`)

```sql
-- 1. Check highest applied Flyway version and any failed migrations
SELECT installed_rank, version, description, type, script, installed_on, success
FROM flyway_schema_history
ORDER BY installed_rank DESC
LIMIT 20;

-- 2. Verify whether V100, V101, V102 are already applied
SELECT version, description, success, installed_on
FROM flyway_schema_history
WHERE version IN ('095','096','097','098','099','100','101','102')
ORDER BY version;
```

### Mandatory Pre-V100 Duplicate Queries (Run BEFORE Applying `V100`)

`V100__work_release_two_step.sql` performs:
1. Adds `is_released` (`DEFAULT TRUE`), backfills `released_by`/`released_at`, then alters `is_released DEFAULT FALSE`.
2. Replaces `uq_dpe_active_date_operator_rank` with partial unique index `WHERE status = 'ACTIVE' AND is_released = TRUE`.
3. Replaces `uq_dpe_active_date_operator_step` with partial unique index `WHERE status = 'ACTIVE' AND is_released = TRUE`.
4. Adds `uq_dpe_unreleased_operator_step` on `(operator_id, sc_product_id, snapshot_step_id) WHERE status = 'ACTIVE' AND is_released = FALSE`.
5. Seeds `WORK_RELEASE` permission for `ADMIN` only (`ON CONFLICT DO NOTHING`).

Run these read-only queries first; **all three must return 0 rows**:

```sql
-- Check A: Duplicates that would break uq_dpe_active_date_operator_rank
-- (After V100 backfill, all existing rows have is_released = TRUE)
SELECT priority_date, operator_id, priority_rank, COUNT(*) AS cnt, ARRAY_AGG(id) AS entry_ids
FROM daily_priority_entries
WHERE status = 'ACTIVE'
GROUP BY priority_date, operator_id, priority_rank
HAVING COUNT(*) > 1;

-- Check B: Duplicates that would break uq_dpe_active_date_operator_step
SELECT priority_date, operator_id, sc_product_id, snapshot_step_id, COUNT(*) AS cnt, ARRAY_AGG(id) AS entry_ids
FROM daily_priority_entries
WHERE status = 'ACTIVE'
GROUP BY priority_date, operator_id, sc_product_id, snapshot_step_id
HAVING COUNT(*) > 1;

-- Check C: Potential duplicates across unreleased entries (if V100 is partially re-run or column exists)
-- Only run Check C if is_released already exists:
SELECT operator_id, sc_product_id, snapshot_step_id, COUNT(*) AS cnt, ARRAY_AGG(id) AS entry_ids
FROM daily_priority_entries
WHERE status = 'ACTIVE'
GROUP BY operator_id, sc_product_id, snapshot_step_id
HAVING COUNT(*) > 1;
```

> **Note:** For Check C, if duplicates exist across *different* `priority_date` values before V100 runs, that is safe during V100 itself because all existing rows are backfilled as `is_released = TRUE`. Check C identifies rows that would collide if any are later pulled back to unreleased on the same `(operator_id, sc_product_id, snapshot_step_id)`.

### Post-V101 / V102 Sanity Checks (Run After Migrate)

```sql
SELECT table_name FROM information_schema.tables
WHERE table_name IN ('vendor_return_inward_receipts', 'vendor_return_inward_receipt_items');

SELECT column_name, data_type, column_default
FROM information_schema.columns
WHERE table_name = 'reconciliation_acknowledgements'
  AND column_name IN ('resolution_category', 'linked_reference_id');

SELECT r.name, rp.permission
FROM role_permissions rp
JOIN roles r ON r.id = rp.role_id
WHERE rp.permission IN ('WORK_RELEASE', 'RECONCILIATION_VIEW')
ORDER BY rp.permission, r.name;
```

---

## 2. Environment Variables & Flags Matrix

Values verified from `backend/src/main/resources/application.yml`, `application-staging.yml`, `application-prod.yml`, and `render.yaml`.

### A. RM Integration & Vendor Flow Flags (Critical)

| Variable | `application.yml` Default | `staging` (`application-staging.yml`) | `prod` (`application-prod.yml`) | `render.yaml` (`staging` / `prod`) | Status |
| --- | --- | --- | --- | --- | --- |
| `RM_SYNC_ENABLED` | `false` | *(inherits `false`)* | *(inherits `false`)* | `sync: false` (both) | **WARNING** — confirm dashboard value |
| `RM_SYNC_MODE` | `DISABLED` | *(inherits `DISABLED`)* | *(inherits `DISABLED`)* | **Missing** | **BLOCKER** — must be `LIVE` (not `FAKE`/`DISABLED`) when enabling RM |
| `RM_API_BASE_URL` | `""` | *(inherits `""`)* | *(inherits `""`)* | **Missing** | **BLOCKER** — required for live RM API calls |
| `RM_INTEGRATION_KEY` | `""` | *(inherits `""`)* | *(inherits `""`)* | **Missing** | **BLOCKER** — must match RM `INTEGRATION_API_KEY` |
| `RM_CONTRACT_VERSION` | `LEGACY` | *(inherits `LEGACY`)* | *(inherits `LEGACY`)* | **Missing** | **BLOCKER** — must be `V1` for vendor DC contract |
| `RM_INTAKE_ENABLED` | `false` | *(inherits `false`)* | *(inherits `false`)* | **Missing** | **BLOCKER** — auto-intake/polling stays OFF unless explicitly `true` |
| `RM_INTAKE_POLL_INTERVAL` | `PT30S` | *(inherits)* | *(inherits)* | Missing | **OK** (good default) |
| `RM_INTAKE_BATCH_SIZE` | `20` | *(inherits)* | *(inherits)* | Missing | **OK** |
| `RM_INTAKE_TIME_BUDGET` | `PT20S` | *(inherits)* | *(inherits)* | Missing | **OK** |
| `RM_INTAKE_MAX_RETRIES` | `3` | *(inherits)* | *(inherits)* | Missing | **OK** |
| `RM_ABSENCE_GRACE_PERIOD` | `PT10M` | *(inherits)* | *(inherits)* | Missing | **OK** |
| `VENDOR_REQUEST_ENABLED` | `false` | *(inherits `false`)* | *(inherits `false`)* | **Missing** | **BLOCKER** for vendor flow (set `true` only after RM commits are live) |
| `VENDOR_RETURN_QC_ENABLED` | `false` | *(inherits `false`)* | *(inherits `false`)* | **Missing** | **BLOCKER** for vendor return QC inward/verdict |
| `RM_VENDOR_DC_LIVE` | `false` | *(inherits `false`)* | *(inherits `false`)* | **Missing** | **WARNING** — confirm intended rollout state (`true` vs `false`) |
| `VENDOR_DC_V2_ENABLED` | `false` | *(inherits `false`)* | *(inherits `false`)* | **Hardcoded `"false"`** (both) | **BLOCKER** for V2 vendor DC flow — must change to `"true"` when ready |
| `VENDOR_REQUEST_DISPATCH_INTERVAL` | `PT10S` | *(inherits)* | *(inherits)* | Missing | **OK** |
| `VENDOR_REQUEST_POLL_INTERVAL` | `PT60S` | *(inherits)* | *(inherits)* | Missing | **OK** |
| `VENDOR_REQUEST_POLL_BATCH_SIZE` | `50` | *(inherits)* | *(inherits)* | Missing | **OK** |
| `VENDOR_REQUEST_POLL_TIME_BUDGET` | `PT2M` | *(inherits)* | *(inherits)* | Missing | **OK** |
| `INTEGRATION_SC_FROM_DATE` | *(RM-side / local `.env`)* | Not set | Not set | Not set | **WARNING** — set on RM side to avoid backfilling historical SCs |
| `RM_SERVICE_USERNAME` / `RM_SERVICE_PASSWORD` | `""` | *(inherits)* | *(inherits)* | Missing | **OK** if using `RM_INTEGRATION_KEY` |
| `ECR_SEND_ENABLED` | `false` | *(inherits `false`)* | *(inherits `false`)* | `sync: false` (both) | **WARNING** — keep `false` unless ECR bridge is live |
| `ECR_SEND_MODE` | `DISABLED` | *(inherits `DISABLED`)* | *(inherits `DISABLED`)* | Missing | **WARNING** |
| `ECR_API_BASE_URL` / `ECR_INTERNAL_SECRET` | `""` | *(inherits)* | *(inherits)* | Missing | **WARNING** (required only if `ECR_SEND_ENABLED=true`) |

### B. Core Infrastructure, Database, Security & Auth

| Variable | Default (`application.yml`) | `staging` | `prod` | `render.yaml` | Status |
| --- | --- | --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `local` | `staging` | `prod` | `staging` / `prod` (explicit) | **OK** |
| `PORT` | `8080` | `8080` | `8080` | `sync: false` | **OK** |
| `TZ` | `UTC` | `UTC` | `UTC` | `sync: false` | **OK** |
| `LOG_LEVEL` | `INFO` (profile) | `INFO` | `INFO` | `sync: false` | **OK** |
| `CORS_ALLOWED_ORIGINS` | `""` | **Required** (`require-cors-origins: true`) | **Required** | `sync: false` | **OK** (fail-fast) |
| `DATABASE_URL` | `""` | **Required** (pooled `-pooler:5432`) | **Required** | `sync: false` | **OK** (fail-fast) |
| `DATABASE_DIRECT_URL` | `""` | **Required** (direct `:5432` for Flyway) | **Required** | `sync: false` | **OK** (fail-fast) |
| `DB_USER` / `DB_PASSWORD` | `""` | **Required** | **Required** | `sync: false` | **OK** (fail-fast) |
| `DB_POOL_MAX_SIZE` | `5` | `5` | `5` | `sync: false` | **OK** |
| `FLYWAY_ENABLED` | `true` (profile) | `true` | `true` | *(profile default)* | **OK** |
| `FLYWAY_USER` / `FLYWAY_PASSWORD` | `""` | Required for Flyway | Required for Flyway | `sync: false` | **OK** |
| `JWT_SECRET` | `""` | **Required** (Base64, >= 256 bits) | **Required** | `sync: false` | **OK** (fail-fast) |
| `JWT_ACCESS_TTL` / `JWT_REFRESH_TTL` | `PT1H` / `PT12H` | *(inherits)* | *(inherits)* | `sync: false` | **OK** |
| `BCRYPT_STRENGTH` | `12` | *(inherits)* | *(inherits)* | `sync: false` | **OK** |
| `AUTH_LOCKOUT_MAX_ATTEMPTS` / `AUTH_LOCKOUT_DURATION` | `5` / `PT15M` | *(inherits)* | *(inherits)* | `sync: false` | **OK** |
| `AUTH_LOGIN_RATE_LIMIT_PER_MINUTE` | `30` | *(inherits)* | *(inherits)* | `sync: false` | **OK** |
| `BOOTSTRAP_ADMIN_*` (`LOGIN`, `PASSWORD`, `EMPLOYEE_ID`, `NAME`, `MUST_CHANGE_PASSWORD`) | `""` (`true` for must-change) | *(inherits)* | *(inherits)* | `sync: false` | **WARNING** — ensure `MUST_CHANGE_PASSWORD=true` on initial prod seed |

### C. Storage, Notifications & Email

| Variable | Default (`application.yml`) | `staging` | `prod` | `render.yaml` | Status |
| --- | --- | --- | --- | --- | --- |
| `STORAGE_TYPE` | `disabled` | `disabled` | `disabled` | **Missing** | **WARNING** — set `r2` + R2 keys if attachments must work in prod |
| `R2_ENDPOINT`, `R2_BUCKET`, `R2_REGION`, `R2_ACCESS_KEY`, `R2_SECRET_KEY` | `""` (`auto` region) | *(inherits)* | *(inherits)* | Missing | **WARNING** (needed only when `STORAGE_TYPE=r2`) |
| `NOTIFICATIONS_ENABLED` / `NOTIFICATIONS_SSE_ENABLED` | `true` / `true` | *(inherits)* | `true` / `true` | Missing | **OK** |
| `EMAIL_SEND_MODE` / `SMTP_*` | `DISABLED` / `""` | *(inherits)* | *(inherits)* | Missing | **WARNING** — email delivery stays disabled unless configured |
| `SCHEDULING_ENABLED` / `SCHEDULING_ZONE` | `true` / `Asia/Kolkata` | *(inherits)* | *(inherits)* | Missing | **OK** |

### D. Frontend Build Variable

| Variable | Default (`vite.config.ts`) | Production Requirement | Status |
| --- | --- | --- | --- |
| `VITE_API_BASE_URL` | `http://localhost:8080/api/v1` (dev only) | **Required** at build time (`vite.config.ts` throws error if missing in production build) | **OK** (fail-fast) |

---

## 3. RM Repo Commits & Flags Not Live (`rm-workflow-system`)

Compared local `c:\Users\Admin\OneDrive\Desktop\rm-workflow-system` (`HEAD` = `ed1fae6`) against `origin/main` (`701a6ec`). No `git fetch` or live RM calls were performed.

### A. Unpushed Local RM Commits Needed by Vendor Flow (**BLOCKER**)

| Commit | Date | Summary | Files Touched |
| --- | --- | --- | --- |
| `859c9e5` | 2026-12-30 | `fix(vendor-dc): resolve audit findings BUG-03,04,05,07,08,11,12 for Production-linked lines` | 14 files (+1224 / -237): `delivery-challan.controller.ts`, `delivery-challan.service.ts`, `rework-re-dispatch.dto.ts`, `dc-rework-item.entity.ts`, `integration-vendor-request.service.ts`, `ActiveCustodyBoard.tsx`, `CreateReworkDcModal.tsx`, `DcMovementsWorkspaceView.tsx`, `ReconciliationGrid.tsx`, `ReworkQueueTable.tsx`, `useNotifications.ts`, `DockReceiptWorkspace.tsx`, `api.ts`, `delivery-challan.dto.ts` |
| `b30cd00` | 2026-12-31 | `fix(vendor-dc): do not settle rework cycle on MARKED_OKAY alone for dcLineClosed` | 4 files (+149 / -5): `integration-vendor-request.service.ts`, `delivery-challan-s3.spec.ts`, `vendor-flow-s1-s5.db.spec.ts`, `VENDOR_DC_CONTRACT.md` |
| `ed1fae6` | 2026-12-31 | `fix(vendor-dc): include parentReworkRef descendants in dcLineClosed evaluation` | 2 files (+247 / -5): `integration-vendor-request.service.ts`, `vendor-flow-s1-s5.db.spec.ts` |

### B. Commit on `origin/main` Missing Locally (**WARNING**)

| Commit | Summary |
| --- | --- |
| `701a6ec` | `feat(rm): make PO Received Date mandatory on RM creation` |

Local RM must rebase/merge `origin/main` (`701a6ec`) before pushing and deploying.

### C. RM Env Flags Referenced in Code vs `rm-workflow-system/render.yaml`

| RM Env Flag | Present in RM `render.yaml`? | Status |
| --- | --- | --- |
| `INTEGRATION_VENDOR_REQUEST_ENABLED` | **NO** | **BLOCKER** — required on RM backend for vendor request intake |
| `INTEGRATION_VENDOR_DC_ENABLED` | **NO** | **BLOCKER** — required on RM backend for vendor DC sync |
| `INTEGRATION_QC_VERDICT_ENABLED` | **NO** | **BLOCKER** — required on RM backend to accept QC verdicts from Production |
| `VENDOR_DC_V2_ENABLED` | **NO** | **BLOCKER** — must match Production `VENDOR_DC_V2_ENABLED` |
| `INTEGRATION_API_KEY` | **NO** | **BLOCKER** — must match Production `RM_INTEGRATION_KEY` |
| `INTEGRATION_SC_FROM_DATE` | **NO** | **WARNING** — set cutover timestamp to avoid syncing historical SCs |
| `ECR_INTERNAL_SECRET`, `RM_INTERNAL_SECRET` | **YES (hardcoded literal!)** | **WARNING** — rotate and move to `sync: false` in Render dashboard |
| `TYPEORM_SYNC` | **YES (`"true"`)** | **WARNING** — verify startup migrations (`AddClosureColumnsToDcReworkItems` in `80e7e6d`) before deploy |

---

## 4. Test Data & Test Users That Must Not Reach Live DB

Never run `scripts/dev-seed/*`, `scripts/dev/seed-test-users.ps1`, or `scripts/e2e/*` against `staging` or `prod`.

| Source | Prefix / Identifier | Examples | Status |
| --- | --- | --- | --- |
| `scripts/dev/seed-test-users.ps1` | `TEST-*` | `TEST-ADMIN`, `TEST-PM`, `TEST-DESIGNER`, `TEST-OPERATOR`, `TEST-QC`, `TEST-MANAGEMENT` (`*@velan.local`), `DEV-DEPT`, `DEV-SEC` | **WARNING** — verify absent in `staging`/`prod` |
| `scripts/dev-seed/seed.sql` | `SEED-*` & UUID `00000000-0000-0000-0000-0000000001xx` | `SEED-PM1`, `SEED-OP1`, `SEED-OP2`, `SEED-QC1`, `SEED-DES1`, `SEED-MILL`, `SEED-TURN`, `SEED-TPL-1` | **WARNING** — verify absent in `staging`/`prod` |
| `scripts/e2e/golden-path.ps1` | `E2E-*` / `e2e-*` | Cleaned by `scripts/e2e/cleanup.ps1` (guarded to dev schema only) | **OK** (guarded) |
| `scripts/e2e/sc450/*` | `sc450_*`, `SC-450-*`, `SC450-PO-*`, `SC450-TPL-*`, `SC450-TOL-*` | `sc450_pm_s3fin`, `sc450_op1_s3fin`, `sc450_op2_s3fin`, `sc450_qc_s3fin`, `SC-450-S3FIN`, `SC-450-COMP-S3FIN`, `SC-450-DEMO-S3FIN`, `SC-450-DRAFT-S3FIN` | **OK** (scripts guarded by `assert-local.mjs`) |
| Local `.env` E2E admin | `e2e_wr_admin` | Work Release E2E admin login | **WARNING** — verify absent in `staging`/`prod` |

### Verification SQL to Run on `staging` & `prod`

```sql
SELECT login, name, employee_id, email, active
FROM users
WHERE login ILIKE 'TEST-%'
   OR login ILIKE 'SEED-%'
   OR login ILIKE 'E2E%'
   OR login ILIKE 'sc450%'
   OR email ILIKE '%@velan.local'
   OR id::text LIKE '00000000-0000-0000-0000-0000000001%';

SELECT sc_number, status, created_at
FROM size_cards
WHERE sc_number ILIKE 'SC-450%'
   OR sc_number ILIKE 'E2E-%'
   OR sc_number ILIKE 'SEED-%'
   OR sc_number ILIKE 'SC-RM-LRMV%';
```

---

## 5. Backup, Deployment Order & Rollback Steps

### Pre-Deployment Backup
1. **Production Neon DB:** Take a manual Neon branch snapshot (e.g., `pre-release-v102-2027-01-02`) before running any migrations.
2. **RM Postgres DB (`v_smart_db`):** Take a manual snapshot / `pg_dump` before pushing/deploying RM commits.
3. **Current Render Config:** Export/record current env var values for both `velan-production-staging`/`prod` and `v-smart-backend` (no secrets in git).

### Recommended Deployment Order
1. **Pre-flight SQL checks** on `staging` (migration history + V100 Checks A/B/C + test user/data query).
2. **RM repo:** Rebase/merge `origin/main` (`701a6ec`) with the 3 unpushed commits (`859c9e5`, `b30cd00`, `ed1fae6`), verify tests pass, push to `origin/main`, confirm RM Render flags, and deploy RM backend + frontend.
3. **Velan Production `staging`:**
   - Set env vars in Render dashboard (keep `VENDOR_DC_V2_ENABLED=false` initially if doing a staged flip).
   - Deploy `velan-production-staging` backend (Flyway runs `V100`–`V102`).
   - Verify `/actuator/health` (`200`) and post-V101/V102 sanity SQL.
   - Build & deploy staging frontend with `VITE_API_BASE_URL` pointing to staging API.
   - Run smoke checks from `docs/release/manual-test.md`.
4. **Velan Production `prod`:**
   - Run pre-flight SQL checks on `prod` (migration history + V100 Checks A/B/C + test user/data query).
   - Deploy `velan-production-prod` backend (Flyway runs `V100`–`V102`).
   - Verify `/actuator/health/readiness` (`200`) and post-V101/V102 sanity SQL.
   - Deploy prod frontend with production `VITE_API_BASE_URL`.
   - Enable `RM_INTAKE_ENABLED=true`, `VENDOR_REQUEST_ENABLED=true`, `VENDOR_RETURN_QC_ENABLED=true`, `VENDOR_DC_V2_ENABLED=true` **only after** confirming RM is live and healthy.

### Rollback Plan
1. **Immediate Feature-Flag Kill Switch (no DB rollback needed):**
   - Set `RM_INTAKE_ENABLED=false`, `VENDOR_REQUEST_ENABLED=false`, `VENDOR_RETURN_QC_ENABLED=false`, `VENDOR_DC_V2_ENABLED=false`, `RM_SYNC_ENABLED=false` in Render and restart backend.
2. **Application Rollback:**
   - Redeploy the previous known-good commit on Render for `velan-production-prod` backend and frontend.
   - `V101` (`vendor_return_inward_receipts`) and `V102` (nullable/default columns + `RECONCILIATION_VIEW`) are **additive and backward-compatible**.
   - `V100` adds `is_released` (existing rows backfilled `TRUE`), `released_by`, `released_at`, and updates unique indexes; if rolling back code to pre-V100, verify pre-V100 inserts set `priority_date` and note `is_released DEFAULT FALSE`.
3. **Database Restore (last resort only):**
   - Restore Neon branch from the `pre-release-v102-2027-01-02` snapshot. Do **not** run destructive SQL manually (`DROP TABLE`, `TRUNCATE`, or `flyway repair`/`clean`).
4. **RM Rollback:**
   - Revert RM deployment in Render to the prior build if `ed1fae6`/`b30cd00`/`859c9e5` introduces regressions, and pause Production vendor flags simultaneously.
