# Change Log — Set Products, 16-Product Cap, and Excel Intake

**Date:** 2026-12-02  
**Authority:** Po's requirements decided `2026-12-02` (Phase 17.1 alignment).  
**Branch:** `phase-17`

---

## 1. Changed Files

| File Path | Section | Old Statement | New Statement | Reason |
|---|---|---|---|---|
| `docs/MASTER_PHASE_LIST.md` | Header, §2 (Phases 17, 18, 21), §5 Change Log | Phase 17/18/21 generic roadmap lines; Phase 17 `NOT STARTED`. | Added `Set` split (`hm`/`lm`), `8 -> 16` cap, `.xlsx` 2 MB/1,000-row no-R2 rules, Phase 21 6-column dynamic-values note, Phase 17 `IN PROGRESS`; added 2026-12-02 change log row. | Align roadmap notes with Po decision `2026-12-02` (no renumbering). |
| `docs/phase-1/00_DECISION_LOG.md` | `D-02`, `D-14`, `O-06` | `D-02` no `hm`/`lm` split or 16 cap; `D-14` tolerance Excel has SC number; `O-06` generic TBD. | Added `(updated 2026-12-02, Po decision)` notes for `SetProductSplitter` `hm`/`lm`, `16` cap, Phase 21 6-column format without PO/SC/qty, and Phase 17 Excel format (NOS convention pending Po confirmation). | Keep Decision Log authoritative. |
| `docs/phase-1/01_BRD.md` | §6 Product and piece business model | `D-02` piece count per product only. | Added `(updated 2026-12-02, Po decision)` note on `hm`/`lm` set split, `16`-product cap, `150` per product/half, and pending NOS confirmation. | Reflect set splitting and cap in BRD. |
| `docs/phase-1/02_SRS.md` | `FR-002(c)`, `FR-004`, `FR-006` | Generic Excel SC import; no `hm`/`lm` split or 16 cap; tolerance Excel carries SC number. | Added `.xlsx` 2 MB/1,000-row per-SC all-or-nothing no-R2 rules, `SetProductSplitter` + `16` cap, and Phase 21 6-column dynamic-values format in SC/PO scope. | Align SRS with Po requirements 1–5. |
| `docs/phase-1/04_Feature_List.md` | `FEAT-042`, `FEAT-043` | Generic manual SC entry and Excel SC import. | Added `set` flag (`hm`/`lm`), `16` cap, `.xlsx` 2 MB/1,000-row per-SC all-or-nothing, no R2 storage. | Align feature descriptions. |
| `docs/phase-1/05_User_Stories.md` | `DSG-US-001`, `DSG-US-003` | Generic manual/Excel SC entry and tolerance upload. | Added `Set` split, single unmatched-product confirm, `16` cap, and Phase 21 6-column SC/PO-scoped dynamic-values Excel. | Align Designer user stories. |
| `docs/phase-1/06_Role_Matrix.md` | §1 Matrix (`Enter SC manually / Excel import`) | No permission code referenced. | Annotated `SC_MANUAL_EXCEL_INTAKE` (`ADMIN`, `PM`, `DESIGNER`, updated 2026-12-02). | Match Phase 16/17 permission code. |
| `docs/phase-1/08_Business_Rules.md` | `BR-006`, new `BR-071`–`BR-073` | `BR-006` only; no set split, 16-cap, or Excel rules. | Annotated `BR-006`; added `BR-071` (set split `hm`/`lm`), `BR-072` (`16` cap / `150` per half), `BR-073` (Excel SC import rules). | Codify new business rules. |
| `docs/phase-1/09_Integration_Specification.md` | §4 `rm_items` row | `(VERIFY)` only. | Noted RM `SET (x2)` checkbox and pending check of RM API exposure for Phase 18. | Capture Phase 18 RM dependency. |
| `docs/phase-1/10_Acceptance_Criteria.md` | `AC-003`, `AC-021` | `AC-003` SRG 100 pieces; `AC-021` generic Excel. | Updated `AC-003` to `50 SRG hm` + `50 SRG lm`; updated `AC-021` with `.xlsx` 2 MB/1,000-row, per-SC all-or-nothing, `16` cap, no R2 storage. | Align acceptance tests with Po decisions. |
| `docs/phase-1/11_End_to_End_Workflow.md` | Stage 2 §3, Stage 3 §3 | 1 product per RM line; tolerance Excel/PDF generic. | Added `hm`/`lm` split (`16` cap, `150` per half) and Phase 21 6-column SC/PO-scoped dynamic-values Excel. | Align narrative workflow. |
| `docs/phase-1/12_Requirement_Analysis.md` | §5, §7 | Generic piece model; generic tolerance Excel/PDF. | Added `hm`/`lm` split (`16` cap, `150` per half) and Phase 21 6-column dynamic-values Excel. | Align consolidated baseline. |
| `docs/phase-1/15_Application_Master_Plan.md` | §3.2, §6 (Phases 17, 18, 21) | Generic Phases 17, 18, 21 lines. | Added `(updated 2026-12-02, Po decision)` notes for Phase 17/18/21 scope without renumbering. | Keep master plan aligned with `MASTER_PHASE_LIST.md`. |
| `docs/phase-2/2.6-sc-and-completion-state-machine/01-sc-lifecycle-overview-and-states.md` | §2 Core Structural Invariants | `target_set_qty` + `assembled_sets` model. | Added dated `(Superseded/updated by Po decision 2026-12-02 & Phase 16)` note for `sc_products`, `hm`/`lm` split, and `16` cap. | Preserve Phase 2 history while flagging supersession. |
| `docs/phase-3/3.4-api-standards/03-pagination-filtering-idempotency-and-bulk.md` | §2.1.B | Generic `POST /sales-contracts/import`, 500 rows / 10 MB, atomic/partial flag. | Added dated note that Phase 17 SC import uses `/api/v1/size-cards/import/*`, `.xlsx` 2 MB / 1,000 rows, preview+commit, per-SC all-or-nothing. | Align bulk import standard with Phase 17. |
| `docs/phase-7/7.1-data-model.md` | §5 Volume Estimate | `100 SCs × 8 products × 150 = 120,000 pieces`. | Added dated note that `8 -> 16` cap doubles max PO volume to `240,000` pieces and `86,400,000` `operator_values`. | Keep capacity/volume math accurate. |
| `docs/phase-16/16-owner-decisions.md` | §1 (`POST /api/v1/size-cards`) | `0..8` products per SC. | Added dated `*(Superseded/updated by Po decision 2026-12-02...)*` note for `16` cap and additive `set` flag. | Preserve Phase 16 history while noting Phase 17 change. |
| `docs/phase-16/16.2-foundation-notes.md` | §3 `IntakeConstraints` | `MAX_PRODUCTS_PER_SIZE_CARD = 8`. | Added dated supersession note (`-> 16`). | Preserve Phase 16 history while noting Phase 17 change. |
| `docs/phase-16/16.3-notes.md` | §1 Endpoints table | `0..8` products on `POST /api/v1/size-cards`. | Added dated later-change note (`8 -> 16` and additive `set` flag). | Preserve Phase 16 history while noting Phase 17 change. |
| `docs/PROJECT_CONTEXT_FOR_CLAUDE.md` | Header metadata | Frozen Phase 2 baseline only. | Added `Later Update (updated 2026-12-02, Po decision)` pointer summarizing Phases 16–17 rules. | Ensure handoff context reflects Po's latest decisions. |

