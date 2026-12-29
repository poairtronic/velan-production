# Vendor DC Read-Only Audit — Velan Production

> **Audit date:** 2026-12-29  
> **Scope:** Read-only audit of vendor DC commits, `docs/VENDOR_DC_CONTRACT.md`, `.env` (masked), `render.yaml`, and read-only PostgreSQL + RM GET queries for SC 2668 / `SDC/2627/0668`.  
> **Branch HEAD:** `5ca2760` (working tree clean — no uncommitted, staged, or untracked changes before this report).  
> **Note:** No code, schema, data, config, commit, or push changes were made. No full test suite or Neon test run was executed.

---

## Executive Summary

- **8 vendor commits** in scope (`c4bb610`, `4a5c9ed`, `51cd995`, `40d5595`, `dd36d6d`, `6372066`, `452743c`, `5ca2760`). Non-vendor commit `f8bf047` (`feat(orders): add SC stage view`) sits in the same commit range and was excluded from exploration.
- **Root cause found for SC 2668 / `SDC/2627/0668` (RM: `CLOSED`, 2 passed) not moving to Waiting Hall:**  
  Migration `V090__vendor_dc_v2_modes_and_rework.sql:29-37` attempted to `DROP CONSTRAINT IF EXISTS chk_vqv_verification_mode` and `chk_vqv_apply_status`, **but `V089__vendor_return_qc.sql:51,55` created unnamed inline `CHECK` constraints** that PostgreSQL auto-named `vendor_qc_verdicts_verification_mode_check` (`('SINGLE','DUAL')`) and `vendor_qc_verdicts_apply_status_check` (`('APPLIED','WAITING_RM','DUAL_MISMATCH','RESOLVED_ACCEPTED','CLEARED')`).  
  Those old constraints are **still active** on `velan_dev.vendor_qc_verdicts`. When `VendorRequestService.pollStatusOnce()` fetches SC 2668 (`verification_mode='RM'`, 2 passed from RM) and `VendorReturnQcService.evaluateSingleRmVerdicts()` executes `INSERT INTO vendor_qc_verdicts (..., verification_mode='RM', ...)` (`VendorReturnQcService.java:918-936`), PostgreSQL rejects the insert with a CHECK violation, the entire poll transaction rolls back (`VendorRequestService.java:586-596`), and the catch block (`VendorRequestService.java:597-600`) swallows the error into logs—leaving `vendor_marks` stuck at `AT_VENDOR`, `returned_quantity = 0`, `return_anomaly = NULL`, and both pieces in `READY`.
- **Gap against Po's new requirement:**  
  Current code implements 5 mode values (`SINGLE`, `DUAL`, `RM`, `PRODUCTION`, `BOTH`) behind 3 separate env flags (`VENDOR_REQUEST_ENABLED`, `VENDOR_RETURN_QC_ENABLED`, `VENDOR_DC_V2_ENABLED`). Po's new requirement replaces all of those with **one global ON/OFF switch** saved per request, and changes the ON fail path so **RM stays QC pending until PM picks one of the 4 options**, then **one message** goes to RM (no premature rework DC on QC fail).

---

## 1. Commits & Uncommitted Changes

### Uncommitted Changes
- `git diff`: empty
- `git diff --cached`: empty
- `git ls-files --others --exclude-standard`: empty
- **Result:** Clean working tree at `5ca2760`.

### Vendor Commits in Scope (chronological)

| # | Commit | Date | Summary | Files Changed |
| --- | --- | --- | --- | --- |
| 1 | `c4bb610` | 2026-12-26 | Read-only RM V1 vendors & Type 1 DCs integration | `integration/api/RmDcDto.java`, `integration/api/RmDcLineDto.java`, `integration/api/RmVendorDcReadPort.java`, `integration/api/RmVendorDto.java`, `integration/internal/infrastructure/RmHttpClient.java`, `integration/internal/infrastructure/RmVendorDcReadAdapter.java`, `integration/internal/infrastructure/RmVendorDcV1Mapper.java`, `vendor/api/RmReadController.java`, `vendor/api/RmReadDtos.java`, `test/.../RmVendorDcV1ClientTests.java`, `test/.../RmReadControllerTests.java`, `frontend/src/features/engineering/VendorsPage.tsx`, `frontend/src/features/vendor/RmVendorDcsPage.tsx`, `frontend/src/lib/api/rmRead.ts`, `frontend/src/routes/AppRoutes.tsx`, `frontend/src/routes/navigation.ts` (16 files) |
| 2 | `4a5c9ed` | 2026-12-26 | Send vendor DC requests to RM & link DCs by `requestId` (D2) | `.env.example`, `SKILLS.md`, `execution/internal/application/WaitingQueueService.java`, `integration/api/RmVendorRequestDtos.java`, `integration/api/RmVendorRequestPort.java`, `integration/internal/domain/OutboxEventType.java`, `integration/internal/infrastructure/RmHttpClient.java`, `integration/internal/infrastructure/RmVendorRequestAdapter.java`, `vendor/api/VendorMarkController.java`, `vendor/api/VendorMarkRmAssignmentPort.java`, `vendor/api/VendorRequestController.java`, `vendor/internal/application/VendorDcService.java`, `vendor/internal/application/VendorMarkDcLinkService.java`, `vendor/internal/application/VendorRequestService.java`, `vendor/internal/infrastructure/VendorRequestScheduler.java`, `backend/src/main/resources/application.yml`, `db/migration/V088__vendor_request_send_and_link.sql`, `frontend/src/features/execution/WaitingQueuePage.tsx`, `frontend/src/features/vendor/VendorDcTrackingPage.tsx`, `frontend/src/lib/api/types/execution.ts` (20 files) |
| 3 | `51cd995` | 2026-12-26 | Vendor return polling, blind vendor QC, DUAL matching, verdict outbox (D3) | `.env.example`, `integration/api/RmVendorRequestDtos.java`, `integration/api/RmVendorRequestPort.java`, `integration/internal/domain/OutboxEventType.java`, `integration/internal/infrastructure/RmHttpClient.java`, `integration/internal/infrastructure/RmVendorRequestAdapter.java`, `quality/api/QcGridResponse.java`, `quality/api/SubmitQcPieceOperationsRequest.java`, `quality/api/VendorQcFinalizerPort.java`, `quality/internal/application/QcExecutionService.java`, `quality/internal/application/VendorQcFinalizerService.java`, `vendor/api/VendorRequestController.java`, `vendor/api/VendorReturnQcBridgePort.java`, `vendor/internal/application/VendorRequestService.java`, `vendor/internal/application/VendorReturnQcService.java`, `vendor/internal/infrastructure/VendorRequestScheduler.java`, `backend/src/main/resources/application.yml`, `db/migration/V089__vendor_return_qc.sql`, `frontend/src/features/quality/QcOperationPage.tsx`, `frontend/src/features/vendor/VendorDcTrackingPage.tsx`, `frontend/src/lib/api/types/quality.ts` (21 files) |
| 4 | `40d5595` | 2026-12-26 | Error banner & hide manual DC form when config fails | `frontend/src/features/vendor/VendorDcTrackingPage.tsx` (1 file) |
| 5 | `dd36d6d` | 2026-12-26 | Isolate poll errors, set SYSTEM actor, SINGLE = RM-only QC | `execution/internal/infrastructure/JdbcWorklistRepository.java`, `quality/internal/application/QcExecutionService.java`, `vendor/api/VendorMarkController.java`, `vendor/api/VendorRequestController.java`, `vendor/internal/application/VendorRequestService.java`, `vendor/internal/application/VendorReturnQcService.java`, `frontend/src/features/vendor/VendorDcTrackingPage.tsx` (7 files) |
| 6 | `6372066` | 2026-12-28 | V2/V3/V4 QC modes (`RM`/`PRODUCTION`/`BOTH`), partial qty & rework tracking behind `VENDOR_DC_V2_ENABLED` | `execution/internal/application/WaitingQueueService.java`, `integration/api/RmVendorRequestDtos.java`, `integration/api/RmVendorRequestPort.java`, `integration/internal/infrastructure/RmHttpClient.java`, `integration/internal/infrastructure/RmVendorRequestAdapter.java`, `quality/internal/application/QcExecutionService.java`, `vendor/api/VendorMarkController.java`, `vendor/api/VendorRequestController.java`, `vendor/api/VendorReturnQcBridgePort.java`, `vendor/internal/application/VendorRequestService.java`, `vendor/internal/application/VendorReturnQcService.java`, `vendor/internal/infrastructure/VendorRequestScheduler.java`, `backend/src/main/resources/application.yml`, `db/migration/V090__vendor_dc_v2_modes_and_rework.sql`, `docs/VENDOR_DC_CONTRACT.md`, `frontend/src/features/execution/WaitingQueuePage.tsx`, `frontend/src/features/quality/QcOperationPage.tsx`, `frontend/src/features/vendor/VendorDcTrackingPage.tsx` (18 files) |
| 7 | `452743c` | 2026-12-28 | Align RM mode worklist/anomaly/verdict handling & add V2/V3/V4 unit tests | `.env.example`, `execution/internal/infrastructure/JdbcWorklistRepository.java`, `vendor/internal/application/VendorReturnQcService.java`, `test/.../VendorDcV2ReturnQcServiceTests.java`, `render.yaml` (5 files) |
| 8 | `5ca2760` | 2026-12-28 | Link any non-PENDING DC status, BOTH badge, 7-day BOTH poll grace | `vendor/internal/application/VendorRequestService.java`, `vendor/internal/application/VendorReturnQcService.java`, `frontend/src/features/vendor/VendorDcTrackingPage.tsx` (3 files) |

