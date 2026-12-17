# Page 3 — Operations  (`/engineering/operations`)

The master list where every operation is created. Operations are picked into process templates, carry a checklist, belong to a section, and have machines assigned.

## AS-IS
- Frontend: Stitch prototype `frontend/src/stitch/screens/operations.ts:5` (+ `operations_edit.ts`). Fake rows (OP-FB, OP-VGRD, OP-MIL …), toasts only.
- Backend REAL: `OperationController.java:25-92`, `OperationLinkController.java:23-126`.
  - `GET/POST /api/v1/operations`, `PUT /api/v1/operations/{id}`, `PATCH .../status`, `PATCH .../target-days`
  - `GET/POST/DELETE/PUT /api/v1/operations/{opId}/checklists|parameters|machines`
- Tables: `operations`, `operation_checklists`, `operation_parameters`, `operation_machines`.
- Sidebar: ADMIN + DESIGNER only (`navigation.ts:88-115`).

## TO-BE
### List
Columns: code, name, section, checklist, machines (count/names), status. Search, filter by section and status. Button **New Operation** (Admin, PM). Row: Edit, Activate/Deactivate.

### Create/Edit drawer
- Code [G2], Name, **Section** (picker of active sections) [LOCKED: section groups operations], **Checklist** (picker of active checklists) [LOCKED: the operator sees it when running the operation], **Machines** (multi-select of active machines) [LOCKED: machines are assigned to operations here], Status.
- One checklist or several per operation: [ASK] (default recommendation: one).
- Direct operation-to-parameter link (`operation_parameters`): [ASK] (recommended: remove; parameters reach the operator only through the checklist).
- Target days (`PATCH .../target-days`): [ASK] keep or remove, and meaning/use.
- Is Section mandatory: [ASK].
- **[REMOVE]** any operation "kind" such as VENDOR, and any vendor field/link [D11]. Operations are vendor-neutral; in-house vs vendor is chosen later in the waiting hall.
- Show "used in N templates" (read-only).

### Roles
View: all roles. Create/edit/status/links: ADMIN, PM.

### Linking
- The operator checksheet must resolve: operation -> checklist -> ordered parameters (with types/options/units) and show it to the operator. Verify in S8 (read path).
- Process Templates read the list of active operations.
- Design Inputs tolerance sheet matches operations by **name**: operation name must be unique [ASK: enforce unique name].

## Acceptance
1. Create operation with section, checklist, machines; persists after refresh.
2. Inactive operation is not selectable in a template step.
3. No vendor/kind fields.
4. DESIGNER and other roles read only.
5. Operator checksheet shows the checklist of the operation.
