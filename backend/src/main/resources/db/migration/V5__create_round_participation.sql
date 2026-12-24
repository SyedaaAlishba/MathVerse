-- ============================================================================
-- V5: Create round_participation
-- ============================================================================

CREATE TABLE round_participation (
    id                 UUID        NOT NULL,
    round_id           UUID        NOT NULL,
    team_id            UUID        NOT NULL,
    eligibility_status VARCHAR(20) NOT NULL,
    created_at         TIMESTAMPTZ NOT NULL,
    updated_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_round_participation PRIMARY KEY (id),
    CONSTRAINT fk_round_participation_round FOREIGN KEY (round_id) REFERENCES rounds (id),
    CONSTRAINT fk_round_participation_team FOREIGN KEY (team_id) REFERENCES teams (id),
    CONSTRAINT uq_round_participation_round_team UNIQUE (round_id, team_id),
    CONSTRAINT chk_round_participation_status CHECK (eligibility_status IN ('ELIGIBLE', 'ELIMINATED'))
);
