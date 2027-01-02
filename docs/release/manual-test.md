# Velan Production — Manual End-to-End Test Guide

> **Localhost URLs (already running for testing):**
> - Frontend: `http://localhost:5173/`
> - Backend API: `http://localhost:8080/api/v1` (profile: `local-db`, schema: `velan_dev`)
>
> **Safety Note:** Test only against `velan_dev` (local) or `staging`. Never run manual test data creation on `prod`.

---

## 0. Stage Name Reference (`SC Stage` — `/orders/sc-stage`)

Exact labels computed by `JdbcScStageRepository.java`:

| Screen Label | Internal `stage_status` | Meaning |
| --- | --- | --- |
| `Waiting RM` | `WAITING_RM` | Material not yet issued for the piece/product |
| `Design Pending` | *(draft intake)* | Draft product awaiting template / design confirmation |
| `Waiting` | `WAITING` | Ready in Waiting Queue (unassigned, unrouted) |
| `Assigned` | `ASSIGNED` | Assigned to an operator (`is_released = FALSE`) — **not yet visible to operator** |
| `Scheduled` | `SCHEDULED` | Released (`is_released = TRUE`) for a **future** date (`priority_date > today IST`) |
| `Today` | `TODAY` | Released (`is_released = TRUE`) for **today or earlier** (`priority_date <= today IST`) |
| `In Progress` | `IN_PROGRESS` | Operator opened / started the step |
| `QC Pending` | `QC_PENDING` | Operator submitted; waiting for QC claim |
| `QC In Progress` | `QC_IN_PROGRESS` | QC claimed and inspecting |
| `QC Failed` | `QC_FAILED` | Failed QC / on hold (not in active RM rework) |
| `Vendor Pending` | `VENDOR_PENDING` | Marked for vendor (no open DC yet), **or** RM-mode open rework without open DC |
| `At Vendor` | `AT_VENDOR` | Vendor DC created (`AT_VENDOR` / `PARTIALLY_RETURNED`), **or** RM-mode open rework with open DC |
| `Vendor QC Pending` | `VENDOR_QC_PENDING` | Returned from vendor; awaiting Vendor QC verdict |
| `Vendor QC In Progress` | `VENDOR_QC_IN_PROGRESS` | Vendor QC claimed and inspecting |
| `Rejected – Waiting RM` | `REJECTED_WAITING_RM` | Piece rejected and awaiting replacement release |
| `Rejected` | `REJECTED` | Piece permanently rejected or scrapped |
| `Completed` | `COMPLETED` | All steps finished, not yet packed |
| `Packed` | `PACKED` | Product `packed_at` recorded |
| `Delivered` | `DELIVERED` | All products in SC marked `DELIVERED` |
| `Cancelled` | `CANCELLED` | Piece cancelled |

---

## 1. Release Work Flow (Two-Step Assignment — `V100`)

**Precondition:** An active Size Card with at least **qty 4** in `Waiting` (e.g., `SC-TEST-01`, Product A, Step 1 In-House).