---

## 2. Files Checked and Left Unchanged

| File Path | Reason Left Unchanged |
|---|---|
| `SKILLS.md` | States general rule (`manual entry and Excel import follow identical rules`); no conflicting cap, column, or set-splitting details. |
| `README.md` | High-level monorepo overview and Phase 4 status only; does not describe intake rules or product caps. |
| `docs/phase-3/3.1-technology-specification/01-technology-stack-and-versions.md` | Already specifies Apache POI (OOXML) `5.3.0` for `order` and `engineering` Excel parsing. |
| `docs/phase-3/3.5-security-audit-logging/05-security-checklist.md` | Already specifies `ZipSecureFile.setMinInflateRatio(0.01)`, XXE prevention, and `.xlsm`/macro rejection. |
| `docs/phase-7/7.7-permission-catalogue.md` | Already lists `SC_MANUAL_EXCEL_INTAKE` (`ADMIN`, `PM`, `DESIGNER`) from `V014`. |
| `docs/phase-13/13.4-rm-api-contract.md` & `13.7-phase-13-gate-report.md` | Historical record of Phase 13 RM contract audit and 500×8 volume drill; does not prescribe Phase 17 rules. |
| `docs/phase-16/16.1-alignment-report.md`, `16.4-notes.md`, `16.5-notes.md`, `16.6-phase-16-gate-report.md` | Historical Phase 16 records; superseding changes (`8 -> 16` and `set` flag) are already noted in `16-owner-decisions.md`, `16.2-foundation-notes.md`, and `16.3-notes.md`. |

---

## 3. Remaining Contradictions / Pending Items Needing Po's Decision

1. **[PENDING PO CONFIRMATION]** Quantity convention for `Set = Yes` in manual and Excel entry: total NOS (`20` -> `10 hm` + `10 lm`, odd rejected) vs. number of sets (`10` -> `10 hm` + `10 lm`).
2. **Product name already ending in `hm` or `lm` when `Set = Y`:** Reject (`422`) vs. append suffix.
3. **Preview-to-commit carry-over:** Stored preview token (`import_batches` `PREVIEWED` with 30-min expiry + DB re-validation at commit) vs. re-uploading `.xlsx` on commit.
4. **Formulas & hidden rows in `.xlsx`:** Fail affected rows vs. evaluate/include.
5. **Import history/detail endpoint permission:** `SC_MANUAL_EXCEL_INTAKE` (`ADMIN`, `PM`, `DESIGNER`) vs. `SC_STATUS_VIEW` (all 6 roles).
6. **Phase 18 RM `SET (x2)` flag:** Confirm whether RM's `GET /api/sc` exposes `SET (x2)` per `rm_item` (Po checking RM separately).
7. **Phase 21 open questions:** `O-06` / `D-14` PDF extraction status vs. 6-column Excel, `Parameters Name` matching (`code` vs. `name`), PO-scope multi-SC matching, and `Extension-type products` identification (deferred to Phase 21).
