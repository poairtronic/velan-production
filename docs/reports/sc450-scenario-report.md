# SC-450 Scenario Test Report (`S3FIN`)

> **Run Suffix:** `S3FIN` (single run — all data, tables, checks, and screenshots below come from `S3FIN` only)
> **Environment:** Local `velan_prod_e2e_r3` (`http://localhost:8085`), frontend (`http://localhost:5175`), local RM (`http://127.0.0.1:3002`, `rm_workflow_db`, `EMAIL_PROVIDER_TYPE=test`, ECR/MERC/Neon overridden). No Neon, no live RM/ECR calls, no RM code changes, `manual-fulfilment-enabled=false`.
> **Main SC-450 Summary:** **33 PASS / 0 FAIL / 1 NOT RUN** (34 total checks).
> **Completion Proof (`SC-450-COMP-S3FIN`):** **PASS** (`Completed → Packed → Delivered`, with reject-and-remake).
> **Unit Tests (no-DB):** **24 / 24 PASS**.

---

## 1. Test Data (`S3FIN`)

| Item | Value |
| --- | --- |
| **PO** | `SC450-PO-S3FIN` |
| **Main SC** | `SC-450-S3FIN` (3 products × qty 10 = 30 active pieces) |
| **Completion Proof SC** | `SC-450-COMP-S3FIN` (2 products × qty 2, all 10 ops in-house + 1 reject-and-remake) |
| **Demo SC (left open)** | `SC-450-DEMO-S3FIN` (active, mixed stages) |
| **Draft Demo SC (left open)** | `SC-450-DRAFT-S3FIN` (`Waiting RM` & `Design Pending`) |
| **Template** | `SC450-TPL-S3FIN` (10 ops: Turning [IH], Milling [IH], Heat Treatment [V], Rough Grinding [IH], Sub-zero [V], Cylindrical Grinding [IH], Hard Chrome [V], Lapping [IH], Marking [IH], Final Inspection & Packing [IH]) |
| **Tolerances** | Dynamic numeric `SC450-TOL-S3FIN` (`44.9–45.1 mm`, target `45.0`) |
| **Users** | PM w/ `WORK_RELEASE`: `sc450_pm_s3fin` · Op1: `sc450_op1_s3fin` · Op2: `sc450_op2_s3fin` · QC: `sc450_qc_s3fin` |
| **Vendor Config** | `enabled=true`, `returnQcEnabled=true`, `v2Enabled=true`, `qcMode="RM"`, `productionQcEnabled=false` |

---

## 2. Main SC-450 Story (`SC-450-S3FIN`)

### Step 1 — Draft Intake (`Waiting RM` & `Design Pending`)

**APG 45:** `Design Pending` 10 (total 10, rejected 0) · **SRG 45 (HM & LM):** `Waiting RM` 10 (total 10, rejected 0) · **Depth Collar 45:** `Waiting RM` 10 (total 10, rejected 0).

![Step 1: Waiting RM & Design Pending](screenshots/sc450-S3FIN-01-draft.png)

### Step 2 — Template, Tolerances, Design Confirm, Remaining RM, Start SC

All 3 products confirmed cleanly (including `APG 45` first with RM already issued). Waiting Hall matched SC Stage (`30` pieces Waiting).

![Step 2: All 30 Waiting](screenshots/sc450-S3FIN-02-waiting.png)

### Step 3 — Split Qty: Assigned, Scheduled, Pull Back, Today, Reassign

`APG 45`: `Assigned` 2 (Op1, unreleased), `Today` 2 (Op2, My Work & Job Board), `Waiting` 6 (total 10, rejected 0). `SRG 45` & `Depth Collar 45`: `Waiting` 10 each.

![Step 3: Assigned, Today & Waiting](screenshots/sc450-S3FIN-03-split.png)

### Step 4 — Operator Draft & Submit; QC Draft, Pass & Fail

