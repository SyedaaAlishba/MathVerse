-- ============================================================================
-- V9: Create tie_breaks, tie_break_questions, and tie_break_participants
-- ============================================================================

CREATE TABLE tie_breaks (
    id                         UUID        NOT NULL,
    competition_id             UUID        NOT NULL,
    status                     VARCHAR(20) NOT NULL,
    current_question_number    SMALLINT    NOT NULL,
    started_at                 TIMESTAMPTZ NULL,
    deadline_at                TIMESTAMPTZ NULL,
    paused_at                  TIMESTAMPTZ NULL,
    remaining_seconds_at_pause INTEGER     NULL,
    closed_at                  TIMESTAMPTZ NULL,
    winner_team_id             UUID        NULL,
    resolution_note            TEXT        NULL,
    created_at                 TIMESTAMPTZ NOT NULL,
    updated_at                 TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_tie_breaks PRIMARY KEY (id),
    CONSTRAINT fk_tie_breaks_competition FOREIGN KEY (competition_id) REFERENCES competitions (id),
    CONSTRAINT fk_tie_breaks_winner_team FOREIGN KEY (winner_team_id) REFERENCES teams (id),
    CONSTRAINT chk_tie_breaks_status CHECK (
        status IN ('READY', 'ACTIVE', 'PAUSED', 'COMPLETED', 'UNRESOLVED')
    ),
    CONSTRAINT chk_tie_breaks_question_number_range CHECK (
        current_question_number BETWEEN 0 AND 5
    ),
    CONSTRAINT chk_tie_breaks_active_question_number CHECK (
        status NOT IN ('ACTIVE', 'PAUSED') OR (current_question_number BETWEEN 1 AND 5)
    ),
    CONSTRAINT chk_tie_breaks_remaining_seconds_nonnegative CHECK (
        remaining_seconds_at_pause IS NULL OR remaining_seconds_at_pause >= 0
    ),
    CONSTRAINT chk_tie_breaks_active_timestamps CHECK (
        status <> 'ACTIVE' OR (started_at IS NOT NULL AND deadline_at IS NOT NULL)
    ),
    CONSTRAINT chk_tie_breaks_pause_fields CHECK (
        (status = 'PAUSED' AND paused_at IS NOT NULL AND remaining_seconds_at_pause IS NOT NULL)
        OR
        (status <> 'PAUSED' AND paused_at IS NULL AND remaining_seconds_at_pause IS NULL)
    ),
    CONSTRAINT chk_tie_breaks_winner_consistency CHECK (
        (status = 'COMPLETED' AND winner_team_id IS NOT NULL)
        OR (status IN ('READY', 'ACTIVE', 'PAUSED') AND winner_team_id IS NULL)
        OR (status = 'UNRESOLVED')
    )
);

CREATE TABLE tie_break_questions (
    id               UUID        NOT NULL,
    tie_break_id     UUID        NOT NULL,
    question_id      UUID        NOT NULL,
    question_number  SMALLINT    NOT NULL,
    duration_seconds INTEGER     NOT NULL,
    started_at       TIMESTAMPTZ NULL,
    deadline_at      TIMESTAMPTZ NULL,
    closed_at        TIMESTAMPTZ NULL,
    created_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_tie_break_questions PRIMARY KEY (id),
    CONSTRAINT fk_tie_break_questions_tie_break FOREIGN KEY (tie_break_id) REFERENCES tie_breaks (id),
    CONSTRAINT fk_tie_break_questions_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT uq_tie_break_questions_tie_break_number UNIQUE (tie_break_id, question_number),
    CONSTRAINT uq_tie_break_questions_tie_break_question UNIQUE (tie_break_id, question_id),
    CONSTRAINT uq_tie_break_questions_id_question UNIQUE (id, question_id),
    CONSTRAINT chk_tie_break_questions_number CHECK (question_number BETWEEN 1 AND 5),
    CONSTRAINT chk_tie_break_questions_duration CHECK (duration_seconds > 0)
);

CREATE TABLE tie_break_participants (
    id           UUID        NOT NULL,
    tie_break_id UUID        NOT NULL,
    team_id      UUID        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_tie_break_participants PRIMARY KEY (id),
    CONSTRAINT fk_tie_break_participants_tie_break FOREIGN KEY (tie_break_id) REFERENCES tie_breaks (id),
    CONSTRAINT fk_tie_break_participants_team FOREIGN KEY (team_id) REFERENCES teams (id),
    CONSTRAINT uq_tie_break_participants_tie_break_team UNIQUE (tie_break_id, team_id)
);
