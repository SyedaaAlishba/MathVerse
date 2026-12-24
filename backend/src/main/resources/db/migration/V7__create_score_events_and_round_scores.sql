-- ============================================================================
-- V7: Create score_events and round_scores
-- ============================================================================

CREATE TABLE score_events (
    id             UUID        NOT NULL,
    submission_id  UUID        NOT NULL,
    team_id        UUID        NOT NULL,
    round_id       UUID        NOT NULL,
    points_awarded INTEGER     NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_score_events PRIMARY KEY (id),
    CONSTRAINT uq_score_events_submission_id UNIQUE (submission_id),
    CONSTRAINT fk_score_events_submission
        FOREIGN KEY (submission_id, team_id, round_id)
        REFERENCES submissions (id, team_id, round_id),
    CONSTRAINT fk_score_events_team FOREIGN KEY (team_id) REFERENCES teams (id),
    CONSTRAINT fk_score_events_round FOREIGN KEY (round_id) REFERENCES rounds (id),
    CONSTRAINT chk_score_events_points_positive CHECK (points_awarded > 0)
);

CREATE TABLE round_scores (
    id                UUID        NOT NULL,
    round_id          UUID        NOT NULL,
    team_id           UUID        NOT NULL,
    total_points      INTEGER     NOT NULL,
    correct_answers   INTEGER     NOT NULL,
    submitted_answers INTEGER     NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_round_scores PRIMARY KEY (id),
    CONSTRAINT fk_round_scores_round FOREIGN KEY (round_id) REFERENCES rounds (id),
    CONSTRAINT fk_round_scores_team FOREIGN KEY (team_id) REFERENCES teams (id),
    CONSTRAINT uq_round_scores_round_team UNIQUE (round_id, team_id),
    CONSTRAINT chk_round_scores_total_points_nonnegative CHECK (total_points >= 0),
    CONSTRAINT chk_round_scores_correct_answers_nonnegative CHECK (correct_answers >= 0),
    CONSTRAINT chk_round_scores_submitted_answers_nonnegative CHECK (submitted_answers >= 0),
    CONSTRAINT chk_round_scores_correct_lte_submitted CHECK (correct_answers <= submitted_answers)
);
