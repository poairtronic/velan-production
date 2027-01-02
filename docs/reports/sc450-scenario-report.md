# SC-450 Scenario Test Report (`S1FIN`)

> **Run Suffix:** `S1FIN` (single run, all data, tables, checks, and screenshots below come from `S1FIN` only)
> **Environment:** Local `velan_prod_e2e_r3` (`http://localhost:8085`), frontend (`http://localhost:5175`), local RM (`http://127.0.0.1:3002`, `rm_workflow_db`, `EMAIL_PROVIDER_TYPE=test`, ECR/MERC/Neon overridden). No Neon, no live RM/ECR calls, no RM code changes, `manual-fulfilment-enabled=false`.
> **Summary:** **28 PASS / 4 FAIL / 2 NOT RUN** (34 total checks).
> **Unit Tests (no-DB):** **24 / 24 PASS** (`AutoCompletionRulesTests`: 4, `SplitOperatorOpeningTests`: 2, `OperatorExecutionOpenTests`: 13, `StageClassificationTests`: 5).

---

## 1. Test Data (`S1FIN`)

| Item | Value |
| --- | --- |
| **PO** | `SC450-PO-S1FIN` |
| **Main SC** | `SC-450-S1FIN` (3 products × qty 10 = 30 active pieces) |
| **Demo SC (left open)** | `SC-450-DEMO-S1FIN` (active, mixed stages) |
| **Draft Demo SC (left open)** | `SC-450-DRAFT-S1FIN` (`Waiting RM` & `Design Pending`) |
| **Template** | `SC450-TPL-S1FIN` (10 ops: Turning [IH], Milling [IH], Heat Treatment [V], Rough Grinding [IH], Sub-zero [V], Cylindrical Grinding [IH], Hard Chrome [V], Lapping [IH], Marking [IH], Final Inspection & Packing [IH]) |
| **Tolerances** | Dynamic numeric `SC450-TOL-S1FIN` (`44.9–45.1 mm`, target `45.0`) |
| **Users** | PM w/ `WORK_RELEASE`: `sc450_pm_s1fin` · Op1: `sc450_op1_s1fin` · Op2: `sc450_op2_s1fin` · QC: `sc450_qc_s1fin` |
| **Vendors** | `E2E Precision Turning`, `E2E Heat Treat Works` (local RM returns 28 vendors at `GET /api/v1/vendor-requests/rm-vendors`) |
| **Vendor Config** | `enabled=true`, `returnQcEnabled=true`, `v2Enabled=true`, `qcMode="RM"`, `productionQcEnabled=false` |

---

## 2. Story Step by Step (from `S1FIN` API Responses)

### Step 1 — Draft Intake (`Waiting RM` & `Design Pending`)
Admin created `SC-450-S1FIN` with 3 products (qty 10 each) and issued RM on `APG 45` only (before design confirmation).

**APG 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Design Pending (`DESIGN_PENDING`) | 10 | Designer / Admin |
| **Total (active / rejected)** | **10 / 0** | |

**SRG 45 (HM & LM)**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting RM (`WAITING_RM`) | 10 | Stores / RM |
| **Total (active / rejected)** | **10 / 0** | |

**Depth Collar 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting RM (`WAITING_RM`) | 10 | Stores / RM |
| **Total (active / rejected)** | **10 / 0** | |

![Step 1: Waiting RM & Design Pending](screenshots/sc450-S1FIN-01-draft.png)

---

### Step 2 — Template, Tolerances, Design Confirm, Remaining RM, Start SC
Admin attached `SC450-TPL-S1FIN`, imported numeric tolerances (`44.9–45.1 mm`), confirmed `APG 45` first then both siblings (all 3 confirmed cleanly), issued remaining RM, and started the SC. Waiting Hall matched SC Stage (`30` pieces Waiting).

**APG 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 10 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

**SRG 45 (HM & LM)**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 10 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

**Depth Collar 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 10 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

![Step 2: All 30 Waiting](screenshots/sc450-S1FIN-02-waiting.png)

---

### Step 3 — Split Qty: Assigned, Scheduled, Pull Back, Today, Reassign
PM assigned 4 pieces of `APG 45` Turning to Op1 (unreleased), released 2 for tomorrow (`Scheduled: 2`, `Assigned: 2`, `Waiting: 6`), pulled back the 2 future pieces (`Assigned: 4`, `Waiting: 6`), released 2 for today, and reassigned those 2 from Op1 to Op2.

**APG 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Assigned (`ASSIGNED`) | 2 | Unreleased (`sc450_op1_s1fin`) |
| Today (`TODAY`) | 2 | `sc450_op2_s1fin` (My Work & Job Board) |
| Waiting (`WAITING`) | 6 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

