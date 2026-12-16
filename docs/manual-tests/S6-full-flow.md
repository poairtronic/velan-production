# Stage 1 -> Stage 7 Full Flow Manual Test Walkthrough

This document provides a click-by-click walkthrough of the complete production lifecycle across all roles (**ADMIN**, **DESIGNER**, **PM**, **OPERATOR**, **QC**, **MANAGEMENT**).

---

## Stage 1: Master Setup & Users (`ADMIN`)
1. Log in as **ADMIN**.
2. Verify **Sections**, **Operations** (IN_HOUSE, VENDOR, QC), **Machines**, **Vendors**, **Units**, and **Parameters** exist.
3. Verify test users exist for `PM`, `DESIGNER`, `OPERATOR`, `QC`, and `MANAGEMENT`.

## Stage 2: PO & Size Card Creation (`PM`)
1. Log in as **PM**.
2. Go to **Purchase Orders** (`/orders/purchase-orders`) -> Click **Create PO & SC** (`/orders/purchase-orders/edit`).
3. Enter PO details, add Size Card + Products + Quantities, and **Save**.
4. **Expected**: PO and Size Card are created in `DRAFT` status.

## Stage 3: Design Inputs & Start Production (`DESIGNER` -> `PM`)
1. Log in as **DESIGNER**.
2. Open **Size Cards** (`/orders/size-cards`) -> Select the SC -> Upload **Design Drawing** and set **Dynamic Tolerance Limits** (min/max/target).
3. Log in as **PM**.
4. Open the SC -> Release **Material Gate** -> Click **Start Production**.
5. **Expected**: Pieces are generated in `IN_PRODUCTION` and the first operation of each piece transitions to `WAITING` in the Waiting Hall.

## Stage 4: Waiting Hall, Routing & Vendor (`PM`)
1. Stay logged in as **PM**.
2. Go to **Waiting Queue & Scheduling** (`/execution/waiting-queue`).
3. Verify the waiting operations appear.
4. *(Optional)* Go to `/execution/route-decision` to route a piece operation to `VENDOR`, then create a Vendor DC at `/vendor/dc-tracking` (quantity blocked if > available pieces).
5. On `/execution/waiting-queue`, select `IN_HOUSE` rows, choose **Operator** + **Machine**, and click **Schedule**.
6. **Expected**: Operations move `WAITING -> READY`, disappear from Waiting Hall, and appear in **Daily Priorities** (`/planning/priorities`) for today's IST date.

## Stage 5: Operator Execution (`OPERATOR`)
1. Log in as **OPERATOR**.
2. Go to **My Work** (`/execution/my-work`).
3. **Expected**: Only jobs scheduled to this operator appear (no start/stop buttons).
4. Click **Open Job** (`/execution/my-work/operation?entryId=...`).
5. Enter static checks (mismatch warns only, never blocks) and dynamic measurements.
6. Click **Save Draft**, then **Submit to QC**.
7. **Expected**: Values become immutable and operations move to `QC_PENDING`.

## Stage 6A: QC Pass (`QC`)
1. Log in as **QC**.
2. Go to **QC Queue** (`/quality/qc-queue`) -> Click **Inspect (Blind)** (`/quality/qc-queue/operation?...`).
3. **Expected**: Operator numbers are **hidden** (blind QC).
4. Enter in-range dynamic measurements -> Click **Save Draft** -> **Submit QC**.
5. **Expected**: Piece operation passes (`PASSED`) and the next operation transitions to `WAITING` in the Waiting Hall.

## Stage 6B: QC Fail, Dispositions & Replacement (`QC` -> `PM`)
1. As **QC**, enter an **out-of-range** dynamic measurement and **Submit QC**.
2. **Expected**: Piece is quarantined (`ON_HOLD_QC_FAILED`), `qc_exceptions` (`OPEN`) is created, and **PM** receives an in-app notification.
3. Log in as **PM** -> Go to **Exceptions & NCR** (`/quality/exceptions`).
4. Test each disposition (with reason >= 10 chars):
   - **Accept As-Is (`CONTINUE`)**: Piece returns to `IN_PRODUCTION`; ECR is **not** sent.
   - **Extra Rework (`EXTRA_PROCESS`)**: Inserts extra step in `READY` / Waiting Hall; ECR enqueued.
   - **Send Back (`RETURN`)**: Rewinds to earlier step; ECR enqueued.
   - **Scrap & Replace (`REJECT_AND_RESTART`)**: Old piece marked `REJECTED`; replacement piece created in `AWAITING_REPLACEMENT_RELEASE`; ECR enqueued.
5. In **Awaiting Replacement Release**, click **Release Replacement** (PM only).
6. **Expected**: Replacement piece moves to `IN_PRODUCTION` and its first operation is readied.

## Stage 7: Automatic Completion & Timeline (`PM` / `MANAGEMENT`)
1. Complete all remaining operations on all pieces of the SC.
2. Go to **Size Card Timeline** (`/orders/size-cards/timeline?scId=...`).
3. **Expected**: Pieces are `COMPLETED`, products are `PACKED`, and the SC lifecycle stage automatically becomes `DELIVERED` (C-1 manual Packing/Dispatch/Delivery/Final QC remain OFF).