| # | Login Role | Menu / Action (Click-by-Click) | Expected Stage (`SC Stage`) | Expected Qty |
| --- | --- | --- | --- | --- |
| 1.1 | **PM** | Go to **Waiting Queue & Scheduling** (`/execution/waiting-queue`) → select Product A Step 1 → assign **2 pcs** to Operator 1 (In-House) → save. | `Assigned` (unreleased), `Waiting` | `Assigned`: **2**, `Waiting`: **2** |
| 1.2 | **OPERATOR** (Op 1) | Go to **My Work** (`/execution/my-work`) and **Job Board** (`/execution/job-board`). | *(Not shown to operator yet)* | Op 1 sees **0** pcs |
| 1.3 | **ADMIN** (or PM **with** `WORK_RELEASE`) | Go to **Assign Work** (`/planning/priorities`) → open **Unreleased** tab → verify the **2 pcs** for Op 1 appear with age/count badge. | `Assigned` | Unreleased badge: **2** |
| 1.4 | **ADMIN** (`WORK_RELEASE`) | Select **1 pc** → set date to **tomorrow (IST)** → click **Release**. | `Scheduled` (future), `Assigned`, `Waiting` | `Scheduled`: **1**, `Assigned`: **1**, `Waiting`: **2** |
| 1.5 | **ADMIN** (`WORK_RELEASE`) | Select the remaining **1 pc** → set date to **today (IST)** → click **Release**. | `Today`, `Scheduled`, `Waiting` | `Today`: **1**, `Scheduled`: **1**, `Waiting`: **2** |
| 1.6 | **OPERATOR** (Op 1) | Refresh **My Work** (`/execution/my-work`). | `Today` | Op 1 sees **1** pc (today's released job) |
| 1.7 | **ADMIN** (`WORK_RELEASE`) | In **Assign Work**, **Pull Back** the future `Scheduled` **1 pc** back to unreleased. | `Assigned`, `Today`, `Waiting` | `Assigned`: **1**, `Today`: **1**, `Waiting`: **2** |
| 1.8 | **OPERATOR** (Op 1) | Click **Open / Start** on the **1 pc** in **My Work** → enter reading → **Save Draft**. | `In Progress`, `Assigned`, `Waiting` | `In Progress`: **1**, `Assigned`: **1**, `Waiting`: **2** |
| 1.9 | **ADMIN** (`WORK_RELEASE`) | Attempt to **Pull Back** the started **1 pc** → verify it is **blocked** (`HTTP 409`). | `In Progress` (unchanged) | `In Progress`: **1** |
| 1.10 | **OPERATOR** (Op 1) | Click **Submit** on the **1 pc**. | `QC Pending`, `Assigned`, `Waiting` | `QC Pending`: **1**, `Assigned`: **1**, `Waiting`: **2** |

---

## 2. Stage Names Verification (`/orders/sc-stage` & `/orders/traceability`)

| # | Login Role | Menu / Action | Expected Result |
| --- | --- | --- | --- |
| 2.1 | **PM** | Open **SC Stage** (`/orders/sc-stage`) → filter by SC number. | Each stage group renders as a separate row whose `QTY` column sums to the product's active piece count (plus any `Rejected` rows). |
| 2.2 | **PM** | Click KPI cards: **At QC** and **Draft / Material**. | **At QC** shows `QC Pending` + `QC In Progress`. **Draft / Material** shows `Waiting RM` + `Design Pending`. |
| 2.3 | **PM** | Expand a product row → click **View Trace →** (`/orders/traceability`). | Piece Traceability opens with matching piece serials, current step, and step statuses. |

---

## 3. Vendor Flow — `VENDOR_REQUEST_ENABLED = ON`

**Precondition:** `VENDOR_REQUEST_ENABLED=true`, `VENDOR_RETURN_QC_ENABLED=true`, `VENDOR_DC_V2_ENABLED=true`, RM-origin Size Card synced via **RM Intake & Attention** (`/orders/rm-intake`), vendor-eligible step with **qty 4** in `Waiting`.

| # | Login Role | Menu / Action | Expected Stage (`SC Stage`) | Expected Qty |
| --- | --- | --- | --- | --- |
| 3.1 | **PM** | Try marking a vendor step on a **MANUAL** Size Card in **Waiting Queue & Scheduling**. | **Blocked** (`HTTP 422` — must route in-house or create SC in RM). | `Waiting`: unchanged |
| 3.2 | **PM** | Try manual DC creation via `POST /api/v1/vendor-dcs` (or disabled button in **Vendor DCs & Attention**). | **Blocked** (`HTTP 409` — manual DC creation disabled while `VENDOR_REQUEST_ENABLED=true`). | Unchanged |
| 3.3 | **PM** | On the **RM-origin** SC in **Waiting Queue & Scheduling**, mark **4 pcs** as **VENDOR** (select vendor & operation). | `Vendor Pending` | `Vendor Pending`: **4** |
| 3.4 | **PM** | Open **RM Vendor DCs** (`/vendor/rm-dcs`) → verify pending vendor request is dispatched to RM. | `Vendor Pending` | `Vendor Pending`: **4** |
| 3.5 | **RM User** *(in RM app)* | Create Type-1 DC in RM linking all **4 pcs** to the Production vendor request → after Production polls/refreshes **RM Vendor DCs**. | `At Vendor` | `At Vendor`: **4** |
| 3.6 | **RM User** *(in RM app)* | Receive **partial return** (**2 pcs**) in RM → refresh in Production. | `At Vendor` (remaining 2) / `Vendor QC Pending` (returned 2) | `At Vendor`: **2**, `Vendor QC Pending`: **2** (or `At Vendor`: **4** if awaiting inward receipt/QC gate) |
| 3.7 | **RM User** *(in RM app)* | Receive remaining **2 pcs** (full return) → refresh in Production. | `Vendor QC Pending` | `Vendor QC Pending`: **4** |

---

## 4. Vendor Flow — `VENDOR_REQUEST_ENABLED = OFF`

**Precondition:** Backend restarted with `VENDOR_REQUEST_ENABLED=false`, `VENDOR_RETURN_QC_ENABLED=true`. Test on a **MANUAL** SC with **qty 2** at a vendor step in `Waiting`.

| # | Login Role | Menu / Action | Expected Stage (`SC Stage`) | Expected Qty |
| --- | --- | --- | --- | --- |
| 4.1 | **PM** | Go to **Waiting Queue & Scheduling** → mark **2 pcs** as **VENDOR**. | `Vendor Pending` | `Vendor Pending`: **2** |
| 4.2 | **PM** | Go to **Vendor DCs & Attention** (`/vendor/dc-tracking`) → create a manual DC for those **2 pcs**. | `At Vendor` | `At Vendor`: **2** |
| 4.3 | **PM** | Return **2 pcs** via **Vendor Returns** (`/vendor/returns`) (see Section 8 below). | `Vendor QC Pending` | `Vendor QC Pending`: **2** |
| 4.4 | **QC** | Go to **QC Queue** (`/quality/qc-queue`) → claim → inspect → **Pass 2 pcs**. | Next step `Waiting` (or `Completed` if last step) | Next step: **2** |

---

## 5. Rework Flow (In-House & RM-Mode Vendor)

### 5A. In-House QC Fail → Attention → Rework
| # | Login Role | Menu / Action | Expected Stage (`SC Stage`) | Expected Qty |
| --- | --- | --- | --- | --- |
| 5.1 | **QC** | Open **QC Queue** (`/quality/qc-queue`) → claim **2 pcs** → **Pass 1 pc**, **Fail 1 pc** with reason. | Next step `Waiting`, `QC Failed` | Next step `Waiting`: **1**, `QC Failed`: **1** |
| 5.2 | **PM** | Open **Attention** (`/quality/attention`) → choose **Return / Rework** (or **Extra Process**) on the failed **1 pc**. | Re-queued `Waiting` | `Waiting`: **1** (rework/extra step) |
| 5.3 | **PM** | *(Alternative disposition)* Open **Attention** → choose **Reject & Restart** on a failed **1 pc**. | `Rejected – Waiting RM` (and `Rejected`) | `Rejected – Waiting RM`: **1**, `Rejected`: **1** |
| 5.4 | **PM** | Open **RM for Rejection** (`/quality/rm-for-rejection`) → confirm RM issued → release replacement piece. | `Waiting` (new `*-R1` replacement piece) | `Waiting`: **1** (`*-R1`), `Rejected`: **1** |

### 5B. RM-Mode Vendor Rework (`0912417` Classification Check)
| # | Login Role | Menu / Action | Expected Stage (`SC Stage`) | Expected Qty |
| --- | --- | --- | --- | --- |
| 5.5 | **QC / RM** | On an RM-mode vendor step, record **Fail / Rework** for **1 pc** (no rework DC created yet). | `Vendor Pending` *(NOT `QC Failed`)* | `Vendor Pending`: **1** |
| 5.6 | **RM User** *(in RM app)* | Dispatch rework DC for that **1 pc** → refresh in Production **RM Vendor DCs**. | `At Vendor` | `At Vendor`: **1** |
| 5.7 | **RM / QC** | Return rework DC → pass rework QC verdict. | Next step `Waiting` | Next step `Waiting`: **1** |

---

## 6. Closed Without Rework (Mark Okay / Admin Closure)

| # | Login Role | Menu / Action | Expected Stage (`SC Stage`) | Expected Qty |
| --- | --- | --- | --- | --- |
| 6.1 | **PM / ADMIN** | On a vendor DC line with an open rework item, verify **Mark Okay** alone does **NOT** prematurely move/close the Production line (`b30cd00` / `0912417` check). | Stays `Vendor Pending` / `At Vendor` | Unchanged until closed cleanly |
| 6.2 | **ADMIN** | Perform **Close Without Rework** (Admin closure with mandatory reason) on the line/rework item. | Line evaluates `dcLineClosed` and settles cleanly (no dangling rework) | Pending rework: **0** |
| 6.3 | **PM** | Check **SC Stage** and **Piece Traceability**. | Piece progresses cleanly without orphaned `QC Failed` / `At Vendor` rows | Totals reconcile with SC qty |

---

## 7. Packed and Delivered Completion Flow

**Precondition:** SC with 2 products (e.g., Product A qty **2**, Product B qty **2**), all steps completed for Product A while Product B is still active.

| # | Login Role | Menu / Action | Expected Stage (`SC Stage`) | Expected Qty |
| --- | --- | --- | --- | --- |
| 7.1 | **QC** | Pass the **final operation** for both pieces of Product A. | Product A: `Packed` (once packed) / `Completed`; Product B: `Waiting` | Product A: **2** `Packed` (or `Completed`), Product B: **2** `Waiting` |
| 7.2 | **QC** | Verify SC is **NOT** `Delivered` yet while Product B is still in progress. | Product B still active | `Delivered`: **0** |
| 7.3 | **QC** | Pass the **final operation** for both pieces of Product B (and confirm no pending replacements). | Product A & Product B: `Delivered` | Product A: **2** `Delivered`, Product B: **2** `Delivered` |
| 7.4 | **PM** | Check **Piece Traceability** (`/orders/traceability`) for the SC. | All active pieces `COMPLETED` / `Delivered` (any rejected piece remains `REJECTED` alongside its `*-R1` `DELIVERED` replacement). | Active delivered qty = SC order qty |

---

## 8. Vendor Returns Inward (`/vendor/returns` — `V101`)

| # | Login Role | Menu / Action | Expected Result |
| --- | --- | --- | --- |
| 8.1 | **PM** (or **QC**) | Open **Vendor Returns** (`/vendor/returns`) → locate an `AT_VENDOR` DC line. | Shows pieces currently at vendor and open qty. |
| 8.2 | **PM** | Click **Record Inward Receipt** → enter **Vendor Challan Number**, **Received Date**, **Carrier / Gate Ref**, **Receipt Condition** (`GOOD`, `DAMAGED`, or `INCOMPLETE`), and optional **Remarks**. | Validation blocks empty challan number or `piece_count <= 0`. |
| 8.3 | **PM** | Override **1 piece** condition to `DAMAGED` with per-piece remark → submit inward receipt for **2 pcs**. | Receipt saves to `vendor_return_inward_receipts` + `vendor_return_inward_receipt_items`; `piece_count = 2`. |
| 8.4 | **PM** | Refresh `/vendor/returns` and open the DC receipt history. | Challan number, date, condition badge, received-by **user name** (`u.name`, fix `2126769`), and per-piece condition override display accurately. |
| 8.5 | **QC** | Verify returned pieces move to `Vendor QC Pending` in **SC Stage** and appear in **QC Queue**. | `Vendor QC Pending`: **2** |

---

## 9. Reconciliation (`/reconciliation` — `V102`)

| # | Login Role | Menu / Action | Expected Result |
| --- | --- | --- | --- |
| 9.1 | **MANAGEMENT** | Open **Reconciliation** (`/reconciliation`). | Page loads read-only (`RECONCILIATION_VIEW` seeded by `V102`). Acknowledge / resolve actions are **disabled/hidden** for `MANAGEMENT`. |
| 9.2 | **PM** (or **ADMIN**) | Open **Reconciliation** (`/reconciliation`) → click **Run / View Mismatches**. | Mismatch list loads without SQL errors (verifies `2126769` `u.name` fix and `0912417` `:runIdORDER` fix). |
| 9.3 | **PM** | Select a mismatch row → click **Acknowledge** → choose a **Resolution Category** (`FIXED_AT_SOURCE`, `FALSE_POSITIVE`, `ACCEPTED_VARIANCE`, or `UNDER_INVESTIGATION`) → enter optional **Linked Reference ID** and remarks → save. | Saves with HTTP `200`; badge displays chosen category and linked reference ID. |
| 9.4 | **PM** | Refresh page. | Acknowledgement persists with actor **user name** (`u.name`), timestamp (IST), category, and linked reference ID. |