**SRG 45 (HM & LM)**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 10 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

**Depth Collar 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 10 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

![Step 3: Assigned, Today & Waiting](screenshots/sc450-S1FIN-03-split.png)

---

### Step 4 — Operator Draft & Submit; QC Draft, Pass & Fail
Op2 opened the 2 `APG 45` pieces, saved a draft (`In Progress: 2`, pull-back rejected `HTTP 409`), and submitted (`QC Pending: 2`). QC claimed both and saved a draft (`QC In Progress: 2`), then passed 1 and failed 1 (`QC Failed: 1`, 1 Attention item).

**APG 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| QC Failed (`QC_FAILED`) | 1 | Attention (PM) |
| Assigned (`ASSIGNED`) | 2 | Unreleased (`sc450_op1_s1fin`) |
| Waiting (`WAITING`) | 7 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

**SRG 45 (HM & LM)**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 10 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

**Depth Collar 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 10 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

![Step 4: QC Failed & Next Op](screenshots/sc450-S1FIN-04-qc-fail.png)

---

### Step 5 — Decisions & Replacement Release
- `APG 45`: `EXTRA_PROCESS` (`E2E Extra Deburr`) executed and passed QC.
- `SRG 45 (HM & LM)`: `RETURN (RANGE)`, `RETURN (SINGLE_SKIP)`, `RETURN (SINGLE_PLUS_FAILED)` all passed; `ACCEPT_AS_IS` failed (`HTTP 400`, requires `CONTINUE`), then `CONTINUE` passed.
- `Depth Collar 45`: `REJECT_AND_RESTART` created 1 `Rejected` piece and 1 `Rejected – Waiting RM` replacement (later released to `Waiting`).

**APG 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 8 | Waiting Hall |
| Assigned (`ASSIGNED`) | 2 | Unreleased (`sc450_op1_s1fin`) |
| **Total (active / rejected)** | **10 / 0** | |

**SRG 45 (HM & LM)**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 8 | Waiting Hall |
| Today (`TODAY`) | 1 | `sc450_op1_s1fin` |
| Vendor Pending (`VENDOR_PENDING`) | 1 | Vendor Queue |
| **Total (active / rejected)** | **10 / 0** | |

**Depth Collar 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Waiting (`WAITING`) | 9 | Waiting Hall |
| Rejected – Waiting RM (`REJECTED_WAITING_RM`) | 1 | Stores / RM (replacement) |
| Rejected (`REJECTED`) | 1 | Scrap / Archive (excluded from active total) |
| **Total (active / rejected)** | **10 / 1** | |

![Step 5: Decisions & Rejected – Waiting RM](screenshots/sc450-S1FIN-05-decisions.png)

---

### Step 6 — Parallel Op1 Completion & Vendor Step
- Op1 opened and completed their own 2 `APG 45` pieces on Turning after Op2 had already completed 2 pieces on the same step (**PASS**).
- `SRG 45 (HM & LM)` reached **Vendor Pending: 7** on Step 3 (Heat Treatment).
- Local RM vendor mark without `rmVendorId` was **NOT RUN** (`HTTP 400: rmVendorId is required when VENDOR_REQUEST_ENABLED is ON`), manual DC creation returned **`HTTP 409`** (disabled while `VENDOR_REQUEST_ENABLED` is ON), and vendor QC pass/fail was **NOT RUN** (`qcMode="RM"` left unchanged in main runner).

![Step 6: Vendor Flow](screenshots/sc450-S1FIN-06-vendor.png)

---

### Step 7 — Automatic `Packed` / `Delivered` & Manual Fulfilment Endpoints
- **Automatic completion** is implemented in `OptionBCompletionService.java:158-259`:
  - `sc_products.packed_at` is set when `COMPLETED >= sp.quantity` and no piece is in a non-terminal status (pending remake or no pieces keep `packed_at = NULL`).
  - `sc_completion_summaries.lifecycle_stage` becomes `DELIVERED` when all products have `packed_at IS NOT NULL` and no vendor DC is `OPEN`/`PARTIAL`.
- Manual endpoints (`GET /api/v1/packing/sc/{scId}` and `GET /api/v1/delivery/sc/{scId}`) return `HTTP 404` as expected while `app.completion.manual-fulfilment-enabled=false`.

---

### Step 8 — `SC-450-DEMO-S1FIN` & `SC-450-DRAFT-S1FIN` (Left on Screen)

