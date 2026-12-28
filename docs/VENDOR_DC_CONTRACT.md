# Vendor DC Integration Contract (V2 / V3 / V4)

> **Status:** Active contract for `VENDOR_DC_V2_ENABLED=true`.
> When `VENDOR_DC_V2_ENABLED=false` (default), Production omits all new fields (`qcMode`, `reworkRef`, `parentReworkRef`, `isFinal`) and behaves identically to V1/D2/D3.
> All new fields in RM responses are **optional**; when omitted, Production falls back cleanly as documented below.

---

## 1. Authentication & Feature Gate

- All integration endpoints require the `x-integration-key` header (plus optional `X-Correlation-Id`).
- `VENDOR_DC_V2_ENABLED` is an **environment variable only** on Production (no database column).
- `qcMode` **overrides** legacy `verificationMode`. Legacy `SINGLE` / `DUAL` values are sent only for backwards compatibility with RM until RM supports `qcMode` natively.

---

## 2. QC Modes (`qcMode`)

| `qcMode` | Legacy `verificationMode` sent | Who performs QC | Production behavior | Original DC close rule |
| --- | --- | --- | --- | --- |
| `RM` | `SINGLE` | RM only | Applies RM's returned & QC deltas. Mixed pass+reject delta waits for Admin serial selection. | Closed when `returned` and `settled_rm_passed + settled_rm_rejected >= effectiveQty` (and no anomaly). |
| `PRODUCTION` | `DUAL` | Production only | RM handles return only. Production submits final QC; passed pieces move on immediately even while line stays open for failed qty; failed qty creates a rework cycle and sends verdict + `reworkRef` to RM. | Pass closes passed qty. Fail keeps DC open until RM raises the rework DC (`rework_dc_number` / `dcLineClosed: true`), then failed qty closes on the original DC. |
| `BOTH` | `DUAL` | Production final; RM record-only | Production's verdict is **final** immediately (never waits for RM, never blocks on mismatch). Passed pieces move on immediately even while line stays open for failed qty. RM's entry comes **only** from `rmVerdictRecord` (shown for audit; non-blocking *"Differs from RM"* badge if counts differ). | Same as `PRODUCTION`. |

Legacy requests created before V2 keep their saved `SINGLE` / `DUAL` value and original rules untouched.

---

## 3. Endpoints

### 3.1 `POST /api/integration/vendor-dc-requests`
Creates (idempotently by `requestId`) a pending vendor DC request in RM.

- Existing request fields:
  - `requestId` (UUID, required, idempotency key)
  - `vendorId` (string UUID, required)
  - `rmScId` (string UUID | null, optional)
  - `scNumber` (string, required)
  - `poNumber` (string | null, optional)
  - `productName` (string, required)
  - `operationName` (string, required)
  - `quantity` (number, required)
  - `verificationMode` (`"SINGLE"` | `"DUAL"`, required — compatibility only)
  - `notes` (string | null, optional)
- **New optional V2 field** (sent **only** when `VENDOR_DC_V2_ENABLED=true`):
  - `qcMode`: `"RM"` | `"PRODUCTION"` | `"BOTH"`
    - Mapping sent by Production: `RM → verificationMode: "SINGLE"`, `PRODUCTION → verificationMode: "DUAL"`, `BOTH → verificationMode: "DUAL"`.
    - If RM does not yet read `qcMode`, RM continues using `verificationMode`.

### 3.2 `GET /api/integration/vendor-dc-requests/{requestId}`
Polled by Production roughly every 60 seconds per `requestId`. One RM DC may cover multiple requests; each request MUST return its own line quantities and rework cycles independently.

- Existing response fields:
  - `requestId`, `status` (`PENDING` | `DC_RAISED` | `CANCELLED`), `verificationMode`, `vendorId`, `vendorName`, `rmScId`, `scNumber`, `poNumber`, `productName`, `operationName`, `quantity`, `notes`, `dcId`, `dcNumber`, `dcItemId`, `dcStatus`, `createdAt`, `dcRaisedAt`, `cancelledAt`, `totalReturnedQty`, `qcPendingQty`, `qcPassedQty`, `qcRejectedQty`, `actualReceivedQty`.
