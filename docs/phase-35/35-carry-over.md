# Phase 35 — Carry-Over Items

1. **`RM_DC_DELETED` Tombstone Wiring (`Q35-13`, `Q35-D`):**
   - `RmDcAttentionCode.RM_DC_DELETED` and `RmAttentionPolicy` rules are in place, but `VendorReturnNotice` and the RM API do not yet expose a DC deletion/tombstone marker.
   - Once RM adds a tombstone field or deleted-DC endpoint, wire it into `RmPayloadMapper` and `RmVendorDcConsumerService` (never infer deletion from incremental poll absence).
2. **Optional RM Payload Fields (`Q35-A`, `Q35-B`, `Q35-C`):**
   - `RmPayloadMapper` already extracts `rmScId` (`sc.id`/`scId`) and `rmCreatedAt` (`createdAt`) when present, with `sizeCardNo` and `rm_inbox_events.first_seen_at` fallbacks.
   - `targetProductionProcess` is not yet emitted by RM; `RmDcLineResolver` uses `processName` + sole-unresolved-`VENDOR`-step fallback until RM adds it.
3. **Frontend / Reconciliation Wiring:**
   - Phase 42 (Reconciliation) & Phase 43 (Role UI pages) will surface `rmStatus`, `rmReceived`, `awaitingTag`, `batchNo`, and the 6 PM/Admin attention resolution endpoints added in Phase 35.5.
