-- ============================================================================
-- V6: Create submissions and core integrity constraints
-- Note: Composite FK to tie_break_questions(id, question_id) is added in V11
--       after V9 creates the Super Over tables.
-- ============================================================================

CREATE TABLE submissions (
    id                    UUID        NOT NULL,
    team_id               UUID        NOT NULL,
    question_id           UUID        NOT NULL,
    selected_option_id    UUID        NOT NULL,
    round_id              UUID        NULL,
    tie_break_question_id UUID        NULL,
    submitted_at          TIMESTAMPTZ NOT NULL,
    is_correct            BOOLEAN     NOT NULL,
    points_awarded        INTEGER     NOT NULL,
    created_at            TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_submissions PRIMARY KEY (id),
    CONSTRAINT fk_submissions_team FOREIGN KEY (team_id) REFERENCES teams (id),
    CONSTRAINT fk_submissions_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT fk_submissions_round FOREIGN KEY (round_id) REFERENCES rounds (id),
    CONSTRAINT fk_submissions_question_option
        FOREIGN KEY (question_id, selected_option_id)
        REFERENCES question_options (question_id, id),
    CONSTRAINT fk_submissions_round_question
        FOREIGN KEY (round_id, question_id)
        REFERENCES questions (round_id, id),
    CONSTRAINT chk_submissions_context CHECK (
        (round_id IS NOT NULL AND tie_break_question_id IS NULL)
        OR
        (round_id IS NULL AND tie_break_question_id IS NOT NULL)
    ),
    CONSTRAINT uq_submissions_team_question UNIQUE (team_id, question_id),
    CONSTRAINT chk_submissions_points_nonnegative CHECK (points_awarded >= 0),
    CONSTRAINT chk_submissions_score_consistency CHECK (
        (is_correct = FALSE AND points_awarded = 0)
        OR
        (is_correct = TRUE AND points_awarded > 0)
    ),
    CONSTRAINT uq_submissions_id_team_round UNIQUE (id, team_id, round_id)
);
