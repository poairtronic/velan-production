# End-to-End Production Process Flow (Source-Code Verified)

**Audit Date:** 2026-12-07  
**Purpose:** Maps the intended 10-step Velan Production business flow against actual source-code implementation in `velan-production/backend`.

---

## 1. End-to-End Production Business Process Flowchart

```mermaid
flowchart TD
    classDef done fill:#dcfce7,stroke:#16a34a,color:#14532d,stroke-width:2px
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12,stroke-width:2px
    classDef inprog fill:#dbeafe,stroke:#2563eb,color:#1e3a8a,stroke-width:2px
    classDef planned fill:#f1f5f9,stroke:#64748b,color:#334155,stroke-dasharray: 5 5

    S1["Step 1: RM / Manual Intake\nPO -> SC -> Products (Set split hm/lm, 16-cap)\nPhases 13, 16, 18"]:::done
    S2["Step 2: Process Template Selection\nSelect product & template, snapshot steps & params\nPhases 15, 16"]:::done
    S3["Step 3: Designer Uploads\nDrawings PDF/PNG/JPG (R2/Local) + 6-Col Dynamic Tolerance .xlsx\nPhases 17, 20 (20.7 Live R2 pending)"]:::partial
    S4["Step 4: Dynamic Tolerance\nStatic vs Dynamic (min/target/max) per step; Read API built\nPhase 21.2 (21.3 Neon gate pending; Revisions deferred)"]:::inprog
    S4b["Step 4b: Start Production & Piece Generation\nSC DRAFT_INTAKE -> ACTIVE, generate serial pieces & ops\nPhase 19"]:::done
    S5["Step 5: Material Readiness Gate\nRM material issue check & PM manual override\nPhase 22 (Stubs + AWAITING_MATERIAL enum only)"]:::planned
    S6["Step 6: PM Scheduling & Priority\nDaily priority list, work assignment, calendar\nPhases 23, 24, 41"]:::planned
    S7["Step 7: Operator Execution\nWorklist, start op, checklist, bulk measurements\nPhases 25, 26"]:::planned
    S8["Step 8: Independent Blind QC\nQC inspection, tolerance check, accept/flag\nPhases 27, 28"]:::planned
    S9["Step 9: Rework, Rejection & ECR\nExtra op, rewind, scrap & replacement piece, ECR outbox\nPhases 29, 30, 31, 32"]:::planned
    S9v["Step 9b: Vendor Outsourced Operations\nManual & RM vendor DC tracking\nPhases 34, 35"]:::planned

    subgraph S10["Step 10: Completion & Dispatch Lifecycle (Phase 36 — Planned)"]
        C1["Building (Pieces ACTIVE / IN_PROGRESS)"]:::done
        C2["Production Complete"]:::planned
        C3["Final QC Passed"]:::planned
        C4["Packing Confirmed (PACKED)"]:::planned
        C5["Dispatch Pending"]:::planned
        C6["Dispatch Confirmed"]:::planned
        C7["Delivered (SC DELIVERED)"]:::planned
        C1 --> C2 --> C3 --> C4 --> C5 --> C6 --> C7
    end

    S1 --> S2 --> S3 --> S4 --> S4b --> S5 --> S6 --> S7 --> S8 --> S9 --> S10
    S7 --> S9v --> S8

    subgraph Legend
        LD["COMPLETED (Backend Verified)"]:::done
        LP["PARTIALLY COMPLETED"]:::partial
        LI["IN PROGRESS"]:::inprog
        LPL["PLANNED (Not Implemented)"]:::planned
    end
```

---

## 2. Step-by-Step Verification Against Business Requirements

