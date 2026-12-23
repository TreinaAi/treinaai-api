ALTER TABLE app_user ADD COLUMN is_admin BOOLEAN NOT NULL DEFAULT false;

-- Before invites existed, every account was provisioned by the bootstrap owner.
UPDATE app_user SET is_admin = true;

CREATE TABLE invite_code (
    code_hash CHAR(64) PRIMARY KEY,
    created_by UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    used_by UUID REFERENCES app_user(id) ON DELETE SET NULL,
    failed_attempts INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX invite_code_created_by_idx ON invite_code(created_by);
