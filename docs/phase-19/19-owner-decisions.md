# Phase 19 — Owner Decisions (Po)

**Phase:** 19 (Piece generation — unique serials, product linking, `PENDING` piece operations)  
**Date:** 2026-12-07  
**Status:** **PROPOSED** — awaiting Po confirmation on `D19-1`–`D19-11` and open alignment questions `Q19-1`–`Q19-5`.

---

## Proposed Decisions (`D19-1` – `D19-11`)

| ID | Topic | Proposed Decision | Status |
| --- | --- | --- | --- |
| **D19-1** | Generation transaction boundary | Generate pieces and `piece_operations` **inside** the `startProduction` `@Transactional` boundary (before commit), so any failure rolls back `sc_headers.status` to `DRAFT_INTAKE`. Keep `SizeCardStarted` as the after-commit event for downstream observers. | **PROPOSED** |
| **D19-2** | Piece count & `hm`/`lm` independence | Generate one piece row per unit of each `sc_products.quantity` (`1..150`); `hm` and `lm` split products are already separate `sc_products` rows and generate independently. | **PROPOSED** |
| **D19-3** | Serial number & label format | Assign `serial_no` `1..N` per `sc_product_id` (enforced by `UNIQUE (sc_product_id, serial_no)`) and `serial_number` label `<SC number>/<product name>/<NNN>`. | **PROPOSED** |
| **D19-4** | Pre-create `piece_operations` | Pre-create `PENDING` `piece_operations` rows (`attempt_no = 1`, `version = 0`) for every `OPERATION` and `QC` step in the product's frozen `sc_product_template_steps` (`is_extra_process = FALSE`, `scoped_piece_id IS NULL`). `DESIGN` and `RM` are not piece-level. | **PROPOSED** |
| **D19-5** | Operator values at generation | Do **not** pre-create `operator_values` rows at piece generation. | **PROPOSED** |
| **D19-6** | Independence from `DESIGN`/`RM`/dynamic values | Piece generation does not depend on `DESIGN` node status, `RM` node status, or `sc_product_dynamic_values`. | **PROPOSED** |
| **D19-7** | Extension products | `products.is_extension = TRUE` products generate pieces and `piece_operations` normally using the same rules. | **PROPOSED** |
| **D19-8** | No regeneration after start | Never regenerate pieces after `startProduction`. Block `selectTemplate` (in addition to product add/edit/delete) once `pieces` exist. | **PROPOSED** |
| **D19-9** | Cancel cascade | Cancelling an `ACTIVE` Size Card cascades to all non-terminal `pieces` (`status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED')` -> `'CANCELLED'`) and their non-terminal `piece_operations` (`-> 'CANCELLED'`), recording `piece_events`. | **PROPOSED** |
| **D19-10** | No manual regenerate endpoint | Do not expose any manual piece-regeneration endpoint. | **PROPOSED** |
| **D19-11** | Permissions | Reuse existing view permissions (`SC_STATUS_VIEW` for all 6 roles) for piece/operation read endpoints; `SC_START` (`PM` only) triggers generation via `POST /api/v1/size-cards/{scId}/start`. | **PROPOSED** |

---

## Open Questions Awaiting Po Confirmation

1. **`Q19-1` (`D19-1` vs. existing `SizeCardStarted` after-commit):**  
   `SizeCardService.startProduction` currently publishes `SizeCardStarted` **after commit** (`TransactionSynchronizationManager.afterCommit`).  
   - **Option A (Recommended):** Call `PieceGenerationService` synchronously **inside** `startProduction`'s transaction before commit, and keep `SizeCardStarted` as an after-commit notification event.  
   - **Option B:** Run generation in an after-commit listener (risks leaving an `ACTIVE` SC with 0 pieces if generation fails).
2. **`Q19-2` (Initial piece status: `AWAITING_MATERIAL` vs. `CREATED`):**  
   `V017` allows both `'CREATED'` and `'AWAITING_MATERIAL'`. Phase 2.3 defines `'CREATED'` as transient and `'AWAITING_MATERIAL'` as the material-gated state before Phase 22 sets `material_ready = true`.  
   - **Option A (Recommended):** Generate pieces directly in `AWAITING_MATERIAL`.  
   - **Option B:** Generate in `CREATED` (would require a separate transition to `AWAITING_MATERIAL`).
3. **`Q19-3` (`<NNN>` padding in `serial_number`):**  
   Max product quantity is `150`. Confirm 3-digit zero-padding (`001`..`150`, e.g., `SC-001/Valve Body hm/001`), and widening `pieces.serial_number` from `VARCHAR(64)` to `VARCHAR(255)` in `V028`.
4. **`Q19-4` (`ProductTemplateSelectionService.selectTemplate` guard):**  
   `selectTemplate` currently checks `hasStartedOperationOnProduct` (`po.status <> 'PENDING'`), which would not block after piece generation while operations are `PENDING` and would hit an FK error on `fk_piece_ops_step_sc`.  
   - **Recommendation:** Also block `selectTemplate` once `pieces` exist for the Size Card/product (`D19-8`).
5. **`Q19-5` (`piece_events` on initial generation):**  
   - **Option A:** Skip `PIECE_CREATED` rows in `piece_events` at generation (rely on `pieces.created_at` + `audit_logs` `STATUS_CHANGE` on `size_card`), saving up to `2,400` inserts per start; log `piece_events` starting from cancel / Phase 22+ transitions.  
   - **Option B:** Batch-insert `PIECE_CREATED` into `piece_events` for every generated piece.