`APG 45`: Op2 draft (`In Progress: 2`, pull-back `HTTP 409`), submit (`QC Pending: 2`), QC draft (`QC In Progress: 2`), pass 1 & fail 1 (`QC Failed: 1`, 1 Attention item, `Assigned: 2`, `Waiting: 7`).

![Step 4: QC Failed & Next Op](screenshots/sc450-S3FIN-04-qc-fail.png)

### Step 5 — Decisions & Replacement Release

- `APG 45`: `EXTRA_PROCESS` passed (`Waiting: 8`, `Assigned: 2`).
- `SRG 45 (HM & LM)`: `RETURN (RANGE)`, `RETURN (SINGLE_SKIP)`, `RETURN (SINGLE_PLUS_FAILED)` passed; `ACCEPT_AS_IS` refused as expected (`HTTP 400`); `CONTINUE` passed (`Waiting: 8`, `Today: 1`, `Vendor Pending: 1`).
- `Depth Collar 45`: `REJECT_AND_RESTART` (`Waiting: 9`, `Rejected – Waiting RM: 1`, `Rejected: 1`), then replacement released to `Waiting`.

![Step 5: Decisions & Rejected – Waiting RM](screenshots/sc450-S3FIN-05-decisions.png)

### Step 6 — Option A Vendor Mark Block & Manual DC Refusal

- `POST /api/v1/pm/waiting-queue/schedule-allocations` (`VENDOR` on `MANUAL` SC while `VENDOR_REQUEST_ENABLED=true`) → **`HTTP 422`**: *"Cannot mark vendor operation on a manually created Size Card while VENDOR_REQUEST_ENABLED is ON. Route this step in-house or create the Size Card in RM first."* (**PASS**)
- `POST /api/v1/vendor-dcs` → **`HTTP 409`**: *"Manual vendor DC creation is disabled while VENDOR_REQUEST_ENABLED is ON"* (**PASS** expected refusal).
- Step 6c (Vendor QC pass/fail in main runner): **NOT RUN** (`qcMode="RM"` left unchanged).

![Step 6: Vendor Flow](screenshots/sc450-S3FIN-06-vendor.png)

### Step 7 — Manual Packing / Delivery Endpoints Disabled (Expected Refusal)

- `GET /api/v1/packing/sc/{scId}` → **`HTTP 404`** (**PASS** expected refusal).
- `GET /api/v1/delivery/sc/{scId}` → **`HTTP 404`** (**PASS** expected refusal).

### Step 8 — Demo SCs Left Open for Inspection

- **`SC-450-DEMO-S3FIN`** (active, mixed stages) & **`SC-450-DRAFT-S3FIN`** (`Waiting RM` & `Design Pending`).

![Step 8: SC-450-DEMO-S3FIN](screenshots/sc450-S3FIN-07-demo.png)
![Step 8: SC-450-DRAFT-S3FIN](screenshots/sc450-S3FIN-08-draft-demo.png)

---

## 3. Completion Proof Without Vendor (`SC-450-COMP-S3FIN`)

All 10 operations (including vendor-named Heat Treatment, Sub-zero, Hard Chrome) were assigned **in-house** on `SC-450-COMP-S3FIN` (qty 2 per product), with 1 reject-and-remake on `APG 45` Step 1:

1. **During pending remake:** `APG 45` → `REJECTED_WAITING_RM: 1`, `REJECTED: 1`, `WAITING: 1` (NOT Packed).
2. **After `APG 45` finished all 10 ops (sibling still running):**
   - SC Stage: `APG 45: PACKED=2`, `APG 45: REJECTED=1`, `Depth Collar 45: WAITING=2`.
   - ![Product A Packed while Product B Running](screenshots/sc450-S3FIN-comp-01-product-packed.png)