| Step | Business Requirement | Actual Implementation Status | Source-Code Evidence & Gaps |
| :--- | :--- | :--- | :--- |
| **Step 1 – RM & Manual Intake** | Receive PO -> SC -> Products hierarchy (`PO 120 -> SC 002 -> APG, SRG, Jig Feet`); Set split (`hm`/`lm`); deduplication & revisions | **COMPLETED (Backend)** | `PurchaseOrderController`, `SizeCardController`, `SizeCardProductController` (Phase 16); `RmPollingScheduler`, `RmScIntakeWorker`, `RmIntakeController`, `RmAttentionController`, `RmRevisionController` (Phases 13 & 18). Frontend UI not built. |
| **Step 2 – Process Template Selection** | Select product -> select process template -> submit assignment | **COMPLETED (Backend)** | `ProcessTemplateController`, `ProductTemplateSelectionController`, `TemplateSelectionService`, `ProductTemplateSnapshotService` snapshot `sc_product_template_steps` and `sc_product_step_parameters` (Phases 15 & 16). |
| **Step 3 – Designer Workflow** | Upload technical drawings, supporting docs, and product-specific tolerance Excel per SC & product | **PARTIALLY COMPLETED** | Drawings upload/replace/delete/download via `DrawingController` + `R2FileStoragePort` (Phase 20; `20.7` live R2 smoke test pending). 6-column Dynamic Interval Values `.xlsx` import via `DynamicValuesImportController` (Phase 17). |
| **Step 4 – Dynamic Tolerance** | Store static template params vs dynamic product-specific `min`/`target`/`max` values; revisions | **IN PROGRESS** | `sc_product_step_parameters` & `sc_product_dynamic_values` populated in Phase 17. Phase `21.2` added read APIs (`TolerancesReadController`). Phase `21.3` Neon gate pending. PM pre-start approval & PDF extraction dropped (`Q21-1`/`Q21-2`); post-start revisions deferred after Phase 27 (`Q21-3`). |
| **Step 4b – Start & Piece Gen** | Start SC production & generate serialized pieces + piece operations | **COMPLETED (Backend)** | `SizeCardService.start` -> `PieceGenerationService` creates `pieces` and `piece_operations` in 500-row batches (Phase 19). |
| **Step 5 – Material Readiness** | RM material issue controls readiness; block unauthorized execution | **NOT STARTED** | Only `MaterialIssueGate` interface + `Disabled`/`Fake`/`LiveMaterialIssueGate` stubs and `PieceStatus.AWAITING_MATERIAL` exist. No gate check or PM manual override endpoint exists. |
| **Step 6 – PM Scheduling** | Daily priority, calendar scheduling, operation controls | **NOT STARTED** | No `daily_priority`, `work_assignments`, `schedules`, or PM operation control endpoints exist (Phases 23, 24, 33, 41). |
| **Step 7 – Operator Execution** | Operator worklist, start op, checklist, bulk measurement entry | **NOT STARTED** | `pieces`, `piece_operations`, `operator_values` tables exist (`V007`), `execution` module has only `MachineController` + enums. Zero operator execution endpoints. |
| **Step 8 – QC** | Blind QC inspection, tolerance compliance, accept/reject | **NOT STARTED** | `qc_inspections` and `measurement_values` tables exist (`V008`), `quality` module has only 2 enums. Zero QC endpoints. |
| **Step 9 – Rework & Rejection** | Extra process, rewind, scrap & replacement piece, ECR notification | **NOT STARTED** | `qc_exceptions`, `pm_dispositions`, `piece_replacement_lineage` tables exist (`V009`), `qcexception` has 4 enums. Phase 14 `EcrOutboxDispatcher` is ready, but no exception producer exists. |
| **Step 10 – Completion & Dispatch** | `Building -> Production Complete -> Final QC Passed -> Packing Confirmed -> Dispatch Pending -> Dispatch Confirmed -> Delivered` | **NOT STARTED** | `sc_archive_summary` table exists (`V005`), `PieceStatus.PACKED` and `SizeCardStatus.DELIVERED` enums exist, but no completion engine or dispatch workflow exists (Phase 36). |
