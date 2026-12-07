# Phase 21 Detailed Development Audit — Dynamic Tolerance

**Audit Date:** 2026-12-07  
**Phase Status:** `IN PROGRESS` (`21.1` and `21.2` completed; `21.3` Neon gate pending)  
**Scope Authority:** [`docs/phase-21/21-owner-decisions.md`](../phase-21/21-owner-decisions.md), [`docs/phase-21/21.2-notes.md`](../phase-21/21.2-notes.md), [`docs/MASTER_PHASE_LIST.md`](../MASTER_PHASE_LIST.md)

---

## 1. Phase 21 Detailed Implementation Flowchart

```mermaid
flowchart TD
    classDef done fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef inprog fill:#dbeafe,stroke:#2563eb,color:#1e3a8a,stroke-width:2px
    classDef deferred fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    P17["Pre-requisite (Phase 17, V025): 6-Col Dynamic Excel Import,\nsc_product_step_parameters & sc_product_dynamic_values"]:::done
    P20["Pre-requisite (Phase 20, V029): DrawingController &\nR2 PDF Reference Upload"]:::done

    P21_1["21.1 Read-Only Alignment & Po Decisions (Q21-1..Q21-5 CONFIRMED)"]:::done
    P21_2["21.2 Tolerance Read API\n- TolerancesReadController (2 GET endpoints)\n- TolerancesReadService & TolerancesReadMapper\n- JdbcOrderRepository (5 queries, <=3 SQL/req)\n- Offline Unit, Security & ArchUnit Tests"]:::done
    P21_3["21.3 Phase 21 Gate Verification\n- Run TolerancesReadIntegrationTests on Neon (REQUIRE_DB_TESTS=true)\n- Run TolerancesReadVolumeTests (16x150x15)\n- Publish 21.3-phase-21-gate-report.md"]:::inprog

    Def1["Deferred / Dropped by Po (Q21-1..Q21-4):\n- No PM pre-start approval (Phase 17 Excel is final)\n- No PDF tolerance extraction (PDF is reference-only)\n- Post-start tolerance revisions (BR-027..BR-031) deferred after Phase 27"]:::deferred

    P17 & P20 --> P21_1 --> P21_2 --> P21_3
    P21_1 -.-> Def1

    subgraph Legend
        LD["COMPLETED"]:::done
        LI["IN PROGRESS / PENDING GATE"]:::inprog
        LDF["DEFERRED / DROPPED BY PO"]:::deferred
    end
```

---

## 2. What Is Already Implemented

1. **Pre-delivered Foundation (Phase 17 `V025` & Phase 20 `V029`):**
   - `sc_product_step_parameters` (`V006`) snapshots `STATIC` and `DYNAMIC` parameters per step.
   - `sc_product_dynamic_values` (`V006` + `V025`) stores `min_value`, `target_value`, `max_value` (`min_value <= target_value <= max_value`) per `(snapshot_step_id, step_parameter_id)`.
   - `DynamicValuesImportController` (`POST /api/v1/dynamic-values/import/preview` and `/commit`) handles Designer verification and commit.
   - `DrawingController` handles reference PDF drawings.
2. **Phase 21.1 Alignment (`4ac7c32`):**
   - Confirmed `Q21-1`–`Q21-5` with Po: Phase 21 re-scoped to **read-only tolerance APIs** under `SC_STATUS_VIEW`; PM pre-start approval and PDF extraction dropped; post-start revisions (`BR-027`–`BR-031`) deferred until after Phase 27.
3. **Phase 21.2 Tolerance Read API (`66371cb`):**
   - `TolerancesReadController` (`order/api`):
     - `GET /api/v1/size-cards/{scId}/products/{scProductId}/tolerances` (`@PreAuthorize("@permissions.has('SC_STATUS_VIEW')")`)
     - `GET /api/v1/piece-operations/{pieceOperationId}/tolerances` (`@PreAuthorize("@permissions.has('SC_STATUS_VIEW')")`)
   - `TolerancesReadService` & `TolerancesReadMapper` (`order/internal/application`).
   - `JdbcOrderRepository` (`order/internal/infrastructure`): 5 fixed-query-count methods (`<= 3` SQL statements for product tolerances; `<= 2` SQL statements for piece-operation tolerances).
   - Verified in this audit: `TolerancesReadMapperTests`, `TolerancesReadServiceTests`, `TolerancesReadControllerSecurityTests`, and `ModuleBoundaryTests` all pass offline.

---

## 3. What Is Currently Under Development / Pending

- **Phase 21.3 Gate Verification (Pending):**
  - `TolerancesReadIntegrationTests` and `TolerancesReadVolumeTests` are written in `backend/src/test/java/com/velan/production/order/internal/application/` but have **not yet been executed against Neon PostgreSQL** (`REQUIRE_DB_TESTS=true`).
  - Gate report (`docs/phase-21/21.3-phase-21-gate-report.md`) and `MASTER_PHASE_LIST.md` close-out update are pending.

---

## 4. Dependencies & Completion Criteria

- **Dependencies:**
  - Neon PostgreSQL isolated test schema connectivity (`REQUIRE_DB_TESTS=true`).
  - Phase 17 (`V025` dynamic values), Phase 19 (`V028` `pieces` & `piece_operations`), Phase 20 (`V029` drawings).
- **Expected Completion Criteria for Phase 21:**
  1. `TolerancesReadIntegrationTests`, `TolerancesReadVolumeTests`, and Step 0 regression suites pass on isolated Neon schemas (`0` failures, `0` skipped).
  2. Gate report published and Phase 21 marked `DONE` in `MASTER_PHASE_LIST.md`.
  3. Post-start tolerance revisions (`BR-027`–`BR-031`) tracked as a post-Phase-27 backlog item.
