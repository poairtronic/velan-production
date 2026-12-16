# S1 Frontend Inventory (Read-Only)

**Date:** 2026-12-16  
**Scope:** Read-only inventory of `frontend/src/` for items `a`–`l`.

| Item | Status | File / Evidence |
|---|---|---|
| **a) Typed API client** | `EXISTS-AND-WORKS` | `frontend/src/lib/api/client.ts:7-20` (`NetworkError`, `ApiError`, single-flight `tryRefreshToken` at `:67`). |
| **b) Typed API modules/types** | `EXISTS-BUT-FAKE` | `frontend/src/lib/api/client.ts`, `queryClient.ts`; `frontend/src/lib/api/types/` does not yet have one file per backend module. |
| **c) Constants (permissions/enums/errors)** | `MISSING` | `frontend/src/lib/constants/` does not exist yet (45 permissions in `PermissionCatalog.java`). |
| **d) `usePermission`, `RequirePermission`, `PermissionGate`** | `MISSING` | Not yet implemented in `frontend/src/features/iam/`. |
| **e) `AppShell` sidebar** | `EXISTS-AND-WORKS` | `frontend/src/components/layout/AppShell.tsx` renders navigation items. |
| **f) Route table** | `EXISTS-AND-WORKS` | `frontend/src/routes/AppRoutes.tsx` & `navigation.ts`. |
| **g) Legacy stub grep** | `EXISTS-AND-WORKS` (0 matches) | `Select-String -Path "frontend/src/**/*.ts*" -Pattern "user\.role\|item\.roles\|buildStubUser\|switchDevRole\|INITIAL_NOTIFS"` -> **0 matches**. |
| **h) `NotificationBell` / drawer** | `MISSING` | Not yet wired to `/api/v1/notifications`. |
| **i) Dashboard page (`/`)** | `EXISTS-BUT-FAKE` | `frontend/src/stitch/screens/dashboard.ts` (Stitch preview). |
| **j) Profile page (`/profile`)** | `EXISTS-AND-WORKS` | `frontend/src/features/iam/ProfilePage.tsx`. |
| **k) Shared UI components** | `MISSING` | `frontend/src/components/ui/` does not yet have `DataTable`, `Drawer`, `Modal`, `ConfirmDialog`, `Toast`, `StateView`, `FormField`, `FileUpload`. |
| **l) SSE (`EventSource`/`stream-ticket`)** | `MISSING` | Not yet implemented in `frontend/src/`. |
