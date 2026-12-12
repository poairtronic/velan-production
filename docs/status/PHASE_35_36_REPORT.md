# Phase 35 & Phase 36 Completion Report

**HEAD Commit:** `2ff8c4b044020ff20878e6ebc0418632a2e37081` (`2ff8c4b`)  
**Date:** 2026-12-12  
**Scope:** Docs-only completion report for Phase 35 (`Vendor tracking from RM`) and Phase 36 (`Completion engine`, Option B).

---

## 1. Scope and Final Status

- **Phase 35 (`Vendor tracking from RM`):** **DONE with open items** — Code and 40 offline tests complete (`b54b9d3`..`58f3dfd`); `V040` applied on Neon `dev` (not gate-verified), `V048` unapplied; 20 develop-only DB tests not run; `RM_DC_DELETED` tombstone and UI deferred (`docs/phase-35/35-carry-over.md:1-16`).
- **Phase 36 (`Completion engine`, Option B):** **DONE with open items** — Code and 31 offline tests complete (`de15add`..`2ff8c4b`); `V041`–`V047` applied on Neon `dev` (not gate-verified), `V049` unapplied; 15 develop-only DB tests not run; archive/retention policy pending (`docs/phase-36/36.1-carry-over.md:10-14`).

---

## 2. Phase 35 — RM `VENDOR_DC` Consumer

### Requirements (`Q35-1`–`Q35-14`, `Q35-A`–`Q35-L`) -> Implementation -> Evidence

- **SC & Line Resolution (`Q35-1`–`Q35-4`, `Q35-A`, `Q35-B`):**
  - SC lookup by `rmScId -> sc_headers.rm_sc_ref`, else `sizeCardNo` against RM-source SCs (`rm_sc_ref IS NOT NULL`); non-RM match raises `RM_DC_SC_MATCH_NON_RM`, unknown raises `RM_DC_SC_UNKNOWN`.
  - Product lookup by normalized part name (`ProductNameNormalizer`) within SC (`RM_DC_PRODUCT_UNMATCHED` on 0 or 2+ matches); `itemNode.id` used only as `rm_dc_line_key`.
  - Set items (`hm`/`lm`) raise `RM_DC_SET_SPLIT_REQUIRED` for PM split (`Q35-3`, `Q35-E`).
  - Step lookup by normalized `processName = operations.name` on `VENDOR` step, else sole unresolved `VENDOR` step, else `RM_DC_STEP_AMBIGUOUS` (`Q35-4`, `Q35-B`).
  - **Evidence:** `RmDcLineResolver.java`, `RmDcLineResolverTests.java` (14 methods).
- **Unknown Vendor & Trackers (`Q35-5`, `Q35-6`, `Q35-E`, `V040`, `V048`):**
  - Unknown vendor code auto-creates vendor (`code` + `name`, audited).
  - `V040__rm_vendor_dc_consumer_foundation.sql` drops `uq_vendor_dc_source_rm_dc_id`, adds `uq_vendor_dc_rm_line` on `(rm_dc_id, rm_dc_line_key, sc_product_id)` for `source = 'RM'` (supporting 2 trackers `hm`/`lm` per split set line), adds `uq_vendor_dc_vendor_dc_number`, and adds `rm_sync_cursors.vendor_dc_cutover_at`.
  - `V048__vendor_dc_rm_keys_require_product_and_step.sql:1-30` adds preflight check + `chk_vendor_dc_rm_keys` requiring `rm_dc_id`, `rm_dc_line_key`, `sc_product_id`, and `snapshot_step_id` when `source = 'RM'`.
