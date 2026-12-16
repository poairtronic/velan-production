# S2 Setup Data — Manual Test Checklist

Use the 6 `TEST-` users from `scripts/dev/seed-test-users.ps1`.

1. **Users (`/admin/users`):** List/search/filter/paging, create (temp password shown once), edit, activate/deactivate, reset password (clears lockout), unlock, role change (revokes sessions), section access, per-user overrides (reason >= 10 chars). Last-Admin protection blocks deactivating/demoting the last active `ADMIN`.
2. **Departments & Sections (`/admin/departments`, `/engineering/sections`):** CRUD, deactivate with in-use guard messages.
3. **Roles & Permission Matrix (`/admin/roles`):** Read-only role x permission matrix from `/api/v1/roles/matrix`.
4. **Units, Parameters, Checklists, Operations, Machines, Vendors:** List with `usageCount`, create, edit, activate/deactivate; verify backend guard messages (code immutable, kind locked once used, machine section = operation section).
5. **Process Templates & Builder (`/engineering/templates`, `/engineering/templates/builder`):** Create, add/remove/reorder steps, zero-step draft cannot activate, activate/deactivate/clone, apply-preview & apply with explicit confirm.
6. **Role Checks:**
   - `TEST-DESIGNER`: can create/edit a process template (`TEMPLATE_MANAGE` granted in `V061`).
   - `TEST-OPERATOR`, `TEST-QC`, `TEST-MANAGEMENT`: see no setup screens in sidebar.
   - Any role without `MASTER_DATA_MANAGE` gets `403` on master-data create.
