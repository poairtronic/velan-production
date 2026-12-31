# Vendor DC Integration Contract — Baseline S0 (PRODUCTION / RM)

> **Status:** Agreed S0 baseline contract (30 December 2026) aligned with `VENDOR_REQUIREMENTS.md` and owner decisions Q1–Q8.
> **Scope:** Velan Production ↔ RM (`rm-workflow-system`).
> **Legacy compatibility:** New requests use `VENDOR_DC_V2_ENABLED=true` and the canonical shapes below. RM keeps accepting legacy shapes during transition, and existing pre-S0 `SINGLE` / `DUAL` / `BOTH` rows remain read-only. **No new `BOTH` requests are allowed.**

---

## 1. Authentication, Headers & Feature Flags

- All integration endpoints require `x-integration-key` (plus optional `X-Correlation-Id`).
- `VENDOR_DC_V2_ENABLED` is an environment variable on Production (no DB column). When `false`, Production must not silently leave QC verdict outbox events pending (tracked under S1 / M4).
- `qcMode` is authoritative and overrides legacy `verificationMode`.
- `reworkRef` and `parentReworkRef` are opaque hidden integration UUIDs; never required on physical DC printouts.
- DC printouts show **one line per product with total quantity — no piece numbers, no `HM`/`LM` suffix**.

---

## 2. QC Modes (`qcMode`)

Only **two** QC modes are allowed for new requests. Each request permanently keeps the `qcMode` it was created with (changing the Admin switch affects new requests only).

| `qcMode` | Admin Switch | Legacy `verificationMode` (read-only compat) | Who performs QC | Production behavior | RM behavior |
| --- | --- | --- | --- | --- | --- |
| `PRODUCTION` | ON | `DUAL` | Production only | RM records inward; pieces enter Production QC. Passed pieces move on immediately. Failed pieces are held in Attention until PM/Admin chooses one of the 4 options. | Shows *"do the QC in Production"*; blocks RM QC on that line (including inside mixed DCs). Waits for Production `POST .../qc-verdict`. |
| `RM` | OFF | `SINGLE` | RM only | Polls RM inward, QC counts, rework cycles, and `CLOSED_NO_REWORK`. Mixed pass+reject delta waits for Admin serial selection. Rejected pieces remain visible with serials in Production (RM Rework view). `CLOSED_NO_REWORK` surfaces in Production Attention. | Performs QC and owns RM Rework tab. Creates `reworkRef` for each RM-origin rework cycle (quantity `1` per cycle). Never expects Production `POST .../qc-verdict`. |

- **`BOTH` is removed for new requests.** Legacy `BOTH` / `SINGLE` / `DUAL` rows already in storage remain readable only; RM and Production must reject `BOTH` on new creates/verdicts.

---

## 3. Endpoints

### 3.1 `POST /api/integration/vendor-dc-requests`
Creates a pending vendor DC request in RM (idempotent by `requestId`).

**Canonical request body (new requests):**
- `requestId` (UUID, required, idempotency key)
- `vendorId` (string UUID, required)
- `rmScId` (string UUID | null, optional)
- `scNumber` (string, required)
- `poNumber` (string | null, optional)
- `productName` (string, required — exact product name including `hm`/`lm` when applicable)
- `operationName` (string, required)
- `quantity` (decimal number, required — **never floored**)
- `qcMode` (`"PRODUCTION"` | `"RM"`, required for new requests; **`"BOTH"` rejected**)
- `setHalf` (`"HM"` | `"LM"` | null, optional — identifies gauge half when applicable)
- `notes` (string | null, optional)
- `verificationMode` (`"SINGLE"` | `"DUAL"`, **legacy compatibility only** — RM prefers `qcMode`)

### 3.2 `GET /api/integration/vendor-dc-requests/{requestId}`
Polled by Production roughly every 60 seconds per `requestId`. One RM DC may cover multiple requests; each request MUST return its own quantities, DC lines, Admin Closure fields, and rework cycles independently.

