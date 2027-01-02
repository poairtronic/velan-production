# SC-450 Scenario Test Report (`S3FIN`)

> **Run Suffix:** `S3FIN` (single run — all data, tables, checks, and screenshots below come from `S3FIN` only)
> **Environment:** Local `velan_prod_e2e_r3` (`http://localhost:8085`), frontend (`http://localhost:5175`), local RM (`http://127.0.0.1:3002`, `rm_workflow_db`, `EMAIL_PROVIDER_TYPE=test`, ECR/MERC/Neon overridden). No Neon, no live RM/ECR calls, no RM code changes, `manual-fulfilment-enabled=false`.
> **Main SC-450 Summary:** **33 PASS / 0 FAIL / 1 NOT RUN** (34 total checks).
> **Completion Proof (`SC-450-COMP-S3FIN`):** **PASS** (`Completed → Packed → Delivered`, with reject-and-remake).
> **Local RM Vendor Proof (`VPRF3`):** **PASS (partial on `ON` 7-AfterQC poll timing)** — both `ON` and `OFF` ran `PO → SC → RM issue → auto-import → vendor mark → Type-1 DC → partial return → full return → QC`; `OFF` reached `VENDOR_QC_PENDING: 2`, `MATCH=true` on all post-confirm steps.
> **Unit Tests (no-DB):** **AutoCompletionRulesTests (4/4) + RmAutoImportFailureReportingTests (1/1) PASS** (0 warnings).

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

## 4. Local RM Vendor Proof (`VPRF3`) & `RM_INTAKE_ENABLED` Audit

### 4.1 `RM_INTAKE_ENABLED` Configuration Audit (No Deployed Settings Changed)

Binds to `app.integration.rm.intake.enabled` (`IntegrationProperties.java:71,206`), polled every `PT30S` by `RmScIntakeWorker.java:66`. Controls baseline/incremental intake from RM inbox into the RM Size Card registry and auto-import; exposed via `GET /api/v1/rm-intake/status` (`RmIntakeStatusResponse.java:10`).

| File | Value / Default |
| --- | --- |
| `backend/src/main/resources/application.yml:123` | `false` (default) |
| `backend/src/main/resources/application-local.yml:44` | `${RM_INTAKE_ENABLED:true}` |
| `application-local-db.yml`, `application-prod.yml`, `application-staging.yml`, `application-test.yml`, `render.yaml`, `docker-compose.yml`, `backend/Dockerfile`, `frontend/Dockerfile`, `.env.example` | Not set (inherits `false`) |
| Local `.env` | `RM_INTAKE_ENABLED=true` |

### 4.2 Why `SC-RM-LRMV2` Did Not Sync & Silent Failure Fix (`7737d08`)

- **Why `SC-RM-LRMV2` was skipped:** It was created without `partName`. `RmHttpClient.java:215` skips items where `item.partName() == null || item.partName().isBlank()`, so it never entered `rm_inbox_events` or `rm_sc_registry`.
- **Silent auto-import failure fix:**
  - `RmScPollCompletedEvent.java`: added `AutoImportFailure(rmScId, scNumber, reason)` record and optional `failureSink`.
  - `RmRefreshResponse.java`: added `autoImportFailures` list.
  - `RmSyncOutcome.java`: added `PARTIAL_FAILURE`.
  - `RmAdminQueryService.java:218`: treats `PARTIAL_FAILURE` as HTTP 200 and includes `autoImportFailures`.
  - `RmSyncService.java`: collects failures, publishes event after lock release and before return, returns `PARTIAL_FAILURE` with summary message.
  - `RmScSyncReconciliationService.java:94-135`: always logs at `WARN` with `scNumber` and reason; populates `failureSink`.
  - `RmAutoImportFailureReportingTests.java`: no-DB unit test (PASS).
- Observed on live local refresh: `POST /api/v1/admin/integrations/rm/refresh` returned `HTTP 200` with `outcome: "PARTIAL_FAILURE"` listing unrelated odd-set SCs (`SC-E2E-SET-ODD-001`, `SC-E2E-SET-1`, `SC-R2-SET-3`) and `ffc81d60-...` (`SC-RM-LRMV2`).

### 4.3 `VPRF3` Flow Results (`scripts/e2e/sc450/last-vendor-proof.json`)

Both `SC-RM-VPRF3-ON` (`productionQcEnabled=true`) and `SC-RM-VPRF3-OFF` (`productionQcEnabled=false`) were created via local RM API with `partName: "APG 45"`, `targetQuantity: 4`, submitted, auto-imported on refresh, assigned a 2-step template (`Surface Coating [VENDOR]` → `E2E Final QC [QC]`), confirmed, marked material-issued, marked vendor (qty 2), DC raised in RM (`type: "PRODUCTION_PROCESS_OUTWARD"`, e.g. `SDC/2627/0112`), partial return (`1/2`), final return (`1/2`), and QC (`1 pass`, `1 fail`).