*(Earlier commits before `c4bb610`, e.g. `4463b09` adding V081 `vendor_marks`, belong to prior shop-floor planning work and were not modified by D1–V4 except where listed above.)*

---

## 2. Classification: KEEP / CHANGE / REMOVE

### 2.1 Features & Backend Logic

| Item | Classification | Location (`file:line`) | Reason |
| --- | --- | --- | --- |
| Read-only RM V1 vendors & Type 1 DCs proxy | **KEEP** | `vendor/api/RmReadController.java:24-85`, `integration/internal/infrastructure/RmVendorDcReadAdapter.java`, `RmVendorDcV1Mapper.java` | Clean read-only live view; unaffected by QC switch. |
| PM vendor assignment → upsert RM vendor → enqueue create request | **CHANGE** | `execution/internal/application/WaitingQueueService.java:329-464`, `vendor/internal/application/VendorRequestService.java:163-294` | Keep flow; replace `getCurrentVerificationMode()` (`SINGLE`/`DUAL`/`RM`/`PRODUCTION`/`BOTH`) with single global ON/OFF switch saved at send time. |
| `vendor_marks` create-request outbox dispatch (`RM_VENDOR_DC_REQUEST_CREATE`) | **CHANGE** | `vendor/internal/application/VendorRequestService.java:300-467` | Keep idempotent outbox + cancel guard. Simplify payload to send the ON/OFF switch value (or agreed contract field) instead of `verificationMode` + `qcMode`. |
| Cancel mark with RM-first confirmation | **KEEP** | `vendor/internal/application/VendorRequestService.java:700-838` | Solid outside-TX cancel flow. |
| Retry failed create-request send | **KEEP** | `vendor/internal/application/VendorRequestService.java:840-881` | Needed for failed outbox recovery. |
| Manual DC creation guard when request mode is ON | **KEEP** | `vendor/internal/application/VendorDcService.java:53-54,130-134` | Prevents duplicate manual DCs. |
| Manual DC link excludes request-based marks (`request_id IS NULL`) | **KEEP** | `vendor/internal/application/VendorMarkDcLinkService.java:32` | Prevents mixing manual and RM request links. |
| DC link sync (`applyRemoteStatus`) | **KEEP** | `vendor/internal/application/VendorRequestService.java:606-698` | Links any non-`PENDING`/non-`CANCELLED` DC with `dcNumber`; flags qty mismatch without overwriting `dc_linked_quantity`. |
| Monotonic return trip detection (`AT_VENDOR` → `QC_PENDING`) | **KEEP** | `vendor/internal/application/VendorReturnQcService.java:425-593` | Handles partial/full returns, anomaly guards on decrease/over-return, `VENDOR_RETURNED` events with `SYSTEM_ACTOR_ID`. |
| `RM` / `SINGLE` mode (OFF) apply RM QC results | **CHANGE** | `vendor/internal/application/VendorReturnQcService.java:595-610,814-953` | Keep as **OFF** behavior ("Production only reads the result"). Fix constraint bug so inserts succeed. Collapse `SINGLE`/`RM` branch into single OFF flag check. |
| `SINGLE`/`RM` mixed pass+reject batch Admin serial pick | **KEEP** (if RM sends qty-only) | `vendor/internal/application/VendorReturnQcService.java:879-888,1255-1450` | Required while RM only returns aggregate `qcPassedQty`/`qcRejectedQty` without serials. Verify with Po whether OFF still needs manual serial pick or auto-applies. |
| `PRODUCTION` mode QC submission in Production | **CHANGE** | `quality/internal/application/QcExecutionService.java:537-681,1431-1942`, `vendor/internal/application/VendorReturnQcService.java:217-377` | Keep blind QC entry + tolerance auto-verdict (or Pass/Fail when no tolerance params). **Change:** On **FAIL**, do **NOT** immediately create `vendor_rework_cycles` or send `RM_VENDOR_QC_VERDICT`! Hold piece(s) until PM picks one of the 4 options, then enqueue **one** message to RM. |
| `BOTH` mode (`rmVerdictRecord`, "Differs from RM" badge, 7-day poll grace) | **REMOVE** | `vendor/internal/application/VendorReturnQcService.java:611-647`, `vendor/internal/application/VendorRequestService.java:547-557`, `vendor/api/VendorMarkController.java:104-109,215-227`, `frontend/src/features/vendor/VendorDcTrackingPage.tsx:582-600`, `frontend/src/features/quality/QcOperationPage.tsx:597-601` | Explicitly replaced by Po's single ON/OFF switch. |
| `DUAL` mode (blind match, waiting RM, `vendor_qc_mismatches`, Admin resolve) | **REMOVE** | `vendor/internal/application/VendorReturnQcService.java:181-215,955-1079,1452-1680`, `quality/internal/application/QcExecutionService.java:1530,1706-1725,1880-1904`, `vendor/api/VendorRequestController.java:99-121`, `frontend/src/features/vendor/VendorDcTrackingPage.tsx:838-902` | Explicitly replaced by Po's single ON/OFF switch. (Requires decision on 4 open `DUAL` marks — see Section 4 & Open Questions.) |
| `rm_dc_line_closed` tracking | **CHANGE** | `vendor/internal/application/VendorReturnQcService.java:595-602`, `vendor/api/VendorMarkController.java:92,202-214`, `vendor/internal/application/VendorRequestService.java:499-520` | Keep concept of line closure for ON mode, simplified to match the 4-option PM message contract. |
| Verdict outbox dispatch (`RM_VENDOR_QC_VERDICT`) | **CHANGE** | `vendor/internal/application/VendorReturnQcService.java:1081-1253` | Keep outbox pattern (outside TX, 409 CONFLICT stops retries). **Change:** Gate by the single switch/new action payload instead of `qcMode IN ('PRODUCTION','BOTH')`. Trigger on Pass (immediately) and on PM's 4-option decision (for Fail). |
| Rework cycles sync (`vendor_rework_cycles`) | **CHANGE** | `vendor/internal/application/VendorReturnQcService.java:649-798,1760-1865` | Create cycle **only** when PM picks "next step at a vendor" (rework DC), NOT automatically on QC FAIL. Keep RM rework DC polling so Production tracks rework DC number/return/QC. Remove `qc_mode` multi-value logic. |
| `VendorQcFinalizerService` pass/fail finalization | **CHANGE** | `quality/internal/application/VendorQcFinalizerService.java:42-216` | Keep `finalizeApprovedPieceVerdicts` for OFF (RM result) and ON (Production pass/fail). Ensure `reopenForReinspection` is cleaned up if `DUAL` `RE_INSPECT` is removed (or kept if used elsewhere). |
| `JdbcWorklistRepository` vendor QC worklist filter | **CHANGE** | `execution/internal/infrastructure/JdbcWorklistRepository.java:332-341,407-431` | Replace `verification_mode IN ('SINGLE', 'RM')` exclusion with the saved ON/OFF switch (`production_qc_enabled = FALSE` excluded from QC worklist). |
| `WaitingQueueService` `o.kind <> 'VENDOR'` bypass | **CHANGE** | `execution/internal/application/WaitingQueueService.java:37-38,65,100,378` | Currently gated by `vendorDcV2Enabled`. Tie to `vendorRequestEnabled` (or agreed flag), not V2. |
| `docs/VENDOR_DC_CONTRACT.md` | **CHANGE** | `docs/VENDOR_DC_CONTRACT.md:1-141` | Documents deprecated `RM`/`PRODUCTION`/`BOTH` contract; rewrite once Po confirms the new ON/OFF + 4-option message contract. |
| `SKILLS.md` rules update | **KEEP** | `SKILLS.md:54,225,295` | Already reflects `/api/integration/vendor-dc-requests` write exception. |
| `VendorDcV2ReturnQcServiceTests.java` | **CHANGE** | `backend/src/test/.../VendorDcV2ReturnQcServiceTests.java:1-552` | Rewrite for ON/OFF switch + PM 4-option hold/send. Add **real PostgreSQL** migration/constraint test (mocked JDBC missed the V089/V090 constraint bug!). |
| `RmVendorDcV1ClientTests.java`, `RmReadControllerTests.java` | **KEEP** | `backend/src/test/.../RmVendorDcV1ClientTests.java`, `RmReadControllerTests.java` | Tests read-only RM V1 integration. |