**Response fields:**
- Top-level existing fields: `requestId`, `status` (`PENDING` | `DC_RAISED` | `CANCELLED`), `verificationMode` (legacy), `qcMode` (`"PRODUCTION"` | `"RM"` | legacy read-only), `vendorId`, `vendorName`, `rmScId`, `scNumber`, `poNumber`, `productName`, `operationName`, `quantity`, `pendingQty`, `notes`, `dcId`, `dcNumber`, `dcItemId`, `dcStatus`, `createdAt`, `dcRaisedAt`, `cancelledAt`, `totalReturnedQty`, `qcPendingQty`, `qcPassedQty`, `qcRejectedQty`, `actualReceivedQty`, `dcLineClosed` (boolean | null), `rmVerdictRecord` (legacy read-only for pre-S0 `BOTH` rows only).
- **`dcLines[]`** (one entry per linked RM DC line / `dcItemId`):
  ```json
  [
    {
      "dcId": "uuid",
      "dcNumber": "SDC/2627/0042",
      "dcItemId": "uuid",
      "vendorId": "uuid",
      "vendorName": "Vendor Name",
      "setHalf": "HM | LM | null",
      "quantity": 6,
      "dcStatus": "OPEN | PARTIALLY_RETURNED | DISPATCHED | CLOSED",
      "returnedQty": 6,
      "actualReceivedQty": 6,
      "qcPendingQty": 0,
      "qcPassedQty": 5,
      "qcRejectedQty": 1,
      "dcLineClosed": false,
      "adminClosed": false,
      "adminClosedQty": null,
      "adminClosedAt": null,
      "adminClosedBy": null,
      "adminCloseReason": null
    }
  ]
  ```
