# Phase 35 – RM Vendor DC Live Smoke Checklist

1. Confirm whether RM `itemNode.id` is the DC line id or `rm_items.id`, and document the impact on `rm_dc_line_key` uniqueness and revision matching.
2. Verify first live run initializes `rm_sync_cursors.vendor_dc_cutover_at` exactly once (second run does not move it).
3. Verify pre-cutover routing (`RM_DC_PRE_CUTOVER` -> PM `import-pre-cutover`).
4. Verify one multi-line DC (2+ lines sharing `dc_number`).
5. Verify one split-set line (2 sibling trackers).
6. Verify partial then full receive (`NOT_RECEIVED` -> `PARTIAL` -> `RECEIVED`).
7. Verify inward cap (`rm_received_qty` across siblings).
8. Verify feature flag `app.integration.rm.vendor-dc-live` OFF then ON.