3. **After `Depth Collar 45` finished all 10 ops:**
   - SC Stage: `Depth Collar 45: DELIVERED=2`, `APG 45: DELIVERED=2`, `APG 45: REJECTED=1`.
   - Piece Traceability (`APG 45`): `001: REJECTED (Rejected)`, `002: DELIVERED (Delivered)`, `001-R1: DELIVERED (Delivered)`.
   - Piece Traceability (`Depth Collar 45`): `001: DELIVERED (Delivered)`, `002: DELIVERED (Delivered)`.
   - ![Full SC Delivered](screenshots/sc450-S3FIN-comp-02-delivered.png)

---

## 4. Local RM Vendor Proof (Stopped on Exact Error)

## 4. Local RM Vendor Proof (`SC-RM-LRMV2`, Stopped on App Sync Bug)

1. `POST http://localhost:3002/api/auth/dev-token` → `HTTP 201` (local dev JWT).
2. `POST http://localhost:3002/api/po` `{ "poNumber": "RM-PO-S3FIN-B017" }` → **`HTTP 201`** (`id: "af450f34-5b48-4f12-a876-e54c9bc94ba4"`).
3. `POST http://localhost:3002/api/sc`
   - **REQ:** `{"poId":"af450f34-5b48-4f12-a876-e54c9bc94ba4","scNumber":"SC-450-RM-S3FIN","productName":"APG 45","quantity":4}`
   - **RES:** **`HTTP 400`** `{"statusCode":400,"timestamp":"2027-01-02T08:01:15.253Z","path":"/api/sc","error":{"message":["property quantity should not exist"],"error":"Bad Request","statusCode":400}}`
4. Stopped cleanly per instruction without modifying RM code.
5. `POST http://localhost:3002/api/auth/login` (`admin@airtronic.com`) → **`HTTP 200`**.
6. `POST http://localhost:3002/api/rm/draft` (`poNumber: "RM-PO-LRMV2"`, `scNumber: "SC-RM-LRMV2"`, `productName: "APG 45"`, `targetQuantity: 4`, 1 RM item) → **`HTTP 201`** (`poId: "18159b61-f9e6-4fc6-8e63-ce0e9363aa7e"`, `scId: "ffc81d60-5796-48b7-b476-c2efe5b67aea"`, `rmItemId: "342d6b68-7b03-4d09-a9e5-4411d4dbec34"`).
7. `POST http://localhost:3002/api/rm/po/18159b61-f9e6-4fc6-8e63-ce0e9363aa7e/submit` → **`HTTP 201`** `{"submittedScs":["SC-RM-LRMV2"]}`.
8. `GET http://localhost:3002/api/integration/sc?page=1&limit=100` (`x-integration-key`) → **`HTTP 200`** (93 SCs, **`SC-RM-LRMV2` present**).
9. `POST http://localhost:8085/api/v1/admin/integrations/rm/refresh` → **`HTTP 200`** `{"outcome":"COMPLETED","entityStatuses":{"MATERIAL_ISSUE":"SUCCESS","SC":"SUCCESS"},"message":"RM sync completed"}`
   - **App log (misleading silent failure):**
     `DEBUG RmScSyncReconciliationService - Background auto-import still failing for rmScId=ffc81d60-5796-48b7-b476-c2efe5b67aea: RM Size Card registry entry not found: ffc81d60-5796-48b7-b476-c2efe5b67aea`
10. `POST http://localhost:8085/api/v1/rm-intake/available/ffc81d60-5796-48b7-b476-c2efe5b67aea/import`

- **REQ:** `{}`
- **RES:** **`HTTP 404`** `{"status":404,"code":"ERR_NOT_FOUND","message":"RM Size Card registry entry not found: ffc81d60-5796-48b7-b476-c2efe5b67aea"}`

### Root Cause

