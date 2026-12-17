-- Operation Families for grouping parameters
CREATE TABLE IF NOT EXISTS operation_families (
    id         UUID PRIMARY KEY,
    code       VARCHAR(64) NOT NULL UNIQUE,
    name       VARCHAR(150) NOT NULL,
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO operation_families (id, code, name, active)
VALUES ('44444444-4444-4444-8444-444444444401', 'GENERAL', 'General', TRUE)
ON CONFLICT (code) DO NOTHING;

ALTER TABLE parameters
    ADD COLUMN IF NOT EXISTS operation_family_id UUID NULL REFERENCES operation_families(id) ON DELETE SET NULL;
