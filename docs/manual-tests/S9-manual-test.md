# Stage 9 (S9) Manual Test Checklist: Archive & Purge

1. **Role Checks**:
   - Log in as `ADMIN` -> `/admin/archive` loads.
   - Log in as `PM`, `OPERATOR`, `QC`, `DESIGNER`, or `MANAGEMENT` -> `GET /api/v1/admin/archive/preview` returns `403 Forbidden`.
2. **Dry-Run Preview**:
   - Open `/admin/archive` -> Verify `archivableScCount` and `purgeableScCount` match `GET /api/v1/admin/archive/preview`.
3. **Archive & Restore**:
   - Enter reason (< 10 chars) -> Verify blocked.
   - Enter reason (>= 10 chars) -> Click **Archive Now** -> Verify `archivedCount` matches preview and SC appears in **Archived Size Cards**.
   - Click **Restore** -> Verify SC is removed from archived list.
4. **Purge & Audit Logs**:
   - Click **Purge Now** -> Confirm dialog -> Verify `purgedCount` matches preview and audit log entries exist in `/admin/audit-logs` (`sc_headers` UPDATE/DELETE).