### 2.2 API Endpoints

| Endpoint | Classification | Location (`file:line`) | Reason |
| --- | --- | --- | --- |
| `GET /api/v1/rm/vendors` | **KEEP** | `RmReadController.java:36-57` | Read-only RM vendor list. |
| `GET /api/v1/rm/dcs` | **KEEP** | `RmReadController.java:59-83` | Read-only RM Type 1 DCs list. |
| `GET /api/v1/vendor-requests/config` | **CHANGE** | `VendorRequestController.java:40-53` | Return single global switch (e.g. `productionQcEnabled`) instead of `singleVerification` + `v2Enabled` + `qcMode`. |
| `GET /api/v1/vendor-requests/rm-vendors` | **KEEP** | `VendorRequestController.java:55-68` | Used by Waiting Queue modal. |
| `PUT /api/v1/vendor-requests/settings` | **CHANGE** | `VendorRequestController.java:70-89` | Accept single boolean ON/OFF switch instead of `singleVerification` + `qcMode`. |
| `POST /api/v1/vendor-requests/{markId}/retry` | **KEEP** | `VendorRequestController.java:91-97` | Retries failed DC create-request send. |
| `GET /api/v1/vendor-requests/mismatches` | **REMOVE** | `VendorRequestController.java:99-104` | `DUAL` mode only. |
| `POST /api/v1/vendor-requests/mismatches/{mismatchId}/resolve` | **REMOVE** | `VendorRequestController.java:106-121` | `DUAL` mode only. |
| `GET /api/v1/vendor-requests/anomalies` | **KEEP** | `VendorRequestController.java:123-128` | Still needed for return qty anomalies and verdict send failures/conflicts. |
| `POST /api/v1/vendor-requests/{markId}/retry-verdict` | **KEEP** | `VendorRequestController.java:130-136` | Retries failed ON-mode verdict/decision send (update summary text — currently says "SINGLE mode"). |
| `GET /api/v1/vendor-requests/single-mixed-batches` | **KEEP** | `VendorRequestController.java:138-143` | Needed while OFF mode receives aggregate pass+reject deltas from RM. Rename/label for OFF mode. |
| `POST /api/v1/vendor-requests/{markId}/resolve-single-batch` | **KEEP** | `VendorRequestController.java:145-159` | Pairs with `single-mixed-batches`. |
| `GET /api/v1/vendor-requests/rework-cycles` | **CHANGE** | `VendorRequestController.java:161-166` | Remove `isV2Enabled()` gate; keep for tracking rework DCs created when PM picks "next step at a vendor". |
| `GET /api/v1/vendor-marks` | **CHANGE** | `VendorMarkController.java:43-273` | Remove `rmRecordPassedQty`, `rmRecordRejectedQty`, `rmRecordRemarks`, `rmRecordDiffers` (`BOTH`-only). Replace `verificationMode` with saved ON/OFF switch value (and simplify `closed` rule). |
| `POST /api/v1/vendor-marks/{markId}/cancel` | **KEEP** | `VendorMarkController.java:275-282` | RM-first cancellation. |