- **New optional V2 / V4 response fields:**
  - `qcMode`: `"RM"` | `"PRODUCTION"` | `"BOTH"` | null
  - `dcLineClosed`: `boolean` | null
  - `rmVerdictRecord`: object | null *(used exclusively for `BOTH` record-only display & audit)*
    ```json
    {
      "passedQty": 8,
      "rejectedQty": 2,
      "remarks": "RM noted surface scratch",
      "recordedAt": "2026-12-28T10:00:00Z"
    }
    ```
  - `reworkCycles`: array | null
    ```json
    [
      {
        "reworkRef": "c3f1c7d4-...",
        "parentReworkRef": null,
        "rmReworkItemId": "9a18e2b0-...",
        "status": "PENDING_ACK | MARKED_OKAY | RE_DISPATCHED | PARTIALLY_RETURNED | RETURNED | QC_PENDING | PASSED | FAILED_REWORK | CLOSED",
        "quantity": 2,
        "reworkDcId": "uuid | null",
        "reworkDcNumber": "SDC/2627/0099 | null",
        "reworkVendorId": "uuid | null",
        "reworkVendorName": "Vendor Name | null",
        "dispatchedAt": "iso | null",
        "totalReturnedQty": 0,
        "qcPendingQty": 0,
        "qcPassedQty": 0,
        "qcRejectedQty": 0
      }
    ]
    ```

### 3.3 `POST /api/integration/vendor-dc-requests/{requestId}/qc-verdict`
Activated for V2 `PRODUCTION` and `BOTH` modes only (legacy `SINGLE` / `DUAL` never call this endpoint).

- Request body:
  - `verdictId` (UUID, required, idempotency key)
  - `passedQty` (int ≥ 0, required)
  - `rejectedQty` (int ≥ 0, required)
  - `remarks` (string | null, optional)
  - **New optional V2 / V4 fields** (sent **only** when `VENDOR_DC_V2_ENABLED=true`):
    - `qcMode`: `"PRODUCTION"` | `"BOTH"`
    - `isFinal`: `true`
    - `reworkRef`: UUID *(sent **only** when `rejectedQty > 0`; opaque hidden reference stored by RM on the rework queue item and rework DC — never required on physical DC printouts)*
    - `parentReworkRef`: UUID *(sent **only** on repeat rework cycles, referencing the previous cycle's `reworkRef`)*
- Expected RM behavior:
  - Idempotent on `verdictId`.
  - Pass qty closes that qty on the original DC line.
  - Fail qty keeps the original DC open and creates an item in RM's existing rework queue carrying the hidden `reworkRef` (and optional `parentReworkRef`).
  - Once RM raises the rework DC for that rework item, RM closes the failed qty on the original DC line and reports `reworkDcId` / `reworkDcNumber` in `reworkCycles[]`.
  - On `409 CONFLICT`, Production stops retrying and surfaces the conflict to Admin.

### 3.4 `POST /api/integration/vendor-dc-requests/{requestId}/cancel`
Unchanged.

---

## 4. Hidden Rework Reference (`reworkRef`) Rules

- **In `PRODUCTION` and `BOTH` modes:** Production generates a UUID `reworkRef` when creating each `vendor_rework_cycles` row and sends it to RM in `POST .../qc-verdict`. RM stores it opaquely and echoes it back in `reworkCycles[]`.
- **In `RM` mode:** RM creates the `reworkRef` itself. Every element of `reworkCycles[]` **must** carry a non-empty `reworkRef`. Production saves it on first sight (`INSERT` into `vendor_rework_cycles` keyed by unique `rework_ref`). Items missing `reworkRef` are ignored with a warning log so polling never fails.
- **Repeat rework:** Each subsequent rework round creates a new `vendor_rework_cycles` row with a new unique `reworkRef`, `parentReworkRef` pointing to the previous cycle, and `cycle_no = parent.cycle_no + 1`.
- **Print layout:** `reworkRef` is a hidden integration key and is never required on vendor DC printouts.

---

## 5. Partial Quantity Rules (V3)

- Production manages all piece serial numbers; RM never needs piece numbers.
- Passed pieces move on **immediately** to the next operation / Waiting Hall, even while the DC line remains open for unreturned or failed qty.
- Only failed qty enters rework (`vendor_rework_cycles`).
- When RM reports a **quantity-only** mixed pass+reject delta in `RM` mode, Production holds that batch for Admin serial selection (same as `SINGLE`).

---

## 6. Behavior When Fields Are Missing

| Missing field | Production behavior |
| --- | --- |
| `qcMode` (response) | Uses saved `vendor_marks.verification_mode` (`SINGLE` / `DUAL` / `RM` / `PRODUCTION` / `BOTH`). |
| `rmVerdictRecord` (in `BOTH`) | Shows **no RM record**. Does **not** fall back to `qcPassedQty` / `qcRejectedQty`. |
| `reworkCycles` | Leaves existing rework cycles unchanged; polling continues as today. |
| `reworkCycles[i].reworkRef` | Skips that entry with a warning log; does not fail the poll. |
| `dcLineClosed` | Production computes closure from `returnedQty`, settled pass/fail qty, and whether every failed rework cycle has a `reworkDcNumber`. |
| Return / QC qty fields | Same as today (no pieces moved). |