- **Inward Cap, Capacity, Revisions & Cutover (`Q35-7`–`Q35-14`, `Q35-C`, `Q35-D`, `Q35-F`):**
  - `POST /api/v1/vendor-dcs/{dcId}/inward` reused for `RM` DCs, capped at `rm_received_qty - tagged` (line-level for split sets). **Evidence:** `RmVendorDcInwardCapTests.java` (1 method).
  - Over-capacity recorded and surfaced as `CAPACITY_CONFLICT` (never rejected).
  - Cutover: `RmVendorDcIntakeWorker` is off when `app.integration.rm.vendor-dc-live=false`; on first live run, sets `rm_sync_cursors.vendor_dc_cutover_at` once (`Q35-F`). Pre-cutover DCs (`rmCreatedAt` or `first_seen_at` < cutover) route to `RM_DC_PRE_CUTOVER` (`Q35-11`, `Q35-C`).
  - Duplicates against open `MANUAL` DC raise `RM_DC_DUPLICATES_MANUAL`; `CANCELLED` SC raises dismiss-only `RM_DC_SC_CANCELLED`; revisions below `tagged` raise `RM_DC_QTY_BELOW_TAGGED`; `received > sent` raises `RM_DC_RECEIVED_EXCEEDS_SENT`; status regression raises `RM_DC_STATUS_REGRESSED`.
  - **Evidence:** `RmVendorDcConsumerService.java`, `RmVendorDcConsumerServiceTests.java` (5 methods), `Phase35CloseOutScenarioTests.java` (10 methods).
- **Attention Endpoints, Idempotency & 404/Role Tests (`Q35-G`, `Q35-I`):**
  - 6 POST endpoints in `VendorDcController.java:169-267`: `pick-step`, `split-set`, `import-pre-cutover`, `link-sc`, `dismiss`, `re-evaluate`. All require `Idempotency-Key` (`VendorDcController.java:267`).
  - **Evidence:** `RmVendorDcAttentionControllerTests.java` (2 methods, parameterized role-matrix & idempotency), `RmVendorDcResolveServiceAndControllerTests.java` (3 methods, including 404/resolve).

---

## 3. Phase 36 — Completion Engine (Option B)

### Requirements (`D-10`, `Q36-1`–`Q36-9`) -> Implementation -> Evidence

- **Automatic Packed & Delivered (`D-10`, `Q36-2`, `Q36-3`, `Q36-5`, `Q36-6`, `Q36-8`, `Q36-9`):**
  - `OptionBCompletionService` (`2da8968`, `Phase36OptionBCompletionTests.java` 22 methods) recalculates per `sc_product` and SC:
    - Product Packed (`sc_products.packed_at`) when all required pieces are `COMPLETED` with count >= ordered qty (`REJECTED`/`CANCELLED` excluded, released replacements count). May revert while SC is not `DELIVERED`.
    - SC `lifecycle_stage` (`sc_completion_summaries`): `BUILDING` -> `PRODUCTION_COMPLETE` (all products Packed, open/partial vendor DC, `blockedReason = OPEN_VENDOR_DC`) -> `DELIVERED` (`delivered_at` set, all products Packed, SC `ACTIVE`, no open/partial vendor DC).
    - Engine transitions piece status ONLY `IN_PRODUCTION` <-> `COMPLETED` (`Q36-9`).
    - Publishes `ProductPackedEvent`, `ProductUnpackedEvent`, and `SizeCardDeliveredEvent` after commit; writes audit batch (`auditService.recordBatch`).
- **Migrations (`V041`–`V047`, `V049`):**
  - `V041`–`V047` created manual fulfilment tables (`sc_set_definitions`, `sc_completion_summaries`, `sc_final_qc_inspections`, `sc_packing_records`, `sc_dispatch_records`, `sc_delivery_records`, and `V045` PM `OPERATION_CONTROL` grant).
  - `V049__option_b_packed_and_delivered_columns.sql:1-60` adds `sc_products.packed_at`, `sc_completion_summaries.delivered_at`, `chk_sc_completion_delivered_at`, and extends `purge_sc(UUID)` to cover `V041`–`V047` tables (`V049SqlTests.java`, 1 method).
- **Engine Call Sites (`CompletionRecalculationPort`):**