### 2.3 Screens (Frontend)

| Screen | Classification | Location (`file:line`) | Reason |
| --- | --- | --- | --- |
| `VendorsPage.tsx` (read-only RM live vendors) | **KEEP** | `frontend/src/features/engineering/VendorsPage.tsx` | Clean read-only view. |
| `RmVendorDcsPage.tsx` (read-only Type 1 DCs) | **KEEP** | `frontend/src/features/vendor/RmVendorDcsPage.tsx` | Clean read-only view. |
| `WaitingQueuePage.tsx` (RM vendor picker) | **KEEP** | `frontend/src/features/execution/WaitingQueuePage.tsx:140-424` | Works cleanly with RM vendor list. |
| `VendorDcTrackingPage.tsx` | **CHANGE** | `frontend/src/features/vendor/VendorDcTrackingPage.tsx` | Replace `RM`/`PRODUCTION`/`BOTH` segmented toggle (`464-499`) and legacy `Single verification` checkbox (`501-528`) with **one ON/OFF switch**. **Remove** `RM Record` / `Differs from RM` (`582-600`) and `DUAL QC Mismatches` panel (`838-902`). **Keep** Marks table, Rework Cycles (for vendor-rework DCs), OFF Mixed Batches, Anomalies, Manual DC fallback (when disabled). |
| `QcOperationPage.tsx` | **CHANGE** | `frontend/src/features/quality/QcOperationPage.tsx` | **Keep** blind vendor QC, no-tolerance Pass/Fail buttons, tolerance auto-verdict. **Remove** `Differs from RM` badge (`597-601`), `WAITING_RM` / `DUAL_MISMATCH` badges (`602-611, 622-629`). Update config check (`152-154`) to new switch config. |
| `AppRoutes.tsx` & `navigation.ts` | **KEEP** | `frontend/src/routes/AppRoutes.tsx:162,190`, `navigation.ts:217-223,503-507` | Routes & nav entries remain valid. |

### 2.4 Database Migrations & Objects

| Migration / Object | Classification | Location | Reason |
| --- | --- | --- | --- |
| `V088__vendor_request_send_and_link.sql` — `vendors.rm_vendor_id` | **KEEP** | `V088:3-8` | Maps local vendor row strictly by RM UUID. |
| `V088` — `vendor_marks` request/DC columns & `idx_vm_request_poll` | **KEEP** | `V088:10-36` | Core send-and-link columns. |
| `V088` — `vendor_marks.verification_mode` (`SINGLE`/`DUAL`) | **CHANGE** | `V088:13,20-23` | Replace with single ON/OFF boolean snapshot (new forward migration; do not edit applied V088). |
| `V088` — `vendor_request_settings.single_verification` | **CHANGE** | `V088:38-47` | Replace inverted `single_verification` + `qc_mode` with clear single boolean ON/OFF column in a new migration. |
| `V089__vendor_return_qc.sql` — `vendor_marks` return/settled/anomaly/verdict_send columns | **KEEP** | `V089:3-19` | Core return & verdict outbox tracking. |
| `V089` — `vendor_return_trips`, `vendor_return_trip_pieces` | **KEEP** | `V089:21-41` | Tracks monotonic return trips and piece assignment. |
| `V089` — `vendor_qc_verdicts` | **CHANGE** | `V089:43-69` | **URGENT FIX:** Unnamed inline constraints `vendor_qc_verdicts_verification_mode_check` and `vendor_qc_verdicts_apply_status_check` block ALL V2 inserts! Drop them and align `apply_status`/`verification_mode` (or switch to ON/OFF) in a new migration. |
| `V089` — `vendor_qc_mismatches` | **REMOVE** | `V089:71-89` | `DUAL` mode only (1 resolved historical row — confirm archive vs drop with Po). |
| `V090__vendor_dc_v2_modes_and_rework.sql` — `vendor_request_settings.qc_mode` | **REMOVE** | `V090:4-15` | Replaced by single ON/OFF switch. |
| `V090` — `vendor_marks.rm_record_*` columns (4 cols) | **REMOVE** | `V090:22-26` | `BOTH` mode only (0 rows populated). |
| `V090` — `vendor_marks.rm_dc_line_closed` | **KEEP** | `V090:27` | Useful for knowing when RM closed the DC line. |
| `V090` — `vendor_rework_cycles`, `vendor_rework_cycle_pieces` | **CHANGE** | `V090:40-102` | Keep for rework DC tracking when PM picks "next step at a vendor". Simplify `qc_mode` constraint and statuses. Currently 0 rows. |

*(Never edit already-applied `V088`, `V089`, `V090`. All schema removals/changes must go in a new forward Flyway migration `V091+`.)*

### 2.5 Environment Flags & Poll Jobs

