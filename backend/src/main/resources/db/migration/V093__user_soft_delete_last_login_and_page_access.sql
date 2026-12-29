-- Users & Access Control module: soft delete, last login tracking, and per-page access overrides

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS deleted_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS last_login_at TIMESTAMPTZ NULL;

CREATE INDEX IF NOT EXISTS idx_users_active_not_deleted
    ON users (active) WHERE deleted_at IS NULL;

CREATE TABLE IF NOT EXISTS user_page_access (
    id           UUID PRIMARY KEY,
    user_id      UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    page_key     VARCHAR(64) NOT NULL,
    access_level VARCHAR(16) NOT NULL CHECK (access_level IN ('FULL_ACCESS', 'VIEW', 'DENY')),
    reason       VARCHAR(255) NULL,
    updated_by   UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_user_page_access UNIQUE (user_id, page_key)
);

CREATE INDEX IF NOT EXISTS idx_user_page_access_user_id ON user_page_access (user_id);