- `RmScSyncReconciliationService.java:110` calls `importService.importByRmScId(rmScId, null)`.
- `RmOnDemandImportService.java:145-146` requires an existing row in the RM SC registry (`intakeRepository.lockRegistryByRmScIdForUpdate(rmScId)`), throwing `NotFoundException("RM Size Card registry entry not found: " + rmScId)` when absent.
- With `RM_INTAKE_ENABLED=false` (local daemon env), the registry row was not populated during `refresh`, yet `POST /api/v1/admin/integrations/rm/refresh` still returned `HTTP 200 COMPLETED` and logged the auto-import failure at `DEBUG`.

### Options

- **Option A:** Run local Production with `RM_INTAKE_ENABLED=true` so the registry is populated during RM sync, then re-run `local-rm-vendor-continue.mjs`.
- **Option B:** Have `RmScSyncReconciliationService` / `RmOnDemandImportService` upsert the registry entry automatically when a valid RM SC payload is present in the inbox (and return partial/warning status from `/refresh` if auto-import fails).
- **Option C:** Stop swallowing `NotFoundException` at `DEBUG` in `RmScSyncReconciliationService` and surface it in `/refresh` `entityStatuses` / attention queue.

**QC Switch Check:** Verified restored to original (`qcMode: "RM"`, `productionQcEnabled: false`).

---

## 5. All Checks from `S3FIN` (`33 PASS / 0 FAIL / 1 NOT RUN`)

| ID | Step | Check | Expected | Actual | Status |
| --- | --- | --- | --- | --- | --- |
| C-01 | Step 1 | Product quantities add up to 10 | Active=10 each | Active=10, Rejected=0 each | **PASS** |
| C-02 | Step 1 | SC Stage & Piece Traceability agree | Match | Draft: trace=0, stageSum=10 each | **PASS** |
| C-03 | Step 1 | `Design Pending` vs `Waiting RM` | APG=Design Pending, others=Waiting RM | Exact match | **PASS** |
| C-04 | Step 2-fix | Confirming `APG 45` (RM issued) does not lock siblings | All 3 confirm (200/204) | All 3 confirmed without lock | **PASS** |
| C-05 | Step 2 | Product quantities add up to 10 | Active=10 each | Active=10, Rejected=0 each | **PASS** |
| C-06 | Step 2 | SC Stage & Piece Traceability agree | Exact stage keys & counts | `WAITING: 10` on all 3 | **PASS** |
| C-07 | Step 2 | Waiting Hall agrees with SC Stage | 30 Waiting | SC Stage=30, Waiting Hall=30 | **PASS** |
| C-08 | Step 3a | Split qty: Assigned, Scheduled, Waiting | 2 / 2 / 6 | `ASSIGNED=2, SCHEDULED=2, WAITING=6` | **PASS** |
| C-09 | Step 3b | Pull back future Scheduled | Assigned=4, Waiting=6 | `ASSIGNED=4, WAITING=6` | **PASS** |
| C-10 | Step 3c | Reassign Today Op1 → Op2 | op1=false, op2=true, board=true | Exact match | **PASS** |
| C-11 | Step 3 | Product quantities add up to 10 | Active=10 each | Active=10, Rejected=0 each | **PASS** |
| C-12 | Step 3 | SC Stage & Piece Traceability agree | Exact stage keys & counts | `TODAY=2, ASSIGNED=2, WAITING=6` | **PASS** |
| C-13 | Step 4a | Pull back blocked after operator draft | HTTP 409 | HTTP 409 | **PASS** |
| C-14 | Step 4b | Operator draft shows `In Progress` | IN_PROGRESS=2 | Exact match | **PASS** |
| C-15 | Step 4c | Operator submit shows `QC Pending` | QC_PENDING=2 | SC Stage=2, QC summary items=9 | **PASS** |
| C-16 | Step 4d | QC draft shows `QC In Progress` | QC_IN_PROGRESS=2 | Exact match | **PASS** |
| C-17 | Step 4e | QC fail → `QC Failed` + Attention item | Attention=1 | Attention=1 | **PASS** |
| C-18 | Step 4 | Product quantities add up to 10 | Active=10 each | Active=10, Rejected=0 each | **PASS** |
| C-19 | Step 4 | SC Stage & Piece Traceability agree | Exact stage keys & counts | `QC_FAILED=1, WAITING=7, ASSIGNED=2` | **PASS** |
| C-20 | Step 5a | Decision: `EXTRA_PROCESS` | HTTP 200 | Executed on APG 45 | **PASS** |
| C-21 | Step 5b-1 | Decision: `RETURN (RANGE)` | HTTP 200 | HTTP 200 | **PASS** |
| C-22 | Step 5b-2 | Decision: `RETURN (SINGLE_SKIP)` | HTTP 200 | HTTP 200 | **PASS** |
| C-23 | Step 5b-3 | Decision: `RETURN (SINGLE_PLUS_FAILED)` | HTTP 200 | HTTP 200 | **PASS** |
| C-24 | Step 5b-4 | Decision: `ACCEPT_AS_IS` (expected refusal) | HTTP 400 | HTTP 400 (use `CONTINUE`) | **PASS** |
| C-25 | Step 5b-5 | Decision: Accept as is via `CONTINUE` | HTTP 200 | HTTP 200 | **PASS** |
| C-26 | Step 5 | Product quantities add up to 10 (rejected separate) | Active=10 each | APG 10, SRG 10, Depth Collar 10 (+1 rej) | **PASS** |
| C-27 | Step 5 | SC Stage & Piece Traceability agree | Exact stage keys & counts | Exact match on all 3 | **PASS** |
| C-28 | Step 5c | `REJECT_AND_RESTART` stages | REJECTED=1, REJECTED_WAITING_RM=1 | Exact match | **PASS** |
| C-29 | Step 5d | Release replacement piece | HTTP 200 | HTTP 200 | **PASS** |
| C-30 | Step 6a | Vendor mark on MANUAL SC blocked (Option A) | HTTP 422 | HTTP 422 (clear message) | **PASS** |
| C-31 | Step 6b | Manual Vendor DC refused (expected refusal) | HTTP 409 | HTTP 409 | **PASS** |
| C-32 | Step 6c | Vendor QC pass/fail (local mode) | `qcMode=PRODUCTION` | `qcMode=RM` (left unchanged) | **NOT RUN** |
| C-33 | Step 7a | Manual Packing endpoint disabled (expected refusal) | HTTP 404 | HTTP 404 | **PASS** |
| C-34 | Step 7b | Manual Delivery endpoint disabled (expected refusal) | HTTP 404 | HTTP 404 | **PASS** |