| Item | Classification | Current Values | Location | Reason |
| --- | --- | --- | --- | --- |
| `VENDOR_REQUEST_ENABLED` | **KEEP** | `.env`: `true`; `.env.example`: `false`; `render.yaml`: missing | `application.yml:108`, `.env.example:78` | Master kill-switch for RM vendor DC request integration. **Add to `render.yaml`.** |
| `VENDOR_RETURN_QC_ENABLED` | **CHANGE** (candidate to fold) | `.env`: `true`; `.env.example`: `false`; `render.yaml`: missing | `application.yml:109`, `.env.example:79` | Redundant if `VENDOR_REQUEST_ENABLED` gates the whole flow (confirm with Po). |
| `VENDOR_DC_V2_ENABLED` | **REMOVE** (after migration) | `.env`: `true`; `.env.example`: `false`; `render.yaml`: `"false"` | `application.yml:110`, `.env.example:80`, `render.yaml:65,127` | Was a temporary rollout flag for `RM`/`PRODUCTION`/`BOTH`. Replaced by the single DB ON/OFF switch. |
| `VENDOR_REQUEST_POLL_INTERVAL` | **KEEP** | default `PT60S` | `application.yml:111`, `.env.example:81` | Poll cadence. |
| `RM_VENDOR_DC_LIVE` | **KEEP** (verify separately) | `.env`: `false` | `application.yml:107` | Legacy manual-vs-RM live guard in `VendorDcService`. Not changed by the 8 vendor commits. |
| `VendorRequestScheduler.dispatchOutbox()` | **CHANGE** | every `PT10S` (reuses `app.integration.ecr.poll-interval`!) | `VendorRequestScheduler.java:29-50` | Give it its own interval property (minor). Remove `isV2Enabled()` check (`:44`) once replaced. |
| `VendorRequestScheduler.pollStatus()` | **CHANGE** | every `PT60S` | `VendorRequestScheduler.java:52-66`, `VendorRequestService.java:473-604` | Remove `BOTH` 7-day grace, `DUAL` logic, and `isV2Enabled()` branches; keep simple stop condition for ON/OFF. |

> **Config note:** `VendorRequestScheduler.java:29` reuses `${app.integration.ecr.poll-interval:PT10S}` instead of a vendor-specific property.

---

## 3. Requirement Matrix (Po's New Requirement)

| Requirement Line | Status | Evidence (`file:line`) | Notes |
| --- | --- | --- | --- |
| One global ON/OFF switch | **NOT DONE** | `VendorRequestService.java:90-161`, `VendorRequestController.java:40-89`, `VendorDcTrackingPage.tsx:464-528`, `V090:4-15` | Currently has **two** overlapping settings (`single_verification` boolean + `qc_mode` 3-way enum `RM`/`PRODUCTION`/`BOTH`) plus 3 env flags. |
| Each vendor request saves the value when sent | **PARTIAL** | `WaitingQueueService.java:418,445`, `VendorRequestService.java:272-292` | Saves `verification_mode` at mark creation (not an ON/OFF boolean; currently stores `SINGLE`/`DUAL`/`RM`/`PRODUCTION`/`BOTH`). |
| Replaces the `RM` / `PRODUCTION` / `BOTH` modes | **NOT DONE** | `V090:14,19,31`, `VendorRequestService.java:100-144`, `VendorReturnQcService.java:595-624`, `VendorMarkController.java:191-228` | All 5 values (`SINGLE`, `DUAL`, `RM`, `PRODUCTION`, `BOTH`) are still live in code, schema, and UI. |
| **ON:** PM assigns to vendor → RM raises/links the DC → RM inwards | **DONE** | `WaitingQueueService.java:405-464`, `VendorRequestService.java:473-698`, `VendorReturnQcService.java:425-593` | Verified working end-to-end (note: `WaitingQueueService` bypass of `o.kind <> 'VENDOR'` currently depends on `VENDOR_DC_V2_ENABLED`). |
| **ON:** QC enters values in Production | **PARTIAL** | `QcExecutionService.java:537-681,1431-1942`, `QcOperationPage.tsx:152-805` | Works for `PRODUCTION`/`BOTH`/`DUAL`, including blind vendor QC and no-tolerance Pass/Fail buttons. Needs cleanup to tie strictly to the ON switch instead of `verificationMode`. |
| **ON · Pass:** Waiting Hall, DC closes in RM | **PARTIAL** | `VendorQcFinalizerService.java:110-183`, `VendorReturnQcService.java:217-377,1140-1180` | Passed pieces move forward immediately and `RM_VENDOR_QC_VERDICT` is sent to RM. Depends on RM closing the passed qty (and `dcLineClosed` contract). |
| **ON · Fail:** Held while RM shows QC pending, until PM picks one of the 4 options | **NOT DONE** | `VendorReturnQcService.java:280-377` | Currently, **QC Fail immediately** inserts a `vendor_rework_cycles` row (`PENDING_SEND`) and enqueues `RM_VENDOR_QC_VERDICT` with `rejectedQty` + `reworkRef` *before* PM picks any option. |
| **ON · Fail:** Then one message to RM (`next step at a vendor` = rework DC; `next step in-house` or `reject and remake` = close failed qty without rework DC; `accept as is` = pass) | **NOT DONE** | `VendorReturnQcService.java:280-377,1120-1160`, `RmVendorRequestDtos.java:152-171` | No PM 4-option hook exists in vendor integration; `VendorQcVerdictPayload` has no action/disposition field (only `passedQty`, `rejectedQty`, `reworkRef`, `parentReworkRef`). |
| **OFF:** Original RM QC; Production only reads the result | **PARTIAL** | `JdbcWorklistRepository.java:337-341`, `QcExecutionService.java:567-568,1443-1447`, `VendorReturnQcService.java:595-610,814-953` | Worklist exclusion and QC submit block work. **Broken in `velan_dev` for `verification_mode = 'RM'`** due to un-dropped `V089` unnamed CHECK constraint (see Section 5). Also lacks clear read-only display of RM result on QC view if needed. |

---

## 4. Applied Migrations, Database & Data Dependencies

### 4.1 Database & Applied Migrations
Verified via read-only JDBC query against `.env` target:
- **Host / DB / User:** `ep-long-dream-big1wjnb.c-5.ap-southeast-1.aws.neon.tech:5432` / `neondb` / `neondb_owner`
- **Active Schema:** `velan_dev` (`DB_SCHEMA=velan_dev`)
- **PostgreSQL Version:** `18.7`
- **Vendor migrations applied on `velan_dev`:**
  - `V088` (`vendor_request_send_and_link`) — **applied** `2026-12-26 12:12:02` (`success=true`)
  - `V089` (`vendor_return_qc`) — **applied** `2026-12-26 12:12:03` (`success=true`)
  - `V090` (`vendor_dc_v2_modes_and_rework`) — **applied** `2026-12-28 11:38:54` (`success=true`)
