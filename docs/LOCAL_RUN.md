# Velan Production — Local Run Guide

## Profiles Overview

- `local` (default in `application.yml`): Excludes `DataSourceAutoConfiguration` and `FlywayAutoConfiguration`. Useful only for DB-free context startup checks; login and DB-backed endpoints do not work without a database.
- `local-db`: Enables HikariCP `DataSource` and Flyway against a PostgreSQL database (Neon `dev` branch), exposes Swagger UI/OpenAPI, uses local disk file storage (`./.data/files`), and allows `http://localhost:5173` CORS.

## Required Environment Variable Names (No Secrets)

Put these in a gitignored `.env` file in the repository root (or export them in your shell before starting the backend):

### Database (Neon dev)
- `DATABASE_URL` (JDBC pooler URL, e.g. `jdbc:postgresql://...`)
- `DATABASE_DIRECT_URL` (JDBC direct URL for Flyway; defaults to `DATABASE_URL` in `local-db` if omitted)
- `DB_USER`
- `DB_PASSWORD`
- `DB_SCHEMA` (optional, defaults to `public`; set e.g. `velan_dev` for the Neon dev schema)
- `DB_POOL_MAX_SIZE` (optional, defaults to `5`)
- `FLYWAY_ENABLED` (optional, defaults to `true` in `local-db`)
- `FLYWAY_USER` (optional, defaults to `DB_USER`)
- `FLYWAY_PASSWORD` (optional, defaults to `DB_PASSWORD`)

### Security & Auth
- `SPRING_PROFILES_ACTIVE` (set to `local-db` to connect to Neon dev)
- `JWT_SECRET` (Base64-encoded 256-bit / >= 32-byte key; required for issuing/validating JWTs)
- `BOOTSTRAP_ADMIN_LOGIN`
- `BOOTSTRAP_ADMIN_PASSWORD`
- `BOOTSTRAP_ADMIN_EMPLOYEE_ID`
- `BOOTSTRAP_ADMIN_NAME`
- `BOOTSTRAP_ADMIN_MUST_CHANGE_PASSWORD` (optional, defaults to `false` in `local-db`)

### Server, CORS & Storage
- `PORT` (optional, defaults to `8080`)
- `TZ` (optional, defaults to `UTC`)
- `LOG_LEVEL` (optional, defaults to `DEBUG` in `local-db`)
- `CORS_ALLOWED_ORIGINS` (optional, defaults to `http://localhost:5173` in `local-db`)
- `STORAGE_TYPE` (optional, defaults to `local` in `local-db`)
- `STORAGE_LOCAL_ROOT` (optional, defaults to `./.data/files`)

### Integration & Email Safe Defaults
- `RM_SYNC_ENABLED` (defaults to `false`)
- `RM_SYNC_MODE` (defaults to `DISABLED`)
- `ECR_SEND_ENABLED` (defaults to `false`)
- `ECR_SEND_MODE` (defaults to `DISABLED`)
- `EMAIL_SEND_MODE` (defaults to `DISABLED`)

### Frontend
- `VITE_API_BASE_URL` (defaults to `http://localhost:8080/api/v1` in non-production Vite dev mode; set in `frontend/.env` or root `.env` / shell)

---

## Exact Local Start Commands (Windows PowerShell)

### 1. Start the Backend (`http://localhost:8080`, `local-db` profile)

From the repository root, run this single command to load `.env` and start with `local-db`:

```powershell
Get-Content .env | ForEach-Object { if ($_ -match '^\s*([A-Za-z0-9_]+)=(.*)$') { [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process') } }; Set-Location backend; .\mvnw.cmd -B spring-boot:run "-Dspring-boot.run.profiles=local-db"
```

Verify backend health:

```powershell
Invoke-RestMethod -Uri "http://localhost:8080/actuator/health"
```

### 2. Start the Frontend (`http://localhost:5173`)

In a separate terminal from `frontend/`:

```powershell
Set-Location frontend
npm ci
npm run dev
```

Open `http://localhost:5173` in your browser and sign in with the configured bootstrap admin credentials.
