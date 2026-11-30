-- Phase 12.3: Case-insensitive unique code indexes for master-data tables (empty or seed-only)

CREATE UNIQUE INDEX uq_units_code_lower ON units (LOWER(code));
CREATE UNIQUE INDEX uq_parameters_code_lower ON parameters (LOWER(code));
CREATE UNIQUE INDEX uq_checklists_code_lower ON checklists (LOWER(code));
CREATE UNIQUE INDEX uq_operations_code_lower ON operations (LOWER(code));
CREATE UNIQUE INDEX uq_machines_code_lower ON machines (LOWER(code));
CREATE UNIQUE INDEX uq_vendors_code_lower ON vendors (LOWER(code));