- **Other schemas in `neondb`:**
  - `public`: latest applied is `V058` (`2026-12-15`) — no vendor DC tables (`V088–V090` NOT applied)
  - `velan_test_shared_*` (6 leftover test schemas): latest applied is `V024–V058` — no vendor DC tables (`V088–V090` NOT applied)
- **Staging / Prod Render DBs:** Not accessible from this workspace (credentials not in `.env`). Verify separately before deploying.

### 4.2 Data Summary in `velan_dev` (2026-12-29)

| Table | State / Breakdown |
| --- | --- |
| `vendor_request_settings` | 1 row: `id=1`, `single_verification=true`, `qc_mode='RM'`, `updated_at=2026-12-29 09:41:00` |
| `vendors` | `2` active rows mapped with `rm_vendor_id`; `253` active unmapped rows |
| `vendor_marks` (22 total) | **Request-based (16):** `RM`: 7 (`1 AT_VENDOR`, `2 RETURNED`, `4 WAITING_FOR_DC`), `SINGLE`: 4 (`3 RETURNED`, `1 WAITING_FOR_DC`), `DUAL`: 5 (`1 RETURNED`, `4 WAITING_FOR_DC`). **Legacy manual (6):** `verification_mode=NULL` (`2 CANCELLED`, `4 WAITING_FOR_DC`). **0 rows** in `PRODUCTION` or `BOTH`. |
| `vendor_return_trips` / `vendor_return_trip_pieces` | `6` trips / `9` trip pieces |
| `vendor_qc_verdicts` (4 total) | `3` rows: `SINGLE / APPLIED / PASS`; `1` row: `DUAL / RESOLVED_ACCEPTED / FAIL / differs_from_rm=true` |
| `vendor_qc_mismatches` | `1` row: `RESOLVED / ACCEPT_PRODUCTION` (SC 2710, `SDC/2627/0650`) |
| `vendor_rework_cycles` / `vendor_rework_cycle_pieces` | `0` rows / `0` rows |
| `outbox_events` (`RM_VENDOR%`) | `16` rows: all `RM_VENDOR_DC_REQUEST_CREATE / PUBLISHED` (`0` `RM_VENDOR_QC_VERDICT`) |
| `vendor_dc_trackers` / `vendor_mark_dc_links` | `1` tracker / `0` links |

### 4.3 Data Depending on Items Marked REMOVE

| Item Marked REMOVE | Dependent Data in `velan_dev` | FK Dependencies | Impact / Safe Handling |
| --- | --- | --- | --- |
| `vendor_request_settings.qc_mode` | 1 row (`'RM'`) | None | Safe to drop after adding new ON/OFF boolean column. |
| `vendor_marks.rm_record_*` (4 columns, `BOTH`) | **0 populated rows** (`ALL NULL`) | None | Safe to drop after code stops selecting/writing them. |
| `BOTH` mode logic | **0 `vendor_marks` rows** | None | Safe to remove immediately with code. |
| `DUAL` mode logic | **5 `vendor_marks` rows:** `4` in `WAITING_FOR_DC` (SC 2660, 2680, 2670×2) + `1` resolved `RETURNED` (SC 2710, `SDC/2627/0650`); **1 `vendor_qc_verdicts` row** (`DUAL`, `RESOLVED_ACCEPTED`) | `vendor_qc_verdicts.vendor_mark_id → vendor_marks.id`, `vendor_qc_mismatches.vendor_mark_id → vendor_marks.id` | **Must decide with Po** whether the 4 open `DUAL` `WAITING_FOR_DC` rows become ON or OFF, and how to preserve the 1 resolved historical row. |
| `vendor_qc_mismatches` table | **1 resolved row** (SC 2710, `SDC/2627/0650`) | FK `vendor_mark_id → vendor_marks.id` (no incoming FKs) | Archive/keep read-only or drop after Po sign-off (only 1 test/dev row). |
| `VENDOR_DC_V2_ENABLED` env flag | No DB column | None | Remove from `.env`, `.env.example`, `application.yml`, `render.yaml` after cutover. |

---

## 5. Why SC 2668, `SDC/2627/0668` (RM: `CLOSED`, 2 passed) Did Not Move to Waiting Hall

