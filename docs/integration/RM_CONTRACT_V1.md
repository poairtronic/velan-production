# RM Contract V1 Specification (Code-Derived)

Derived strictly from:
- `backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmContractV1Mapper.java`
- `backend/src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java`
- `backend/src/main/java/com/velan/production/integration/api/RmScContractDtos.java`

---

## 1. Endpoint, Query Parameters, Pagination & Login

### Authentication (`POST /api/auth/login`)
- **Endpoint:** `POST /api/auth/login` (`RmHttpClient.java:220-238`)
- **Request JSON:**
  ```json
  {
    "email": "<RM_SERVICE_USERNAME>",
    "password": "<RM_SERVICE_PASSWORD>"
  }
  ```
- **Response JSON:** Must contain non-blank `accessToken` (`RmHttpClient.java:240-247`). JWT `exp` claim is extracted for caching; defaults to 14 minutes if absent (`RmHttpClient.java:41, 248-263`).
- **Headers on Data Calls:** `Authorization: Bearer <accessToken>`, `Accept: application/json`, and optional `X-Correlation-Id` (`RmHttpClient.java:187-197`).

### Data Endpoint & Pagination
- **Contract V1 Endpoint (per `RmContractV1Mapper` & `RmScContractDtos`):** `GET /api/integration/sc` (`RmContractV1Mapper.java:21`, `RmScContractDtos.java:10`).
- **Note on `RmHttpClient`:** `RmHttpClient.fetchSizeCards()` (`RmHttpClient.java:88-98`) currently still calls legacy `/api/sc` with `RmPayloadMapper` rather than `/api/integration/sc` with `RmContractV1Mapper`.
- **Pagination:** Envelope fields `nextCursor` (`String`) and `hasMore` (`boolean`), plus `fullSnapshot` (`boolean`) (`RmScContractDtos.java:17-25`, `RmContractV1Mapper.java:45-48`). Query parameters for cursor/pagination are not constructed in `RmHttpClient` yet.

---

## 2. Complete Sample JSON & Field Mapping

```json
{
  "contractVersion": "1.0",
  "serverTime": "2026-12-22T12:00:00Z",
  "fullSnapshot": true,
  "nextCursor": null,
  "hasMore": false,
  "items": [
    {
      "rmScId": "sc-uuid-123",
      "scNumber": "SC-2350",
      "poNumber": "PO-9001",
      "rmPoId": "po-uuid-456",
      "status": "ACTIVE",
      "version": 3,
      "createdAt": "2026-12-20T08:00:00Z",
      "updatedAt": "2026-12-22T11:30:00Z",
      "productName": "Gate Valve 4\"",
      "drawingNumber": "DRW-101",
      "targetQuantity": 10,
      "revisionNumber": 1,
      "submittedAt": "2026-12-20T09:00:00Z",
      "customer": {
        "id": "cust-1",
        "code": "VEL",
        "name": "Velan Customer"
      },
      "rmItems": [
        {
          "rmItemId": "item-uuid-789",
          "partNumber": "PN-01",
          "partName": "Body Casting",
          "material": "CF8M",
          "grade": "A351",
          "size": "4\"",
          "weightUnit": "KG",
          "quantity": 10,
          "qtyPerUnit": 1,
          "isSet": false,
          "materialIssued": {
            "issued": true,
            "totalIssuedQty": 10,
            "lastIssuedAt": "2026-12-22T11:00:00Z"
          }
        }
      ]
    }
  ],
  "tombstones": [
    {
      "tombstoneType": "SC_DELETED",
      "rmScId": "sc-uuid-999",
      "scNumber": "SC-2300",
      "poNumber": "PO-8999",
      "rmItemId": null,
      "partName": null,
      "deletedAt": "2026-12-22T10:00:00Z",
      "reason": "Cancelled in RM"
    }
  ]
}
```