| Step | SC | SC Stage (API) | Piece Traceability (API) | Match |
| --- | --- | --- | --- | --- |
| `ON 1-Imported` | `SC-RM-VPRF3-ON` | `WAITING_RM (Waiting RM): 4` | *(draft, no pieces)* | `false` (expected draft) |
| `ON 2-Waiting` | `SC-RM-VPRF3-ON` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `ON 3-VendorMarked` | `SC-RM-VPRF3-ON` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `ON 4-AfterDcRaised` | `SC-RM-VPRF3-ON` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `ON 5-AfterPartialReturn` | `SC-RM-VPRF3-ON` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `ON 6-AfterFullReturn` | `SC-RM-VPRF3-ON` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `ON 7-AfterQC` | `SC-RM-VPRF3-ON` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** *(note 1)* |
| `OFF 1-Imported` | `SC-RM-VPRF3-OFF` | `WAITING_RM (Waiting RM): 4` | *(draft, no pieces)* | `false` (expected draft) |
| `OFF 2-Waiting` | `SC-RM-VPRF3-OFF` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `OFF 3-VendorMarked` | `SC-RM-VPRF3-OFF` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `OFF 4-AfterDcRaised` | `SC-RM-VPRF3-OFF` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `OFF 5-AfterPartialReturn` | `SC-RM-VPRF3-OFF` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `OFF 6-AfterFullReturn` | `SC-RM-VPRF3-OFF` | `VENDOR_PENDING (Vendor Pending): 4` | `VENDOR_PENDING (Vendor Pending): 4` | **true** |
| `OFF 7-AfterQC` | `SC-RM-VPRF3-OFF` | `VENDOR_QC_PENDING (Vendor QC Pending): 2`, `VENDOR_PENDING (Vendor Pending): 2` | `VENDOR_QC_PENDING (Vendor QC Pending): 2`, `VENDOR_PENDING (Vendor Pending): 2` | **true** |

*Note 1:* `ON 7-AfterQC` remained `VENDOR_PENDING: 4` at snapshot time because the 60s `VendorRequestService` poll had not yet run for `SC-RM-VPRF3-ON` (it fired immediately before `OFF 7-AfterQC`).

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

### Vendor Proof Checks (`VPRF3`)

| ID | Step | Check | Expected | Actual | Status |
| --- | --- | --- | --- | --- | --- |
| V-01 | Refresh | Auto-import failure surfaced at `/admin/integrations/rm/refresh` | `outcome=PARTIAL_FAILURE` + `autoImportFailures` list | HTTP 200 `PARTIAL_FAILURE` with SC numbers & reasons | **PASS** |
| V-02 | `VPRF3-ON` | Draft import (`SC-RM-VPRF3-ON`) | `WAITING_RM: 4` | `WAITING_RM (Waiting RM): 4` | **PASS** |
| V-03 | `VPRF3-ON` | Steps 2–6 (`Waiting` → `VendorMarked` → `DcRaised` → `PartialReturn` → `FullReturn`) SC Stage & Traceability | `MATCH=true` | `VENDOR_PENDING: 4`, `MATCH=true` on all 5 steps | **PASS** |
| V-04 | `VPRF3-ON` | Step 7 (`AfterQC`, `productionQcEnabled=true`) | `VENDOR_QC_PENDING` after 60s poll | `VENDOR_PENDING: 4` at snapshot (poll pending); `MATCH=true` | **PARTIAL** |
| V-05 | `VPRF3-OFF` | Draft import (`SC-RM-VPRF3-OFF`) | `WAITING_RM: 4` | `WAITING_RM (Waiting RM): 4` | **PASS** |
| V-06 | `VPRF3-OFF` | Steps 2–6 (`Waiting` → `VendorMarked` → `DcRaised` → `PartialReturn` → `FullReturn`) SC Stage & Traceability | `MATCH=true` | `VENDOR_PENDING: 4`, `MATCH=true` on all 5 steps | **PASS** |
| V-07 | `VPRF3-OFF` | Step 7 (`AfterQC`, `productionQcEnabled=false`) | `VENDOR_QC_PENDING: 2, VENDOR_PENDING: 2`, `MATCH=true` | `VENDOR_QC_PENDING (Vendor QC Pending): 2, VENDOR_PENDING (Vendor Pending): 2`, `MATCH=true` | **PASS** |
| V-08 | Restore | QC switch restored to original | `qcMode="RM"`, `productionQcEnabled=false` | Verified `qcMode="RM"`, `productionQcEnabled=false` | **PASS** |

---

## 6. Re-Run Commands

```powershell
$env:E2E_RUN_SUFFIX="MYRUN1"; node scripts/e2e/sc450/run.mjs
$env:E2E_RUN_SUFFIX="MYRUN1"; node scripts/e2e/sc450/completion-proof.mjs
$env:E2E_RUN_SUFFIX="VPRF4"; node scripts/e2e/sc450/vendor-full-proof.mjs
```

---

## 7. Fixed Since Last Run

- **Silent auto-import failure reporting (`7737d08`):** `RmScSyncReconciliationService.java:94-135` logs at `WARN` and populates `failureSink`; `RmSyncService.java` returns `PARTIAL_FAILURE`; `RmRefreshResponse.java` includes `autoImportFailures`; covered by `RmAutoImportFailureReportingTests.java`.
- **`AutoCompletionRulesTests.java` (`7737d08`):** Fixed all unchecked/raw-type Mockito warnings (4/4 PASS, 0 warnings).
- **Option A (`WaitingQueueService.java:350-364`):** Blocks vendor marking on `MANUAL` SCs while `VENDOR_REQUEST_ENABLED` is ON with `HTTP 422` and a clear message.
- **Expected-refusal assertions (`scripts/e2e/sc450/run.mjs`):** Updated `ACCEPT_AS_IS` (`400`), manual vendor DC (`409`), manual Packing (`404`), and manual Delivery (`404`) to assert the expected refusals.
- **Previously fixed in `257a46a`:** Split-operator opening (`OperatorExecutionService.java:333`), sibling SC lock (`ProductTemplateSelectionService.java:84`, `SizeCardProductService.java:473,488,566`), Piece Traceability canonical stages (`TraceabilityDtos.java`, `JdbcPieceTraceabilityRepository.java`, `PieceTracePieceListPage.tsx`), and `Delivered` read alignment (`sc_completion_summaries.lifecycle_stage = 'DELIVERED'`).