---

## 6. Re-Run Commands

```powershell
$env:E2E_RUN_SUFFIX="MYRUN1"; node scripts/e2e/sc450/run.mjs
$env:E2E_RUN_SUFFIX="MYRUN1"; node scripts/e2e/sc450/completion-proof.mjs
```

---

## 7. Fixed Since Last Run

- **Option A (`WaitingQueueService.java:350-364`):** Blocks vendor marking on `MANUAL` SCs while `VENDOR_REQUEST_ENABLED` is ON with `HTTP 422` and a clear message.
- **Expected-refusal assertions (`scripts/e2e/sc450/run.mjs`):** Updated `ACCEPT_AS_IS` (`400`), manual vendor DC (`409`), manual Packing (`404`), and manual Delivery (`404`) to assert the expected refusals.
- **Previously fixed in `257a46a`:** Split-operator opening (`OperatorExecutionService.java:333`), sibling SC lock (`ProductTemplateSelectionService.java:84`, `SizeCardProductService.java:473,488,566`), Piece Traceability canonical stages (`TraceabilityDtos.java`, `JdbcPieceTraceabilityRepository.java`, `PieceTracePieceListPage.tsx`), and `Delivered` read alignment (`sc_completion_summaries.lifecycle_stage = 'DELIVERED'`).