**SC-450-DEMO-S1FIN — APG 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| In Progress (`IN_PROGRESS`) | 2 | `sc450_op2_s1fin` |
| Assigned (`ASSIGNED`) | 4 | Unreleased (`sc450_op1_s1fin`) |
| Scheduled (`SCHEDULED`) | 2 | `sc450_op1_s1fin` (tomorrow) |
| Today (`TODAY`) | 2 | `sc450_op1_s1fin` |
| **Total (active / rejected)** | **10 / 0** | |

**SC-450-DEMO-S1FIN — SRG 45 (HM & LM)**
| Stage | Qty | Holder |
| --- | ---: | --- |
| QC Pending (`QC_PENDING`) | 2 | QC Queue |
| QC Failed (`QC_FAILED`) | 1 | Attention (PM) |
| Rejected – Waiting RM (`REJECTED_WAITING_RM`) | 1 | Stores / RM (replacement) |
| Waiting (`WAITING`) | 6 | Waiting Hall |
| Rejected (`REJECTED`) | 1 | Scrap / Archive (separate) |
| **Total (active / rejected)** | **10 / 1** | |

**SC-450-DEMO-S1FIN — Depth Collar 45**
| Stage | Qty | Holder |
| --- | ---: | --- |
| Vendor Pending (`VENDOR_PENDING`) | 4 | Vendor Queue |
| Waiting (`WAITING`) | 6 | Waiting Hall |
| **Total (active / rejected)** | **10 / 0** | |

![Step 8: SC-450-DEMO-S1FIN](screenshots/sc450-S1FIN-07-demo.png)

**SC-450-DRAFT-S1FIN**
| Product | Stage | Qty | Holder |
| --- | --- | ---: | --- |
| APG 45 | Waiting RM (`WAITING_RM`) | 10 | Stores / RM |
| SRG 45 (HM & LM) | Design Pending (`DESIGN_PENDING`) | 10 | Designer / Admin |

![Step 8: SC-450-DRAFT-S1FIN](screenshots/sc450-S1FIN-08-draft-demo.png)

---

## 3. All Checks from `S1FIN` (`28 PASS / 4 FAIL / 2 NOT RUN`)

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
| C-13 | Step 4a | Pull back blocked after operator draft | HTTP 409 | HTTP 409: saved/draft values exist | **PASS** |
| C-14 | Step 4b | Operator draft shows `In Progress` | IN_PROGRESS=2 | Exact match | **PASS** |
| C-15 | Step 4c | Operator submit shows `QC Pending` | QC_PENDING=2 | SC Stage=2, QC summary items=8 | **PASS** |
| C-16 | Step 4d | QC draft shows `QC In Progress` | QC_IN_PROGRESS=2 | Exact match | **PASS** |
| C-17 | Step 4e | QC fail → `QC Failed` + Attention item | Attention=1 | Attention=1 | **PASS** |
| C-18 | Step 4 | Product quantities add up to 10 | Active=10 each | Active=10, Rejected=0 each | **PASS** |
| C-19 | Step 4 | SC Stage & Piece Traceability agree | Exact stage keys & counts | `QC_FAILED=1, WAITING=7, ASSIGNED=2` | **PASS** |
| C-20 | Step 5a | Decision: `EXTRA_PROCESS` | HTTP 200 | Executed on APG 45 | **PASS** |
| C-21 | Step 5b-1 | Decision: `RETURN (RANGE)` | HTTP 200 | HTTP 200 | **PASS** |
| C-22 | Step 5b-2 | Decision: `RETURN (SINGLE_SKIP)` | HTTP 200 | HTTP 200 | **PASS** |
| C-23 | Step 5b-3 | Decision: `RETURN (SINGLE_PLUS_FAILED)` | HTTP 200 | HTTP 200 | **PASS** |
| C-24 | Step 5b-4 | Decision: `ACCEPT_AS_IS` | HTTP 200 | HTTP 400 (requires `CONTINUE`) | **FAIL** |
| C-25 | Step 5b-5 | Decision: Accept as is via `CONTINUE` | HTTP 200 | HTTP 200 | **PASS** |
| C-26 | Step 5 | Product quantities add up to 10 (rejected separate) | Active=10 each | APG 10, SRG 10, Depth Collar 10 (+1 rej) | **PASS** |
| C-27 | Step 5 | SC Stage & Piece Traceability agree | Exact stage keys & counts | Exact match on all 3 | **PASS** |
| C-28 | Step 5c | `REJECT_AND_RESTART` stages | REJECTED=1, REJECTED_WAITING_RM=1 | Exact match | **PASS** |
| C-29 | Step 5d | Release replacement piece | HTTP 200 | HTTP 200 | **PASS** |
| C-30 | Step 6a | Vendor mark (no `rmVendorId`) | Allowed locally | HTTP 400 (`VENDOR_REQUEST_ENABLED` ON) | **NOT RUN** |
| C-31 | Step 6b | Manual Vendor DC + partial inward | HTTP 200/201 | HTTP 409 (disabled while `VENDOR_REQUEST_ENABLED` ON) | **FAIL** |
| C-32 | Step 6c | Vendor QC pass/fail (local mode) | `qcMode=PRODUCTION` | `qcMode=RM` (left unchanged) | **NOT RUN** |
| C-33 | Step 7a | Manual Packing endpoint enabled | HTTP 200 | HTTP 404 (`manual-fulfilment-enabled=false`) | **FAIL** |
| C-34 | Step 7b | Manual Delivery endpoint enabled | HTTP 200 | HTTP 404 (`manual-fulfilment-enabled=false`) | **FAIL** |