### Verified Evidence
1. **Production DB (`velan_dev.vendor_marks`):**
   - `id`: `55d8a256-c804-4621-9241-4de2edb478f5`
   - `request_id`: `ea0a8f0a-54d0-4127-b0a4-eed394293b32`
   - `product`: `SRG DIA 73.954 / 73.984`, `operation`: `OP10_TURNING`, `qty`: `2`, `dc_linked_quantity`: `2`
   - `dc_number`: `SDC/2627/0668`, `dc_raised_at`: `2026-12-29 09:43:33.184`
   - **`verification_mode`: `'RM'`** (not `'SINGLE'`)
   - `status`: **`AT_VENDOR`**, `returned_quantity`: **`0`**, `rm_returned_qty_seen`: **`0`**, `rm_qc_passed_qty`: **`0`**, `return_anomaly`: **`NULL`**
   - Both `piece_operations` (`2668-42CC-001`, `2668-42CC-002`) are still `READY` with `0` `vendor_return_trips`, `0` `piece_events`, `0` `vendor_qc_verdicts`.
   - *(Note: SC 2668's second mark `af6c8f5f-...` for `APG DIA 73.954 / 73.984`, qty 1, is separate and RM still reports `status: "PENDING"` — no DC raised yet.)*

2. **RM Live API (`GET /api/integration/vendor-dc-requests/ea0a8f0a-54d0-4127-b0a4-eed394293b32`):**
   - HTTP `200`
   - `"status": "DC_RAISED"`, `"dcNumber": "SDC/2627/0668"`, `"dcStatus": "CLOSED"`
   - `"totalReturnedQty": 2`, `"qcPendingQty": 0`, `"qcPassedQty": 2`, `"qcRejectedQty": 0`, `"actualReceivedQty": 2`
   - *(No V2 fields returned: `qcMode`, `dcLineClosed`, `rmVerdictRecord`, `reworkCycles` are absent.)*

3. **Scheduler IS Running:**
   - `velan_dev.shedlock`: `vendorRequestStatusPoll` ran at `2026-12-29 10:26:00.346799` (released at `10:26:09.332079`).
   - Mark `55d8a256-...` **is** returned by the poll candidate query (16 total targets).

4. **Exact Root Cause — Duplicate Old Unnamed CHECK Constraint on `vendor_qc_verdicts`:**
   - `V089__vendor_return_qc.sql:51` and `:55` defined **inline unnamed** `CHECK` constraints, which PostgreSQL auto-named:
     - `vendor_qc_verdicts_verification_mode_check`: `CHECK (verification_mode IN ('SINGLE', 'DUAL'))`
     - `vendor_qc_verdicts_apply_status_check`: `CHECK (apply_status IN ('APPLIED', 'WAITING_RM', 'DUAL_MISMATCH', 'RESOLVED_ACCEPTED', 'CLEARED'))`
   - `V090__vendor_dc_v2_modes_and_rework.sql:29-37` ran `DROP CONSTRAINT IF EXISTS chk_vqv_verification_mode` and `chk_vqv_apply_status` (names that didn't exist) and added the new constraints **without dropping the two V089 auto-named constraints**. Both sets are active in `velan_dev` right now.
   - Trace on every 60s poll for SC 2668:
     1. `VendorRequestService.pollStatusOnce()` wraps the call in `txTemplate.execute(...)` (`VendorRequestService.java:586-596`).
     2. `VendorReturnQcService.processPolledReturnAndDualMatch()` detects `rmTotal (2) > prevSeen (0)` (`VendorReturnQcService.java:479`), moves both pieces to `QC_PENDING`, updates `vendor_marks` to `RETURNED`.
     3. Line `603` enters `isV2Enabled() && "RM".equals(verificationMode)` and calls `evaluateSingleRmVerdicts(..., "RM", 2, 0, 0, 0)`.
     4. `evaluateSingleRmVerdicts` finalizes both pieces (`VendorReturnQcService.java:899`) and then executes `INSERT INTO vendor_qc_verdicts (..., verification_mode='RM', ...)` (`VendorReturnQcService.java:918-936`).
     5. **PostgreSQL rejects the INSERT** (`vendor_qc_verdicts_verification_mode_check` rejects `'RM'`).
     6. The transaction **rolls back completely** (no trip, no `QC_PENDING`, no `PASSED`, `vendor_marks` stays `AT_VENDOR` with `0` returned and `NULL` anomaly).
     7. `VendorRequestService.java:597-600` catches the exception, logs it, and moves on—so nothing appears in the UI!

5. **Why other marks appeared to work:**
   - `SDC/2627/0646`, `0649`, `0653` (all `PASS`ed) had `verification_mode = 'SINGLE'`, which passes `vendor_qc_verdicts_verification_mode_check`.
   - `SDC/2627/0665` (SC 2673, `RM`) and `SDC/2627/0666` (SC 2677, `RM`) moved to `RETURNED` / `QC_PENDING` only because RM still reports `qcPassedQty = 0, qcRejectedQty = 0`, so `evaluateSingleRmVerdicts` returns early at line `829` before the INSERT. **The moment RM enters QC on `0665` or `0666`, they will hit the exact same rollback bug.**

*(Why unit tests didn't catch it: `VendorDcV2ReturnQcServiceTests.java` mocks `NamedParameterJdbcTemplate` instead of executing against PostgreSQL.)*

---

## 6. What Production Needs from RM (Endpoints & Fields)

### Endpoints Needed
1. `GET /api/integration/vendors` (read-only) — **already live**.
2. `GET /api/integration/dcs` (read-only, Type 1) — **already live**.
3. `POST /api/integration/vendor-dc-requests` (idempotent by `requestId`) — **already live**, needs field alignment to ON/OFF switch.
4. `GET /api/integration/vendor-dc-requests/{requestId}` (polled every ~60s) — **already live**, needs optional rework/closure fields when ON.
5. `POST /api/integration/vendor-dc-requests/{requestId}/cancel` — **already live**.
6. `POST /api/integration/vendor-dc-requests/{requestId}/qc-verdict` — **needed for ON mode** (Pass immediately; Fail only after PM picks one of the 4 options — one idempotent message per decision).

### Fields Needed

- **Create request (`POST /api/integration/vendor-dc-requests`):**
  - Keep: `requestId`, `vendorId`, `rmScId`, `scNumber`, `poNumber`, `productName`, `operationName`, `quantity`, `notes`.
  - **Change (confirm name with Po):** Replace `verificationMode` (`SINGLE`/`DUAL`) + `qcMode` (`RM`/`PRODUCTION`/`BOTH`) with one boolean/flag representing the saved ON/OFF switch (e.g., `productionQcEnabled: true | false`). *(During transition, map `true → DUAL`, `false → SINGLE` only if RM still requires legacy `verificationMode`.)*

- **Poll response (`GET /api/integration/vendor-dc-requests/{requestId}`):**
  - Keep: `requestId`, `status`, `vendorId`, `vendorName`, `rmScId`, `scNumber`, `poNumber`, `productName`, `operationName`, `quantity`, `dcId`, `dcNumber`, `dcItemId`, `dcStatus`, `createdAt`, `dcRaisedAt`, `cancelledAt`, `totalReturnedQty`, `qcPendingQty`, `qcPassedQty`, `qcRejectedQty`, `actualReceivedQty`.
  - Keep (optional, for ON mode): `dcLineClosed` (boolean), `reworkCycles[]` (`reworkRef`, `parentReworkRef`, `rmReworkItemId`, `status`, `quantity`, `reworkDcId`, `reworkDcNumber`, `reworkVendorId`, `reworkVendorName`, `dispatchedAt`, `totalReturnedQty`, `qcPendingQty`, `qcPassedQty`, `qcRejectedQty`).
  - **Drop / no longer needed:** `qcMode`, `rmVerdictRecord` (`BOTH`-only).
  - *Note for OFF mode:* If RM can ever enter mixed pass+reject in a single batch and we want automatic serial assignment without Admin pick, RM would need piece references (not expected per contract — Admin serial pick remains in Production).

- **Decision / Verdict message (`POST /api/integration/vendor-dc-requests/{requestId}/qc-verdict`, ON mode only):**
  - Idempotency key: `decisionId` / `verdictId` (UUID).
  - `passedQty` / `rejectedQty` (or `quantity` + `action`).
  - **New required field (exact enum to be confirmed with Po):** the disposition representing PM's choice (or QC Pass):
    - `PASS` (QC pass OR PM "accept as is") → close passed qty in RM.
    - `REWORK_AT_VENDOR` (PM "next step at a vendor") → create rework queue item / rework DC with opaque `reworkRef` (and optional `parentReworkRef`).
    - `CLOSE_FAILED_NO_REWORK` (PM "next step in-house" or "reject and remake") → close failed qty in RM **without** creating a rework DC.
  - `remarks` (optional).
  - **Note:** Remove `isFinal` / `qcMode` once RM adopts the single ON/OFF contract.
  - Return: `verdictId`, `requestId`, `qcPassedQty`, `qcRejectedQty`, `qcPendingQty`, `dcStatus`, optional `dcLineClosed`, optional `rmReworkItemId`.
  - Keep `409 CONFLICT` handling (stop retrying, surface to Admin).

---

## 7. Safe Change Order

1. **Immediate Unblock (Schema Fix — `V091`):**
   - Drop the two stray V089 unnamed CHECK constraints on `vendor_qc_verdicts`:
     - `vendor_qc_verdicts_verification_mode_check`
     - `vendor_qc_verdicts_apply_status_check`
   - Wait for next 60s poll → verify SC 2668 (`SDC/2627/0668`) moves to Waiting Hall automatically, and confirm `SDC/2627/0665` & `0666` work once RM enters QC.
   - *(Can be shipped independently before the ON/OFF refactor so testing is unblocked.)*

2. **Get Po's Decisions on Open Questions (Section 8 below):**
   - Lock down contract field names, mixed pass+fail batch timing, `DUAL` open-row handling, and env flag consolidation.

3. **Coordinate RM Contract Update:**
   - Agree on the single ON/OFF field and the 4-option verdict/decision message (Pass / Rework DC / Close failed without rework DC).

4. **Backend Refactor (single atomic release):**
   - Forward migration (`V092+`): add single global ON/OFF boolean column to `vendor_request_settings` and saved snapshot column on `vendor_marks`; backfill `SINGLE`/`RM` → OFF (`false`); apply Po's rule for the 4 open `DUAL` rows; keep historical data or drop `qc_mode`, `rm_record_*`, `vendor_qc_mismatches` per Po's decision.
   - Update `WaitingQueueService`, `VendorRequestService`, `VendorReturnQcService`, `JdbcWorklistRepository`, `QcExecutionService`, `VendorMarkController`, `VendorRequestController`, `RmVendorRequestDtos`, `RmVendorRequestAdapter`, `RmHttpClient`.
   - Change ON Fail flow: QC fail holds piece(s) locally (RM stays QC pending); hook PM's 4-option decision to enqueue **one** `RM_VENDOR_QC_VERDICT` message per decision.
   - Stop hiding swallowed poll errors: optionally record last poll error or surface health alert when a poll transaction rolls back.
   - Update `docs/VENDOR_DC_CONTRACT.md`.

5. **Frontend Refactor:**
   - `VendorDcTrackingPage.tsx`: single ON/OFF switch; remove `RM`/`PRODUCTION`/`BOTH` buttons, `RM Record` / `Differs from RM`, and `DUAL QC Mismatches` panel.
   - `QcOperationPage.tsx`: remove `Differs from RM`, `WAITING_RM`, `DUAL_MISMATCH` badges; use new config boolean.

6. **Env & Deployment Cleanup:**
   - Remove `VENDOR_DC_V2_ENABLED` from `.env`, `.env.example`, `application.yml`, `render.yaml` (and add `VENDOR_REQUEST_ENABLED` to `render.yaml`).
   - Run targeted unit + **real PostgreSQL** integration tests covering `V089/V090/V091/V092` constraints, OFF RM pass/fail/mixed, ON pass, and ON fail → all 4 PM options.

7. **Verify Staging & Prod DB Migration State:**
   - Confirm exact Flyway version on staging/prod before deploying.

---

## 8. Open Questions for Po (Do Not Assume)

1. **Existing `DUAL` rows in `velan_dev` (5 rows: 4 `WAITING_FOR_DC` on SC 2660, 2680, 2670×2; 1 resolved `RETURNED` on SC 2710 `SDC/2627/0650`) & `vendor_qc_mismatches` (1 resolved row):**
   - **Options:** (A) Reclassify the 4 open `DUAL` rows to `OFF`, keep 1 resolved row read-only; (B) Reclassify the 4 open `DUAL` rows to `ON`, keep 1 resolved row read-only; (C) Drop `vendor_qc_mismatches` after exporting/archiving vs keep table read-only.
   - **Consequence:** Reclassifying to `OFF` means RM handles QC on those 4 DCs; `ON` means Production QC must inspect them once returned.
   - **Recommendation:** **(A)** or **(B)** based on shop-floor preference for those 4 test SCs, and keep `vendor_qc_mismatches` dropped only after confirming no audit need for SC 2710.

2. **Mixed batch in ON mode (e.g. 1 PASS + 1 FAIL on the same DC):**
   - **Options:** (A) Send `PASS` immediately for passed qty (moves to Waiting Hall & closes passed qty in RM right away) while holding the failed qty as QC pending in RM until PM picks an option; (B) Hold the entire batch verdict until PM resolves all failed pieces.
   - **Consequence:** (A) keeps passed pieces moving with zero delay (matches "Pass: Waiting Hall, DC closes in RM. Fail: held while RM shows QC pending"); (B) blocks passed pieces unnecessarily.
   - **Recommendation:** **(A)**.

3. **Exact payload & timing of the 4-option message to RM:**
   - Confirm exact action names and whether RM expects `POST /api/integration/vendor-dc-requests/{requestId}/qc-verdict` for all 3 outcomes (Pass / Accept-as-is, Rework at vendor, Close failed qty without rework DC) or a separate endpoint.
   - **Recommendation:** Single idempotent `POST .../qc-verdict` endpoint with explicit `disposition` / `action` enum, so outbox ordering, retries, and `409 CONFLICT` stay in one path.

4. **Switch polarity, name, and who can edit it:**
   - **Options:** (A) `productionQcEnabled` (`true` = ON, `false` = OFF), Admin-only (`hasRole('ADMIN')`); (B) Same boolean, Admin + PM.
   - **Consequence:** Replacing inverted `single_verification` avoids confusion (`true` previously meant RM-only QC).
   - **Recommendation:** **(A)** — `productionQcEnabled` (Admin-only, matching current `PUT /settings`).

5. **Env flag consolidation:**
   - **Options:** (A) Keep only `VENDOR_REQUEST_ENABLED` as deployment kill-switch and remove both `VENDOR_RETURN_QC_ENABLED` and `VENDOR_DC_V2_ENABLED`; (B) Keep `VENDOR_RETURN_QC_ENABLED` separately to allow send-and-link without return polling.
   - **Consequence:** (A) eliminates split-brain flag combinations (like `.env` vs `render.yaml` today).
   - **Recommendation:** **(A)**.

6. **Repeat rework (when a rework DC returns and fails again in Production):**
   - Confirm whether repeat failures follow the exact same hold → PM 4-option → one message to RM loop using `parentReworkRef`.
   - **Recommendation:** Yes — same loop, chaining `parentReworkRef`.
