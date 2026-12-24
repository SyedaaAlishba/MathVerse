-- ============================================================================
-- V10: Create audit_logs
-- ============================================================================

CREATE TABLE audit_logs (
    id             UUID         NOT NULL,
    actor_admin_id UUID         NULL,
    actor_team_id  UUID         NULL,
    action         VARCHAR(100) NOT NULL,
    entity_type    VARCHAR(50)  NOT NULL,
    entity_id      UUID         NULL,
    details        JSONB        NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_audit_logs PRIMARY KEY (id),
    CONSTRAINT fk_audit_logs_actor_admin FOREIGN KEY (actor_admin_id) REFERENCES admin_users (id),
    CONSTRAINT fk_audit_logs_actor_team FOREIGN KEY (actor_team_id) REFERENCES teams (id),
    CONSTRAINT chk_audit_logs_single_actor CHECK (
        NOT (actor_admin_id IS NOT NULL AND actor_team_id IS NOT NULL)
    )
);