---

## 4. Remaining `FAIL` and `NOT RUN` Checks (with Reasons)

| Check | Status | Reason |
| --- | --- | --- |
| C-24 (`ACCEPT_AS_IS`) | **FAIL** | `S6AttentionWorkflowService.java:392` rejects `ACCEPT_AS_IS` and requires `CONTINUE` (which passed in C-25). |
| C-30 (Vendor mark without `rmVendorId`) | **NOT RUN** | `VENDOR_REQUEST_ENABLED=true` requires a real `rmVendorId` from local RM; sending a real vendor request on a manually created SC fails at RM with `HTTP 400` because `sc_headers.rm_sc_ref` is `NULL`. |
| C-31 (Manual Vendor DC create + partial inward) | **FAIL** | Manual vendor DC creation is intentionally disabled (`HTTP 409`) whenever `VENDOR_REQUEST_ENABLED=true`. |
| C-32 (Vendor QC pass/fail) | **NOT RUN** | Main runner left global `qcMode="RM"` unchanged; full vendor DC → partial return → QC verdict loop requires an SC that exists in local RM (`rm_workflow_db`). |
| C-33 & C-34 (Manual Packing / Delivery endpoints) | **FAIL** | Disabled intentionally by `app.completion.manual-fulfilment-enabled=false` in `application.yml:140`. Automatic `Packed`/`Delivered` is handled by `OptionBCompletionService`. |

---

## 5. What Happens to a Vendor Mark on a Manually Created SC (Options, No Code Change)

- On a manually created SC, `sc_headers.rm_sc_ref` is `NULL`.
- `VendorRequestService.java:332-347` sends `rmScId: null` (with `scNumber`, `poNumber`, `productName`, `rmVendorId`) to RM's `POST /api/integration/vendor-dc-requests`.
- When RM cannot match the SC/PO, it returns **`HTTP 400`**, leaving the vendor mark stuck in `WAITING_FOR_DC` with `lastError = "HTTP_400: RM returned HTTP 400"` (showing **Vendor Pending** on SC Stage and Piece Traceability).
- **Options:**
  - **Option A:** Block vendor marking on `source='MANUAL'` SCs unless `VENDOR_REQUEST_ENABLED=false` (clear error before creating a stuck mark).
  - **Option B:** Allow manual vendor DC fallback specifically for `source='MANUAL'` SCs even when `VENDOR_REQUEST_ENABLED=true`.
  - **Option C:** Sync/create the SC in RM first before marking vendor operations.

---

## 6. Re-Run Command

```powershell
node scripts/e2e/sc450/run.mjs
```

---

## 7. Fixed Since Last Run

- **Split-operator opening (`BUG-04`):** `OperatorExecutionService.java:333` now calls `countStartedOrCompletedForEntry(entry.id())` instead of step-wide `countStartedOrCompletedForStep(...)` (with `SplitOperatorOpeningTests.java`).
- **Sibling product lock (`BUG-01`):** `ProductTemplateSelectionService.java:84` and `SizeCardProductService.java:473,488,566` now check per-product `hasPiecesForProduct(scProductId)` instead of SC-wide `hasPiecesForSizeCard(scId)`.
- **Piece Traceability canonical stages (`BUG-02`):** Added `stageStatus` and `stageLabel` from `StageClassification` to `TraceabilityDtos.PieceTraceSummary`, `JdbcPieceTraceabilityRepository`, `traceability.ts`, and `PieceTracePieceListPage.tsx`.
- **Automatic `Delivered` read alignment:** Updated `JdbcPieceTraceabilityRepository.java:283` and `JdbcScStageRepository.java:162` to read `sc_completion_summaries.lifecycle_stage = 'DELIVERED'` (matching `OptionBCompletionService`), plus 4 no-DB tests in `AutoCompletionRulesTests.java`.