| Call Site | Class | Status |
| --- | --- | --- |
| Operator step execution | `ContinueExecutionService.java` | DONE |
| QC submit / decision | `QcExecutionService.java` | DONE |
| Operation bypass | `OperationBypassService.java` | DONE |
| Operation reopen | `OperationReopenService.java` | DONE |
| Reject & restart | `RejectAndRestartExecutionService.java` | DONE |
| Replacement release | `ReplacementReleaseService.java` | DONE |
| Vendor DC inward / close | `VendorDcService.java` | DONE |

- **Guard Placement (`SizeCardDeliveredGuard`, `Q36-3`):**
  - Wired in `SizeCardService.java` and `VendorDcService.java` to reject mutations on `DELIVERED` SCs with `409 SC_DELIVERED`.
- **Gated Manual Controllers (`Q36-1`):**
  - `FinalQcController.java:21`, `PackingController.java:22`, `DispatchController.java:23`, `DeliveryController.java:23`, `ProductSetCompletionController.java:21` all gated via `@ConditionalOnProperty(..., havingValue = "true", matchIfMissing = false)` (`app.completion.manual-fulfilment-enabled=false`).
- **Read-Only GET Endpoints:**
  - `ScCompletionController.java` exposes pure read-only GET completion views (`fb4926d`).

---

## 4. Migration List (`V038` to `V049`)

| Migration | Summary | Applied State |
| --- | --- | --- |
| `V038__operation_control.sql` | PM `OPERATION_CONTROL` permission grant (collided with `V014` row 64) | Neon `dev` (not gate-verified) |
| `V039__vendor_dc_manual_foundation.sql` | Manual vendor DC columns, indexes, and role permissions | Neon `dev` (not gate-verified) |
| `V040__rm_vendor_dc_consumer_foundation.sql` | `uq_vendor_dc_rm_line`, `uq_vendor_dc_vendor_dc_number`, `vendor_dc_cutover_at` | Neon `dev` (not gate-verified) |
| `V041__product_set_completion_foundation.sql` | `sc_set_definitions`, `sc_set_components`, `sc_set_piece_allocations` | Neon `dev` (not gate-verified) |
| `V042__sc_lifecycle_completion_foundation.sql` | `sc_completion_summaries` table | Neon `dev` (not gate-verified) |
| `V043__final_qc_foundation.sql` | `sc_final_qc_inspections` table | Neon `dev` (not gate-verified) |
| `V044__packing_management_foundation.sql` | `sc_packing_records`, `sc_packing_items` | Neon `dev` (not gate-verified) |
| `V045__grant_operation_control_to_pm.sql` | Repairs PM `OPERATION_CONTROL` grant (`Q35-L`) | Neon `dev` (not gate-verified) |
| `V046__dispatch_management_foundation.sql` | `sc_dispatch_records`, `sc_dispatch_items` | Neon `dev` (not gate-verified) |
| `V047__delivery_management_foundation.sql` | `sc_delivery_records`, `sc_delivery_items` | Neon `dev` (not gate-verified) |
| `V048__vendor_dc_rm_keys_require_product_and_step.sql` | Preflight + `chk_vendor_dc_rm_keys` (`Q35-J`) | None (unapplied) |
| `V049__option_b_packed_and_delivered_columns.sql` | `packed_at`, `delivered_at`, `chk_sc_completion_delivered_at`, `purge_sc` (`Q36-7`) | None (unapplied) |

*(Source: `docs/phase-35/35.6-db-gate-plan.md:24-38`, `docs/MASTER_PHASE_LIST.md:58-61,162`.)*

---

## 5. API List Added in Phases 35 and 36

