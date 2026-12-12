# Change 2026-12-12 (Flexible routing and waiting queue — Phase 52)

**Date:** 2026-12-12  
**Author:** Po (Owner Decision)  
**Scope:** Documentation alignment for **Phase 52 (Flexible routing and waiting queue)** — `NOT STARTED` (to be executed after DB gate 33–37 and before Phase 38).

> [!NOTE]
> **Current Code Behaviour vs. Planned Phase 52 Behaviour:**  
> Current code (Phases 15–37) implements fixed operation routing by `operation_kind` (`IN_HOUSE` vs `VENDOR`), sequential `READY` transitions, and `operator_values` opened/submitted timestamps. All new behaviour described below is **Planned - Phase 52, not built**.

---

## 1. Old Rule vs. New Rule Summary

| Area | Old Rule (Current Code, Phases 15–37) | New Rule (**Planned - Phase 52, not built**) |
|---|---|---|
| **Operation Route** | Fixed by template operation `operation_kind` (`IN_HOUSE` or `VENDOR`). | **R1, R2:** A template defines operations and their order; an operation's type is only the **default route**. Any operation can be done in-house or by a vendor, decided when its turn comes. |
| **Waiting State** | Next operation becomes `READY` (in-house) or `PENDING` (vendor) immediately after previous op passes QC. | **R3:** After the previous step passes QC, a piece is **WAITING** for the next operation (e.g. `M1TR-I` = waiting in the waiting hall for `M1TR`). This is **calculated**, not a template operation. |
| **Scheduling & Queue** | PM daily priority list per operator; `READY` operations appear in operator worklist. | **R4, R5:** The waiting queue can be filtered by operation and is used to schedule jobs. Scheduling a job makes it **PENDING** at that operation, no longer in the waiting hall. |
| **Operator Execution** | Operators see assigned/ready jobs; `opened` / `submitted` timestamps. | **R6:** Operators see **only scheduled jobs**. There are **no Start or Stop actions**. The operator opens the checksheet, enters values, and submits. |
| **Turnaround Time** | Measured from `ready` / `opened` / `submitted` timestamps. | **R7:** Turnaround time = **scheduling to operator submit**. It is **not** machining time. |
| **Vendor Route & RM DC** | `RmDcLineResolver` attempts to match RM DC lines to `VENDOR` operations; DC line items carry operation/process info. | **R8, R9:** Vendor route: DC raised in RM, inwarded in RM, QC values entered in Production, then the piece waits for the next operation. The RM DC has the **process name in the header only**; line items carry no operation name. One DC can cover different products for different processes. Production must **never** decide the operation by parsing free text. |

---

## 2. Confirmed Requirements (R1–R9) — Planned - Phase 52, not built

- **R1.** A template defines the operations and their order. An operation's type is only the default route.
- **R2.** Any operation can be done in-house or by a vendor, decided when its turn comes.
- **R3.** After the previous step passes QC, a piece is **WAITING** for the next operation (example: `"M1TR-I"` = waiting in the waiting hall for `M1TR`). This is calculated, not a template operation.
- **R4.** The waiting queue can be filtered by operation and is used to schedule jobs.
- **R5.** Scheduling a job makes it **PENDING** at that operation, no longer in the waiting hall.
- **R6.** Operators see only scheduled jobs. There are no Start or Stop actions. The operator opens the checksheet, enters values and submits.
- **R7.** Turnaround time = scheduling to operator submit. It is not machining time.
- **R8.** Vendor route: DC raised in RM, inwarded in RM, QC values entered in Production, then the piece waits for the next operation.
- **R9.** The RM DC has the process name in the header only. Line items carry no operation name. One DC can cover different products for different processes. Production must never decide the operation by parsing free text.

---

## 3. Proposed Requirements (Decide in 52.1)

- **P1.** *(Proposed - decide in 52.1)* DC line matching order: (a) pieces marked `"send to vendor"`; (b) else the single operation where enough pieces are waiting; (c) else PM picks from an attention list.
- **P2.** *(Proposed - decide in 52.1)* One vendor trip may cover two operations, with QC values for each.
- **P3.** *(Proposed - decide in 52.1)* For vendor work, QC enters the operation's measurable parameters only.
- **P4.** *(Proposed - decide in 52.1)* QC operations cannot be outsourced.
- **P5.** *(Proposed - decide in 52.1)* Serials are tagged at inward, automatically when the full quantity returns.
- **P6.** *(Proposed - decide in 52.1)* Only PM can mark `"send to vendor"`, and marking is optional.

---

## 4. Open Questions (O1–O2)

- **O1.** Can the PM unschedule or reassign a pending job, and what happens to the timer?
- **O2.** Is "scheduling" the existing PM daily priority assignment, or a separate action?

---

## 5. RM Application Changes Required

To support **R8** and **R9** without free-text parsing in Production, the RM integration contract (`GET /api/integration/vendor-dc` or equivalent) must provide:
- `DC id`
- `DC line id`
- `SC id`
- `rm_item_id`
- `quantity`
- `vendor code`
- `DC number` and `DC date`
- `header process name`
- `line description`
- `received quantity`
- `cancel/delete flag`

---

## 6. Roadmap & Downstream Phase Effects

- **Phase 52 ("Flexible routing and waiting queue"):** Added to `docs/MASTER_PHASE_LIST.md` with status `NOT STARTED`:
  - `52.1` alignment
  - `52.2` route per piece operation
  - `52.3` waiting queue and scheduling
  - `52.4` DC matching and quantity blocking
  - `52.5` develop-only DB tests and gate doc
- **Execution order:** Phases up to 37 → DB gate 33–37 → **Phase 52** → Phase 38 onwards.
- **Effects on downstream phases (NOT STARTED):**
  - **Phase 39 (Dashboard):** Live metrics must include waiting hall counts by operation and turnaround time (scheduling to operator submit).
  - **Phase 40 (Reports and daily 9 AM report):** Reports must reflect waiting queue, flexible in-house/vendor routing, and scheduling-to-submit turnaround.
  - **Phase 41 (Scheduling, targets, bottleneck detection and forecast engine):** Must integrate with the Phase 52 waiting queue and scheduling model.
  - **Phase 43 (Frontend pages per role) & Phase 44 (Frontend and API connection):** All UI screens for Phase 52 (waiting queue, scheduling, "send to vendor" marking, DC attention list) belong to Phases 43/44.
