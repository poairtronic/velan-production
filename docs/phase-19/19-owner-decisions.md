# Phase 19 — Owner Decisions (Po)

**Phase:** 19 (Piece generation — unique serials, product linking, `PENDING` piece operations)  
**Date:** 2026-12-07  
**Status:** `D19-1`–`D19-11` and `Q19-1`–`Q19-7` **CONFIRMED BY PO**.

---

## Confirmed Decisions (`D19-1` – `D19-11`)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **D19-1** | Generation transaction boundary | Generate pieces and `piece_operations` **inside** the `startProduction` `@Transactional` boundary (before commit), so any failure rolls back `sc_headers.status` to `DRAFT_INTAKE`. Keep `SizeCardStarted` as the after-commit event for downstream observers. | **CONFIRMED** |
| **D19-2** | Piece count & `hm`/`lm` independence | Generate one piece row per unit of each `sc_products.quantity` (`1..150`); `hm` and `lm` split products are already separate `sc_products` rows and generate independently. | **CONFIRMED** |
| **D19-3** | Serial number & label format | Assign `serial_no` `1..N` per `sc_product_id` (enforced by `UNIQUE (sc_product_id, serial_no)`) and `serial_number` label `<SC number>/<product name>/<NNN>` (`NNN` zero-padded to 3 digits; `serial_number VARCHAR(255)`). | **CONFIRMED** |
| **D19-4** | Pre-create `piece_operations` | Pre-create `PENDING` `piece_operations` rows (`attempt_no = 1`, `version = 0`) for every `OPERATION` and `QC` step in the product's frozen `sc_product_template_steps` (`is_extra_process = FALSE`, `scoped_piece_id IS NULL`). `DESIGN` and `RM` are not piece-level. | **CONFIRMED** |
| **D19-5** | Operator values at generation | Do **not** pre-create `operator_values` rows at piece generation. | **CONFIRMED** |
| **D19-6** | Independence from `DESIGN`/`RM`/dynamic values | Piece generation does not depend on `DESIGN` node status, `RM` node status, or `sc_product_dynamic_values`. | **CONFIRMED** |
| **D19-7** | Extension products | `products.is_extension = TRUE` products generate pieces and `piece_operations` normally using the same rules. | **CONFIRMED** |
| **D19-8** | No regeneration after start | Never regenerate pieces after `startProduction`. Block `selectTemplate` (in addition to product add/edit/delete) once `pieces` exist. | **CONFIRMED** |
| **D19-9** | Cancel cascade | Cancelling an `ACTIVE` Size Card cascades to all non-terminal `pieces` (`status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED')` -> `'CANCELLED'`) and their non-terminal `piece_operations` (`-> 'CANCELLED'`). Service must require `trim().length() > 10` on cancel reason to match DB check (`19.4`). | **CONFIRMED** |
| **D19-10** | No manual regenerate endpoint | Do not expose any manual piece-regeneration endpoint. | **CONFIRMED** |
| **D19-11** | Permissions | Reuse existing view permissions (`SC_STATUS_VIEW` for all 6 roles) for piece/operation read endpoints; `SC_START` (`PM` only) triggers generation via `POST /api/v1/size-cards/{scId}/start`. | **CONFIRMED** |

---

## Confirmed Implementation & Alignment Decisions (`Q19-1` – `Q19-5`)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q19-1** | `startProduction` vs. `SizeCardStarted` | Generate synchronously inside `startProduction` before commit; `SizeCardStarted` remains after-commit. | **CONFIRMED** |
| **Q19-2** | Initial piece status | Initial piece status is `AWAITING_MATERIAL` (verified against Phase 2.3 `02-piece-state-transitions-and-events.md`: `CREATED` is transient `T01` and immediately transitions `T02` -> `AWAITING_MATERIAL` when `material_ready == false`). | **CONFIRMED** |
| **Q19-3** | Serial label & column width | `<SC number>/<product name>/<NNN>`, `NNN` zero-padded to 3 digits (`001`..`150`); `pieces.serial_number` widened to `VARCHAR(255)` in `V028`. | **CONFIRMED** |
| **Q19-4** | `selectTemplate` guard | Block `ProductTemplateSelectionService.selectTemplate` once `pieces` exist (built in `19.4`). | **CONFIRMED** |
| **Q19-5** | Events, audit & batching | No per-piece `PIECE_CREATED` events at generation; one summary audit row on the Size Card (built in `19.3`/`19.4`). Batch insert uses chunked multi-row `INSERT` (`500` rows per chunk); do **not** change global datasource flags. | **CONFIRMED** |

---

## Confirmed Open Questions (`Q19-6` – `Q19-7`)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q19-6** | Template apply vs. products with generated pieces | **Option A:** `TemplateApplyService` **skips** every product whose Size Card has generated pieces and records reason `PIECES_GENERATED` in the apply report (both preview and apply); only `DRAFT_INTAKE` products receive template edits. | **CONFIRMED** |
| **Q19-7** | `PATCH /api/v1/products/{productId}/extension` after pieces exist | **Option A:** Block with `422 ERR_BUSINESS_RULE` when any `sc_products` row for that `productId` belongs to a Size Card that already has generated `pieces` (`existsPiecesForProduct(productId)` checked before `409` dynamic-values check). | **CONFIRMED** |
