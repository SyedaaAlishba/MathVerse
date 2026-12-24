-- ============================================================================
-- V8: Create qualifications
-- ============================================================================

CREATE TABLE qualifications (
    id                UUID        NOT NULL,
    round_id          UUID        NOT NULL,
    team_id           UUID        NOT NULL,
    cumulative_points INTEGER     NOT NULL,
    required_points   INTEGER     NOT NULL,
    qualified         BOOLEAN     NOT NULL,
    verified_by       UUID        NOT NULL,
    verified_at       TIMESTAMPTZ NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_qualifications PRIMARY KEY (id),
    CONSTRAINT fk_qualifications_round FOREIGN KEY (round_id) REFERENCES rounds (id),
    CONSTRAINT fk_qualifications_team FOREIGN KEY (team_id) REFERENCES teams (id),
    CONSTRAINT fk_qualifications_verified_by FOREIGN KEY (verified_by) REFERENCES admin_users (id),
    CONSTRAINT uq_qualifications_round_team UNIQUE (round_id, team_id),
    CONSTRAINT chk_qualifications_cumulative_points_nonnegative CHECK (cumulative_points >= 0),
    CONSTRAINT chk_qualifications_required_points_positive CHECK (required_points > 0),
    CONSTRAINT chk_qualifications_threshold CHECK (qualified = (cumulative_points >= required_points))
);
