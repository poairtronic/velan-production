# Phase 13 — Carry-Over Register

## Phase 13 (Later Parts)
- **13.4 (RM Read Client):** Require `RM_API_BASE_URL`, `RM_SERVICE_USERNAME`, and `RM_SERVICE_PASSWORD` when `mode=LIVE`, and wire `RestRmClient` in `IntegrationConfig`.
- **13.5 / Housekeeping:** Null `rm_inbox_events.raw_payload` after 90 days (`app.integration.rm.raw-payload-retention-days`) per Po's 13.1 decision.
- **13.7 (Gate):** Update `MigrationTests.java` expected migration count (`20` → `21+`) and run full backend verification suite.

## Phase 14 (ECR Sender)
- Must store the `reportNumber` returned by ECR (`POST /api/internal/rm-intake`) on the Production exception record (`qc_exceptions`), because RM's `ecr_material_pending` matches replacement material issues by ECR `reportNumber` (not a separate `productionRef` column).

## Phase 22 (Material-Issued Gate)
- Decide partial-issue behavior: Phase 13 exposes `issued = (totalIssuedQty > 0)` plus exact `totalIssuedQty` and `requestedQty` in the normalized DTO/inbox; Phase 22 must decide whether partial material issue unlocks all pieces, unlocks proportionally, or waits for full issue.