### Phase 35 (`VendorDcController.java:162-267`)
- `GET /api/v1/vendor-dcs/attention` — `VENDOR_DC_MANAGE` / read — Idempotency-Key: No
- `POST /api/v1/vendor-dcs/attention/{attentionId}/pick-step` — `VENDOR_DC_MANAGE` — Idempotency-Key: Yes
- `POST /api/v1/vendor-dcs/attention/{attentionId}/split-set` — `VENDOR_DC_MANAGE` — Idempotency-Key: Yes
- `POST /api/v1/vendor-dcs/attention/{attentionId}/import-pre-cutover` — `VENDOR_DC_MANAGE` — Idempotency-Key: Yes
- `POST /api/v1/vendor-dcs/attention/{attentionId}/link-sc` — `VENDOR_DC_MANAGE` — Idempotency-Key: Yes
- `POST /api/v1/vendor-dcs/attention/{attentionId}/dismiss` — `VENDOR_DC_MANAGE` — Idempotency-Key: Yes
- `POST /api/v1/vendor-dcs/attention/{attentionId}/re-evaluate` — `VENDOR_DC_MANAGE` OR `INTEGRATION_SYNC_MANAGE` (`Q35-G`) — Idempotency-Key: Yes

### Phase 36
- `ScCompletionController.java`: Read-only `GET` completion endpoints — Idempotency-Key: No.
- Gated manual controllers (`FinalQcController`, `PackingController`, `DispatchController`, `DeliveryController`, `ProductSetCompletionController`): disabled in all profiles (`app.completion.manual-fulfilment-enabled=false`).

---

## 6. Test Inventory

### Phase 35
- **Offline tests (40 methods, run/green in CI):**
  - `RmDcLineResolverTests` (14), `Phase35CloseOutScenarioTests` (10), `RmVendorDcConsumerServiceTests` (5), `RmVendorDcMapperAndFixturesTests` (3), `RmVendorDcResolveServiceAndControllerTests` (3), `RmVendorDcAttentionControllerTests` (2), `JdbcRmVendorDcConsumerRepositoryOfflineTests` (2), `RmVendorDcInwardCapTests` (1).
- **Develop-only DB tests (20 methods, NEVER RUN — skipped without `REQUIRE_DB_TESTS=true`):**
  - `Phase35CloseOutDbTests` (14), `Phase35ConsumerAndInwardDbTests` (3), `Phase35MigrationDbTests` (3).

### Phase 36
- **Offline tests (31 methods, run/green in CI):**
  - `Phase36OptionBCompletionTests` (22), `Phase36CompletionWiringTests` (8), `V049SqlTests` (1).
- **Develop-only DB tests (15 methods, NEVER RUN — skipped without `REQUIRE_DB_TESTS=true`):**
  - `Phase36OptionBDbTests` (14), `Phase36LiveNeonDbIntegrationTests` (1).

---

## 7. Decisions Log

- **Phase 35 (`docs/phase-35/35-owner-decisions.md:11-49`):**
  - `Q35-1`, `Q35-A` -> `RmVendorDcConsumerService.java`, `RmDcLineResolver.java`
  - `Q35-2`, `Q35-3`, `Q35-4`, `Q35-B`, `Q35-E` -> `RmDcLineResolver.java`, `V040`
  - `Q35-5`, `Q35-6`, `Q35-7`, `Q35-8`, `Q35-9`, `Q35-10` -> `RmVendorDcConsumerService.java`, `VendorDcService.java`
  - `Q35-11`, `Q35-C`, `Q35-F` -> `RmVendorDcIntakeWorker.java`, `V040`
  - `Q35-12`, `Q35-13`, `Q35-14`, `Q35-D` -> `RmVendorDcConsumerService.java` (`RM_DC_DELETED` carry-over)
  - `Q35-G`, `Q35-I` -> `VendorDcController.java:169-267`
  - `Q35-H` -> Per-user override (no role grant change)
  - `Q35-J` -> `V048__vendor_dc_rm_keys_require_product_and_step.sql`
  - `Q35-K`, `Q35-L` -> `SeedRowIdCollisionTests`, `RolePermissionGrantMatrixTests`, `V045`
