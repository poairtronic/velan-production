# S1 Frontend Foundation — Manual Test Checklist

Seed the 6 `TEST-` users first using `scripts/dev/seed-test-users.ps1` (do not commit passwords).

1. **Backend Down (`NetworkError`):**
   - Stop backend, open `http://localhost:5173/login`, submit any credentials -> shows `"Cannot reach the server"`.
2. **Login Each Role (`TEST-ADMIN`, `TEST-PM`, `TEST-DESIGNER`, `TEST-OPERATOR`, `TEST-QC`, `TEST-MANAGEMENT`):**
   - Submit valid credentials -> `200 OK` on `/api/v1/auth/login`, `/api/v1/auth/me` loads role permissions, redirects to `/` (Dashboard).
3. **Wrong Password & Lockout:**
   - Submit wrong password -> shows backend `ApiError.message` (`Invalid credentials`).
   - Repeat 5 times -> account locks out (`401`).
4. **Must-Change-Password Gate (`ERR_PASSWORD_CHANGE_REQUIRED`):**
   - Log in with a fresh `tempPassword` -> redirects to `/change-password`.
5. **Token Refresh & Logout:**
   - Expire/clear access token, trigger API call -> single-flight `/api/v1/auth/refresh` succeeds.
   - Click Logout -> `/api/v1/auth/logout` (`204`), redirects to `/login`.
6. **Sidebar & Forbidden Route (`403`):**
   - Verify sidebar links per role; navigate to a forbidden route -> shows `403` StateView.
7. **Dashboard & Profile:**
   - `/` displays live `/api/v1/dashboard/*` numbers matching Swagger.
   - `/profile` displays `/api/v1/auth/me` and alerts.
8. **Notifications Bell & SSE:**
   - Bell shows unread count from `/api/v1/notifications`; SSE connects via `/api/v1/notifications/stream-ticket` -> `/api/v1/notifications/stream`.
