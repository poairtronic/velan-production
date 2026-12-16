# S3 Intake & Design — Manual Test Checklist

Use the `TEST-` users from `scripts/dev/seed-test-users.ps1`.

1. **Purchase Orders (`/orders/purchase-orders`):** List, manual create/edit, lines, cancel rules.
2. **Size Cards (`/orders/size-cards`):** List, manual create, detail tabs, cancel SC (`TEST-ADMIN` only, `reason >= 10 chars`).
3. **RM Intake (`/orders/rm-intake`):** Attention and available lists, revisions, manual refresh (`FAKE` mode returns `409 SKIPPED_NOT_LIVE`).
4. **Template Selection (`TEST-DESIGNER`):** Select process template per SC product (`PUT /api/v1/size-cards/{scId}/products/{id}/template`).
5. **Drawings:** Upload, replace, download, delete.
6. **Tolerance Excel:** Download template -> upload -> preview (errors shown) -> commit; import history, error CSV, read-back per product and operation.
7. **Material Gate & PM Override:** Per-product status; PM marks material issued (`POST /api/v1/size-cards/{scId}/products/{id}/material-issued`); blocked pieces show waiting for material.
8. **Start Production (`TEST-PM`):** `POST /api/v1/size-cards/{scId}/start` (`DRAFT_INTAKE -> ACTIVE`); blocked if template missing; creates numbered pieces.
9. **Role Checks:** `TEST-OPERATOR`, `TEST-QC`, `TEST-MANAGEMENT` cannot create or start; `TEST-DESIGNER` cannot start production.
