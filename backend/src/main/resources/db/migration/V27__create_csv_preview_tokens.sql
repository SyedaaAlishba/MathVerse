-- ============================================================================
-- V27: Persisted CSV preview-token lifecycle
-- ============================================================================
-- Tracks each issued CSV preview token server-side so confirmation can verify
-- the exact preview, acting admin, scope/competition, file binding, expiry,
-- supersession by a newer preview, and one-time consumption. Only a SHA-256
-- hash of the signed token is stored; the raw token is never persisted.
-- Existing competition/question/team data is untouched.
-- ============================================================================

CREATE TABLE csv_preview_tokens (
    id             UUID        NOT NULL,
    token_hash     VARCHAR(64) NOT NULL,
    scope          VARCHAR(40) NOT NULL,
    admin_id       UUID        NOT NULL,
    competition_id UUID        NULL,
    binding_hash   VARCHAR(64) NOT NULL,
    expires_at     TIMESTAMPTZ NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    invalidated_at TIMESTAMPTZ NULL,
    consumed_at    TIMESTAMPTZ NULL,
    CONSTRAINT pk_csv_preview_tokens PRIMARY KEY (id),
    CONSTRAINT uq_csv_preview_tokens_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_csv_preview_tokens_admin
        FOREIGN KEY (admin_id) REFERENCES admin_users (id) ON DELETE CASCADE,
    CONSTRAINT fk_csv_preview_tokens_competition
        FOREIGN KEY (competition_id) REFERENCES competitions (id) ON DELETE CASCADE,
    CONSTRAINT chk_csv_preview_tokens_scope
        CHECK (scope IN ('QUESTION_IMPORT', 'TEAM_IMPORT')),
    CONSTRAINT chk_csv_preview_tokens_lifecycle
        CHECK (NOT (invalidated_at IS NOT NULL AND consumed_at IS NOT NULL))
);

CREATE INDEX idx_csv_preview_tokens_active
    ON csv_preview_tokens (scope, admin_id, competition_id)
    WHERE invalidated_at IS NULL AND consumed_at IS NULL;

CREATE INDEX idx_csv_preview_tokens_expires_at
    ON csv_preview_tokens (expires_at);

-- Least-privilege runtime DML for the application role, matching V23/V24.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_app') THEN
        GRANT SELECT, INSERT, UPDATE ON TABLE csv_preview_tokens TO mathverse_app;
    END IF;
END
$$;
