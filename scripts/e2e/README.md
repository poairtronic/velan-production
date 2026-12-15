# Velan Production — End-to-End Golden Path Proof (`scripts/e2e`)

## Purpose
Executes the full 17-step Velan Production MES business flow + complete RBAC security matrix against a live backend (`http://localhost:8080`) connected to the Neon dev branch (`schema = velan_dev`).

## Prerequisites
1. Root `.env` configured with `SPRING_PROFILES_ACTIVE=local-db`, `DB_SCHEMA=velan_dev`, `DATABASE_URL` containing `currentSchema=velan_dev`, `JWT_SECRET`, and `BOOTSTRAP_ADMIN_*`.
2. Backend running under `local-db` on `http://localhost:8080` with:
   - `RM_SYNC_MODE=FAKE` (and `RM_SYNC_ENABLED=true`, `RM_INTAKE_ENABLED=true`)
   - `ECR_SEND_MODE=FAKE` (and `ECR_SEND_ENABLED=true`)
   - `APP_NOTIFICATIONS_ENABLED=true` and `APP_NOTIFICATIONS_SSE_ENABLED=true`
   - `app.completion.manual-fulfilment-enabled=false` (C-1 kept disabled)

Example startup from repository root:
```powershell
Get-Content .env | ForEach-Object { if ($_ -match '^\s*([A-Za-z0-9_]+)=(.*)$') { [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process') } }
$env:RM_SYNC_ENABLED='true'; $env:RM_SYNC_MODE='FAKE'; $env:RM_INTAKE_ENABLED='true'
$env:ECR_SEND_ENABLED='true'; $env:ECR_SEND_MODE='FAKE'
$env:APP_NOTIFICATIONS_ENABLED='true'; $env:APP_NOTIFICATIONS_SSE_ENABLED='true'
Set-Location backend
.\mvnw.cmd -B spring-boot:run "-Dspring-boot.run.profiles=local-db"
```

## Run Golden-Path E2E Suite
From repository root:
```powershell
powershell -ExecutionPolicy Bypass -File scripts/e2e/golden-path.ps1
```
Optional flags:
- `-BaseUrl http://localhost:8080`
- `-ResultMarkdownPath docs/verification/E2E-RESULT-2026-12-15.md`
- `-SkipCleanup` (keeps `E2E-` records in `velan_dev` for inspection)

## Safety Guard
`golden-path.ps1` and `cleanup.ps1` / `cleanup.sql` abort immediately unless:
- `$env:DB_SCHEMA -eq 'velan_dev'`
- `$env:DATABASE_URL` specifies `currentSchema=velan_dev`
- Direct PostgreSQL query `SELECT current_schema()` returns `velan_dev`

## Cleanup Only `E2E-` Data
```powershell
powershell -ExecutionPolicy Bypass -File scripts/e2e/cleanup.ps1
```
`cleanup.sql` runs inside a transaction with `SET LOCAL velan.purge_active = 'true'` and deletes only `E2E-` / `e2e-` prefixed rows.
