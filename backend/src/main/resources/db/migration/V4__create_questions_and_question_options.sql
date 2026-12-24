-- ============================================================================
-- V4: Create questions and question_options
-- ============================================================================

CREATE TABLE questions (
    id             UUID         NOT NULL,
    round_id       UUID         NULL,
    question_scope VARCHAR(20)  NOT NULL,
    question_text  TEXT         NOT NULL,
    content_format VARCHAR(20)  NOT NULL,
    media_url      TEXT         NULL,
    media_alt_text VARCHAR(500) NULL,
    difficulty     VARCHAR(20)  NOT NULL,
    points         INTEGER      NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    created_by     UUID         NULL,
    updated_by     UUID         NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    updated_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_questions PRIMARY KEY (id),
    CONSTRAINT fk_questions_round FOREIGN KEY (round_id) REFERENCES rounds (id),
    CONSTRAINT fk_questions_created_by FOREIGN KEY (created_by) REFERENCES admin_users (id),
    CONSTRAINT fk_questions_updated_by FOREIGN KEY (updated_by) REFERENCES admin_users (id),
    CONSTRAINT uq_questions_round_id_id UNIQUE (round_id, id),
    CONSTRAINT chk_questions_scope CHECK (question_scope IN ('MAIN', 'SUPER_OVER')),
    CONSTRAINT chk_questions_content_format CHECK (content_format IN ('PLAIN_TEXT', 'MARKDOWN', 'LATEX')),
    CONSTRAINT chk_questions_difficulty CHECK (difficulty IN ('EASY', 'MEDIUM', 'HARD')),
    CONSTRAINT chk_questions_status CHECK (status IN ('DRAFT', 'READY', 'PUBLISHED', 'ARCHIVED')),
    CONSTRAINT chk_questions_scope_round CHECK (
        (question_scope = 'MAIN' AND round_id IS NOT NULL)
        OR
        (question_scope = 'SUPER_OVER' AND round_id IS NULL)
    ),
    CONSTRAINT chk_questions_difficulty_points CHECK (
        (
            question_scope = 'MAIN'
            AND (
                (difficulty = 'EASY' AND points = 100)
                OR (difficulty = 'MEDIUM' AND points = 150)
                OR (difficulty = 'HARD' AND points = 200)
            )
        )
        OR
        (
            question_scope = 'SUPER_OVER'
            AND difficulty = 'HARD'
            AND points > 0
        )
    )
);

CREATE TABLE question_options (
    id             UUID         NOT NULL,
    question_id    UUID         NOT NULL,
    option_label   CHAR(1)      NOT NULL,
    option_text    TEXT         NOT NULL,
    content_format VARCHAR(20)  NOT NULL,
    media_url      TEXT         NULL,
    media_alt_text VARCHAR(500) NULL,
    is_correct     BOOLEAN      NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_question_options PRIMARY KEY (id),
    CONSTRAINT fk_question_options_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT chk_question_options_label CHECK (option_label IN ('A', 'B', 'C', 'D')),
    CONSTRAINT chk_question_options_content_format CHECK (content_format IN ('PLAIN_TEXT', 'MARKDOWN', 'LATEX')),
    CONSTRAINT uq_question_options_question_label UNIQUE (question_id, option_label),
    CONSTRAINT uq_question_options_question_id_id UNIQUE (question_id, id)
);