- **`reworkCycles[]`** (always **quantity `1` per cycle**; repeats chain via `parentReworkRef`):
  ```json
  [
    {
      "reworkRef": "c3f1c7d4-...",
      "parentReworkRef": null,
      "rmReworkItemId": "9a18e2b0-...",
      "status": "PENDING_ACK | MARKED_OKAY | RE_DISPATCHED | CLOSED_NO_REWORK | QC_PENDING | PASSED | FAILED_REWORK | PARTIALLY_RETURNED",
      "quantity": 1,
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
Used **only** for `qcMode: "PRODUCTION"` requests (never for `RM` or legacy `SINGLE`/`DUAL`).

**Canonical request body (new calls):**
- `verdictId` (UUID, required, idempotency key)
- `dcItemId` (string UUID, **required**)
- `qcMode` (`"PRODUCTION"`, **required**; `"BOTH"` rejected)
- `action` (`"PASS"` | `"REWORK"` | `"CLOSE_NO_REWORK"`, **required**)
- `quantity` (int ≥ 1, **required**; **must be `1`** when `action = "REWORK"`)
- `reworkRef` (UUID, **required when `action = "REWORK"`**; omitted otherwise)
- `parentReworkRef` (UUID | null, sent on repeat rework cycles referencing the prior cycle's `reworkRef`)
- `rmVendorId` (string UUID | null, **optional** — suggested vendor for `REWORK`)
- `remarks` (string | null, optional — mandatory in Production UI for `Accept as is` / `CONTINUE` and QC fail reasons)
- `isFinal` (`true`, optional compatibility flag)
- `passedQty`, `rejectedQty` (int ≥ 0, **legacy compatibility fields** — RM keeps accepting legacy payloads that omit `action` / `dcItemId`)

**Idempotency & conflict rule (`verdictId`):**
- Reusing a `verdictId` with **identical** normalized fields → **`200 OK`** (idempotent replay, no duplicate side effects).
- Reusing a `verdictId` with **any differing field** (`requestId`, `dcItemId`, `qcMode`, `action`, `quantity`, `reworkRef`, `parentReworkRef`, `rmVendorId`, `remarks`, `passedQty`, `rejectedQty`) → **`409 Conflict`** with error code **`VERDICT_PAYLOAD_MISMATCH`**.
- On any `409 Conflict`, Production stops retrying and surfaces the conflict to Admin.

**Expected response (`200 OK`):**
```json
{
  "verdictId": "uuid",
  "requestId": "uuid",
  "dcItemId": "uuid",
  "qcPassedQty": 5,
  "qcRejectedQty": 1,
  "qcPendingQty": 0,
  "dcStatus": "OPEN",
  "dcLineClosed": false
}
```
*(Production verifies that `qcPendingQty` drops after a `PASS` verdict.)*

**Action semantics:**
- **`PASS`:** Sent immediately on Production QC pass, or when PM picks *Accept as is* (`CONTINUE`). RM closes QC for that quantity on `dcItemId`.
- **`REWORK`:** Sent only when PM routes selected failed piece(s) to a vendor (*Extra operation* or *Return* → vendor). Always `quantity: 1` per cycle with a unique `reworkRef` (and `parentReworkRef` on repeats). Same vendor uses the same DC number; new vendor raises a new DC number (and reports `reworkVendorId` / `reworkVendorName`).
- **`CLOSE_NO_REWORK`:** Sent when PM chooses *Reject and remake* (`REJECT_AND_RESTART`) or routes *Extra operation* / *Return* in-house. RM closes vendor tracking for that quantity with no rework DC.

### 3.4 `POST /api/integration/vendor-dc-requests/{requestId}/link-dc-item`
**Retained** (not removed). Used for manual linking when auto-linking did not attach a DC line.

- Request body: `{ "dcItemId": "uuid" }`.
- Response: updated `VendorDcRequestRemoteResponse` shape (Section 3.2).
- **Access policy (enforced in Production):**
  - **"Use this DC"** (when RM raised a DC before PM assigned): allowed for **PM and Admin**.
  - **All other manual linking** (`link-dc-item` from RM Vendor DCs or direct calls): **Admin only**.
  - **No manual link popup** is shown to any other user.

### 3.5 `POST /api/integration/vendor-dc-requests/{requestId}/cancel`
- Before DC raised: RM cancels pending request (`200 OK`); Production clears `pendingQty` and releases all linked pieces (including `PENDING`).
- After DC raised: RM refuses (`409 CONFLICT`); Production changes nothing locally (and may refresh DC display).

### 3.6 Read Endpoints (`GET /api/integration/dcs`, `GET /api/integration/sc`, `GET /api/integration/vendors`)
- `GET /api/integration/dcs` line items carry `lineId`, `dcItemId`, `requestId`, `scId`, `scNumber`, `productName`, `setHalf` (`"HM"` | `"LM"` | null), `qtySent`, `qtyReceived`, `actualReceivedQty`, `qcPassedQty`, `qcRejectedQty`.
- `GET /api/integration/sc` item quantities preserve **exact decimals** (never floored). Set items include `isSet` and total quantity; HM/LM allocation follows Section 5.

---

## 4. Auto-Linking & Overflow Rules

- DCs created from ticked requests in RM Vendor DC Info **link directly** to those `requestId`s.
- For unticked/unlinked Type 1 DCs, RM auto-links by:
  1. Matching **`SC` + exact `product` (exact `HM`/`LM` gauge) + `operation`**,
  2. **Oldest pending request first** (FIFO),
  3. **Any vendor** (if actual vendor differs from requested vendor, RM stores and returns actual vendor so Production records the vendor change).
- **Ambiguous operation:** If multiple pending requests match SC + exact product but differ by `operation`, RM **must ask the user which operation** before linking.
- **Quantity cap / excess:** RM links **only up to the request's pending quantity**. Any excess quantity is split into a **separate unlinked DC line** (`dcItemId` with `requestId: null`) — never silently absorbed or capped.
- Partial DCs leave the remainder pending; subsequent DCs are allowed for the remaining `pendingQty` under RM's existing lock rules.

---

## 5. Set Quantities (`HM` / `LM`)

- Sets are entered and printed as **one total line** (no `HM`/`LM` suffix and no piece serials on DC printouts).
- RM splits set quantities **equally** into `HM` and `LM`.
- For **any odd quantity** (`1`, `3`, `5`, `7`, ...), RM **asks the user whether the extra 1 piece is `HM` or `LM`**.
- DC lines of sets carry `setHalf: "HM" | "LM"` (or `null` for non-set items).
- **Fractions are never floored** anywhere in RM or Production payloads; invalid fractional quantities must be preserved and explicitly rejected.
- In a set, only the failed gauge (`HM` or `LM`) is reworked.

---

## 6. Rework Cycle Rules & Status Names

- **Granularity:** Always **`quantity = 1` per rework cycle** (`vendor_rework_cycles` / `reworkCycles[]`).
- **Repeat rework:** Each subsequent rework round creates a **new** cycle with a new unique `reworkRef`, `parentReworkRef` pointing to the prior cycle, and `cycle_no = parent.cycle_no + 1`.
- **Ownership of `reworkRef`:**
  - `PRODUCTION` mode: Production generates `reworkRef` and sends it on `action: "REWORK"`. RM stores it opaquely and echoes it back in `reworkCycles[]`.
  - `RM` mode: RM generates `reworkRef` on creation; every `reworkCycles[]` row MUST carry a non-empty `reworkRef`.
- **Agreed rework cycle statuses (8 values only — `RETURNED` and `CLOSED` are removed):**
  - `PENDING_ACK`
  - `MARKED_OKAY`
  - `RE_DISPATCHED`
  - `CLOSED_NO_REWORK`
  - `QC_PENDING`
  - `PASSED`
  - `FAILED_REWORK`
  - `PARTIALLY_RETURNED`
- **DC print:** Rework DCs print one line per product with quantity, no piece numbers, and no `HM`/`LM`.

---

## 7. Admin Closure & DC Line Closure Rule (`dcLineClosed`)

### 7.1 Admin Closure (Production-linked DC lines only)
Per-line fields returned in `dcLines[]`:
- `actualReceivedQty` (number — actual physically inwarded quantity)
- `adminClosed` (boolean)
- `adminClosedQty` (number | null — the **inwarded quantity passed by the closure**)
- `adminClosedAt` (ISO timestamp | null)
- `adminClosedBy` (string | null)
- `adminCloseReason` (string | null)

Semantics:
- Only inwarded pieces pass through Admin Closure.
- A Production QC fail **still waits for PM/Admin** disposition.
- The DC stays **open** so the remaining un-inwarded quantity can still be inwarded later.
- **`adminClosedQty` NEVER counts toward `actualReceivedQty >= line.quantity`.**

### 7.2 `dcStatus` vs `dcLineClosed`
- `dcStatus` stays **exactly** as RM computes it today.
- Production closes a DC line **only on `dcLineClosed`**, never on `dcStatus`.
- **`dcLineClosed` is `true` ONLY when ALL of the following hold:**
  1. `actualReceivedQty >= line.quantity` *(`adminClosedQty` never counts toward this)*, **AND**
  2. `qcPendingQty == 0`, **AND**
  3. Every rework cycle on that line is in `{ PASSED, CLOSED_NO_REWORK }`, **OR** is `FAILED_REWORK` with a later chained cycle (via `parentReworkRef`) that itself satisfies this rule. *(On Production-linked lines, `MARKED_OKAY` alone does NOT settle a rework cycle, does NOT advance pieces, and does NOT close the line.)*

---

## 8. Change Summary — Current Production Code vs Contract vs What RM Must Do

| # | Area | Current Production Code (`file:line`) | Contract Text (this document) | What RM Must Do |
| --- | --- | --- | --- | --- |
| 1 | **Two QC modes only (no new `BOTH`)** | `CreateVendorDcRequestPayload` sends `qcMode` + compat `verificationMode` ([RmVendorRequestDtos.java:11-22](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/api/RmVendorRequestDtos.java#L11-L22), [RmHttpClient.java:327-330](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java#L327-L330)). | Only `PRODUCTION` and `RM` allowed on new requests; `BOTH` removed for new requests; saved per request. | Reject `BOTH` on new creates/verdicts; keep existing legacy rows readable; block RM QC on `PRODUCTION` lines (including mixed DCs) and show *"do the QC in Production"*. |
| 2 | **Verdict actions & required `dcItemId`** | `VendorQcVerdictPayload` has `dcItemId`, `action`, `quantity`, `rmVendorId` as nullable ([RmVendorRequestDtos.java:205-218](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/api/RmVendorRequestDtos.java#L205-L218)); `RmHttpClient.postVendorQcVerdict` omits them when null ([RmHttpClient.java:442-460](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java#L442-L460)); `VendorQcVerdictRemoteResponse` lacks `dcItemId` and `dcLineClosed` ([RmVendorRequestDtos.java:256-263](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/api/RmVendorRequestDtos.java#L256-L263)). | Production must send `qcMode`, `dcItemId`, `action` (`PASS`/`REWORK`/`CLOSE_NO_REWORK`), `quantity`; `reworkRef` required on `REWORK`; `rmVendorId` optional. Response includes `dcItemId` and `dcLineClosed`. | Require/process `qcMode`, `dcItemId`, `action`, `quantity`, `reworkRef` (on `REWORK`); keep accepting legacy payloads during transition; return `dcItemId`, `qcPendingQty`, `dcLineClosed` in response and decrement `qcPendingQty` immediately on `PASS`. |
| 3 | **`verdictId` conflict detection** | `RmHttpClient.mapClientError` maps any HTTP `409` to `RemoteCallOutcome.CONFLICT` ([RmHttpClient.java:553-555](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java#L553-L555)); no special code check for `VERDICT_PAYLOAD_MISMATCH`. | Identical replay of `verdictId` returns `200 OK`; any differing field returns `409` with `code: "VERDICT_PAYLOAD_MISMATCH"`. | Store full normalized verdict payload by `verdictId`; compare every field on reuse; return `200` if identical or `409 VERDICT_PAYLOAD_MISMATCH` if any field differs. |
| 4 | **Auto-link, excess & ambiguity** | `RmHttpClient` still sends `POST .../link-dc-item` ([RmHttpClient.java:411-435](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java#L411-L435)). | Auto-link by `SC + exact product (HM/LM) + operation`, oldest first, any vendor (record change); ask operation when ambiguous; ticked requests link directly; excess stays as a separate unlinked line. Keep `link-dc-item` (`Use this DC` = PM + Admin; other manual linking = Admin only). | Perform auto-link on DC save, split excess into a separate unlinked `dcItemId`, prompt user when pending requests differ by operation, keep `link-dc-item` endpoint active, and preserve vendor-change data. |
| 5 | **Set quantities (`setHalf`) & no flooring** | `RmHttpClient.fetchSizeCardsV1Snapshot` / `fetchMaterialIssuesV1` call `setScale(0, RoundingMode.FLOOR)` and `qty / 2` ([RmHttpClient.java:199-210](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java#L199-L210), [L254-L261](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java#L254-L261)). `RmDcLineDto` ([RmDcLineDto.java:6-17](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/api/RmDcLineDto.java#L6-L17)) and `RemoteDcLine` ([RmVendorRequestDtos.java:62-73](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/api/RmVendorRequestDtos.java#L62-L73)) have no `setHalf` field. | Enter/print set as one total line (no piece numbers, no `HM`/`LM` on print); split equally; ask `HM` or `LM` for any odd extra piece (`1, 3, 5...`); carry `setHalf` (`"HM"` \| `"LM"` \| null) on set DC lines; never floor fractions. | Prompt user for `HM`/`LM` on odd set quantities (`1, 3, 5...`), return `setHalf` on DC lines, never floor decimals, and print one line per product without `HM`/`LM`. |
| 6 | **Admin Closure (Production-linked lines)** | `RemoteDcLine` ([RmVendorRequestDtos.java:62-73](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/api/RmVendorRequestDtos.java#L62-L73)) and `RmHttpClient.parseDcLines` ([RmHttpClient.java:597-621](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java#L597-L621)) have no `actualReceivedQty`, `adminClosed`, `adminClosedQty`, `adminClosedAt`, `adminClosedBy`, or `adminCloseReason` fields. | Per-line fields: `actualReceivedQty`, `adminClosed`, `adminClosedQty`, `adminClosedAt`, `adminClosedBy`, `adminCloseReason` (Production-linked lines only). `adminClosedQty` passes only inwarded qty, Production fails still wait for PM, DC stays open for rest, and `adminClosedQty` never counts toward `actualReceivedQty >= line.quantity`. | Support Admin Closure on Production-linked DC lines without closing the DC for un-inwarded qty; return all 6 fields per `dcLines[]` item. |
| 7 | **Rework granularity, 8 statuses & `dcLineClosed`** | `RmReworkCycleRemote` has `quantity`, `status`, `reworkRef`, `parentReworkRef` ([RmVendorRequestDtos.java:46-60](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/api/RmVendorRequestDtos.java#L46-L60)). `parseDcLines` does not parse `dcLineClosed` ([RmHttpClient.java:597-621](file:///c:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java#L597-L621)). | `quantity = 1` per rework cycle; repeats chain via `parentReworkRef`. Exact 8 statuses: `PENDING_ACK`, `MARKED_OKAY`, `RE_DISPATCHED`, `CLOSED_NO_REWORK`, `QC_PENDING`, `PASSED`, `FAILED_REWORK`, `PARTIALLY_RETURNED` (`RETURNED` and `CLOSED` removed). `dcStatus` unchanged; Production closes only on `dcLineClosed` using the Section 7.2 rule. | Emit only the 8 agreed statuses (replace `RETURNED`/`CLOSED`); keep `quantity = 1` per cycle with `parentReworkRef` chain; compute `dcLineClosed` strictly per Section 7.2 (on both line and request summary); keep `dcStatus` unchanged. |

---

## 9. Behavior When Optional / Transition Fields Are Missing

| Missing field | Production behavior |
| --- | --- |
| `qcMode` (response) | Uses saved `vendor_marks.verification_mode` (`RM` / `PRODUCTION` or legacy read-only `SINGLE` / `DUAL` / `BOTH`). |
| `dcItemId` (response `qc-verdict`) | Flagged as contract gap in S1; Production verifies `qcPendingQty` drop regardless. |
| `dcLines[]` closure fields (`actualReceivedQty`, `adminClosed*`, `dcLineClosed`) | Treated as `null` / `false` until RM populates them; Production never assumes `dcLineClosed: true` from `dcStatus`. |
| `setHalf` (non-set or legacy line) | Treated as `null`; falls back to exact `productName` `hm`/`lm` matching. |
| `reworkCycles` | Leaves existing rework cycles unchanged; polling continues. |
| `reworkCycles[i].reworkRef` | Logs warning and skips that entry so polling never fails. |
| `rmVerdictRecord` (legacy `BOTH` rows only) | Shows no RM record; never falls back to `qcPassedQty` / `qcRejectedQty`. |
