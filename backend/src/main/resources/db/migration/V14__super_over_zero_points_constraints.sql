-- ============================================================================
-- V14: Enforce zero-point scoring for Super Over questions and submissions
-- ============================================================================

ALTER TABLE questions
    DROP CONSTRAINT chk_questions_difficulty_points;

ALTER TABLE questions
    ADD CONSTRAINT chk_questions_difficulty_points CHECK (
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
            AND points = 0
        )
    );

ALTER TABLE submissions
    DROP CONSTRAINT chk_submissions_score_consistency;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_score_consistency CHECK (
        (
            round_id IS NOT NULL
            AND (
                (is_correct = FALSE AND points_awarded = 0)
                OR
                (is_correct = TRUE AND points_awarded > 0)
            )
        )
        OR
        (
            tie_break_question_id IS NOT NULL
            AND points_awarded = 0
        )
    );