### Field Reference (Envelope, SC, Item, MaterialIssued, Tombstone)
- **Envelope (`RmScContractEnvelope`, `RmContractV1Mapper.java:44-109`):**
  - `contractVersion` (`String`, required `"1.0"`)
  - `serverTime` (`Instant`, optional)
  - `fullSnapshot` (`boolean`, optional, default `false`)
  - `nextCursor` (`String`, optional)
  - `hasMore` (`boolean`, optional, default `false`)
  - `items` (`List<RmScContractPayload>`, optional/array)
  - `tombstones` (`List<RmScContractTombstone>`, optional/array)
- **SC Header (`RmScContractPayload`, `RmContractV1Mapper.java:144-292`):**
  - `rmScId` (`String`, required) -> `sc_headers.rm_sc_ref`
  - `scNumber` (`String`, required) -> `sc_headers.sc_number`
  - `poNumber` (`String`, required) -> `purchase_orders.po_number`
  - `rmPoId` (`String`, optional) -> `purchase_orders.rm_po_ref`
  - `status` (`String`, required, parsed via `RmScStatus.parseOrNull`)
  - `version` (`Long`, optional)
  - `createdAt`, `updatedAt`, `submittedAt` (`Instant`, optional)
  - `productName` (`String`, optional) — SC header main product name
  - `drawingNumber` (`String`, optional)
  - `targetQuantity` (`BigDecimal`, optional) — SC header target quantity
  - `revisionNumber` (`Integer`, optional)
  - `customer` (`{id, code, name}`, optional)
  - `rmItems` (`List<RmScContractItem>`, required array)
- **Line Item (`RmScContractItem`, `RmContractV1Mapper.java:209-259`):**
  - `rmItemId` (`String`, required; emits `MISSING_RM_ITEM_ID` if null)
  - `partNumber`, `material`, `grade`, `size`, `weightUnit` (`String`, optional)
  - `partName` (`String`, optional) -> `products.name`
  - `quantity` (`BigDecimal`, optional; strict decimal parse) -> `sc_products.quantity`
  - `qtyPerUnit` (`BigDecimal`, optional)
  - `isSet` (`Boolean`, optional)
  - `materialIssued` (`{issued: boolean, totalIssuedQty: BigDecimal, lastIssuedAt: Instant}`, optional)
- **Tombstone (`RmScContractTombstone`, `RmContractV1Mapper.java:294-335`):**
  - `tombstoneType` (`RmTombstoneType`, required; e.g. `SC_DELETED`, `ITEM_DELETED`)
  - `rmScId` (`String`, required), `deletedAt` (`Instant`, required)
  - `rmItemId` (`String`, required when `tombstoneType == ITEM_DELETED`)
  - `scNumber`, `poNumber`, `partName`, `reason` (`String`, optional)

---

## 3. Items, Issued Status & Cancelled/Deleted SCs
- **Product name & quantity from `rmItems[]`:** `partName` and `quantity` are extracted per item (`RmContractV1Mapper.java:211-213`).
- **Issued status:** `parseMaterialIssued` (`RmContractV1Mapper.java:337-347`) reads `materialIssued.issued` directly as a `boolean` (default `false`) and `totalIssuedQty` (default `0`). It does **not** compare `totalIssuedQty >= quantity`.
- **Cancelled / Deleted SCs:** Arrive either via `status` on `items[]` (parsed by `RmScStatus.parseOrNull`) or via `tombstones[]` (`RmScContractTombstone` with `tombstoneType` and `deletedAt`).

---

## 4. Gaps Against Business Rules
- **(a) Main product from SC header:** `RmContractV1Mapper` parses `productName` and `targetQuantity` onto `RmScContractPayload` (`RmContractV1Mapper.java:284-286`), but does **not** synthesize or append a main-product item into `rmItems[]` when absent.
- **(b) Full-quantity RM Issued rule:** `parseMaterialIssued` (`RmContractV1Mapper.java:341-346`) trusts `materialIssued.issued` from RM as-is and does **not** enforce `totalIssuedQty >= quantity`.