- **Phase 36 (`docs/phase-36/36-owner-decisions.md:3-17`):**
  - `D-10` (Option B), `Q36-2`, `Q36-6`, `Q36-8`, `Q36-9` -> `OptionBCompletionService.java`
  - `Q36-1`, `Q36-4` -> `@ConditionalOnProperty` on `FinalQcController`, `PackingController`, `DispatchController`, `DeliveryController`, `ProductSetCompletionController`
  - `Q36-3`, `Q36-5` -> `SizeCardDeliveredGuard.java`, `OptionBCompletionService.java`
  - `Q36-7` -> `V049__option_b_packed_and_delivered_columns.sql`

---

## 8. Open Items and Carry-Overs

- **(a) Blocks Phase 37:** None (Phase 37 depends on Phase 10; `docs/MASTER_PHASE_LIST.md:62`).
- **(b) Needed before consolidated Neon DB gate (Phases 33–37):**
  - Apply `V038`–`V049` on a fresh Neon branch from `db-gate-27-32` and run all DB-gated classes (`Phase35*DbTests`, `Phase36OptionBDbTests`, `Phase36LiveNeonDbIntegrationTests`, plus Phase 33/34 DB tests).
  - Concurrency stress test (`docs/phase-36/36.1-carry-over.md:13`).
- **(c) Later phases:**
  - Phase 35 live-smoke checklist (`docs/phase-35/35-rm-vendor-dc-live-smoke-checklist.md`) + `RM_DC_DELETED` tombstone + `rmScId`/`rmCreatedAt`/`targetProductionProcess` RM fields (`docs/phase-35/35-carry-over.md:3-15`).
  - Phase 42/43/44 UI wiring for RM vendor DC attention & split-set resolution.
  - Archive/retention policy for Phase 36 (`docs/phase-36/36.1-carry-over.md:12`).

---

## 9. Production Readiness

- **Proven by offline tests (71 methods):** Line/step/set resolution, consumer revision/cutover/attention rules, inward cap, attention controller role-matrix & idempotency, Option B completion state machine, call-site wiring, delivered guard, and `V049` SQL syntax/structure.
- **Proven on Neon `dev`:** `V038`–`V047` apply via `flyway:migrate` (not gate-verified).
- **Not proven at all:** `V048` and `V049` execution against live PostgreSQL/Neon; all 35 DB-gated test methods (20 Phase 35 + 15 Phase 36); live RM `VENDOR_DC` feed smoke tests; concurrency stress tests.

---

## Checklist (Sections 1–9)

- [x] Section 1: `docs/MASTER_PHASE_LIST.md:60-61`, `2ff8c4b` — **DONE**
- [x] Section 2: `docs/phase-35/35-owner-decisions.md:11-49`, `V040`, `V048`, `VendorDcController.java:169-267` — **DONE**
- [x] Section 3: `docs/phase-36/36-owner-decisions.md:3-17`, `V049`, `OptionBCompletionService`, `SizeCardDeliveredGuard` — **DONE**
- [x] Section 4: `V038`–`V049` in `backend/src/main/resources/db/migration/`, `docs/phase-35/35.6-db-gate-plan.md:24-38` — **DONE**
- [x] Section 5: `VendorDcController.java:162-267`, `ScCompletionController.java`, 5 gated controllers — **DONE**
- [x] Section 6: `@Test`/`@ParameterizedTest` counts across Phase 35 (40 offline, 20 DB) & Phase 36 (31 offline, 15 DB) — **DONE**
- [x] Section 7: `docs/phase-35/35-owner-decisions.md:11-49`, `docs/phase-36/36-owner-decisions.md:3-17` — **DONE**
- [x] Section 8: `docs/phase-35/35-carry-over.md:1-16`, `docs/phase-36/36.1-carry-over.md:10-14` — **DONE**
- [x] Section 9: Offline vs Neon `dev` vs unverified DB/live-smoke — **DONE**
