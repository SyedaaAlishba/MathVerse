-- Super Over question-bank rows retain their zero-valued main-score field.
-- Accepted correct Super Over submissions now carry 100 points, isolated in
-- submissions and excluded from score_events / round_scores.

ALTER TABLE submissions
    DROP CONSTRAINT chk_submissions_score_consistency;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_score_consistency CHECK (
        (
            round_id IS NOT NULL
            AND (
                (is_correct = FALSE AND points_awarded = 0)
                OR (is_correct = TRUE AND points_awarded > 0)
            )
        )
        OR
        (
            tie_break_question_id IS NOT NULL
            AND points_awarded IN (0, 100)
        )
    );

CREATE OR REPLACE FUNCTION fn_validate_submission()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_question_scope   VARCHAR(20);
    v_question_points  INTEGER;
    v_question_round   UUID;
    v_option_correct   BOOLEAN;
    v_tie_break_id     UUID;
    v_is_participant   BOOLEAN;
    v_expected_points  INTEGER;
BEGIN
    SELECT q.question_scope, q.points, q.round_id
      INTO v_question_scope, v_question_points, v_question_round
      FROM questions q
     WHERE q.id = NEW.question_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Referenced question % does not exist', NEW.question_id;
    END IF;

    SELECT qo.is_correct
      INTO v_option_correct
      FROM question_options qo
     WHERE qo.id = NEW.selected_option_id
       AND qo.question_id = NEW.question_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Selected option % does not belong to question %',
            NEW.selected_option_id, NEW.question_id;
    END IF;

    IF NEW.is_correct IS DISTINCT FROM v_option_correct THEN
        RAISE EXCEPTION 'Submission is_correct (%) must match selected option is_correct (%)',
            NEW.is_correct, v_option_correct;
    END IF;

    v_expected_points := CASE
        WHEN NEW.round_id IS NULL AND NEW.tie_break_question_id IS NOT NULL THEN 100
        ELSE v_question_points
    END;

    IF NEW.is_correct = TRUE AND NEW.points_awarded <> v_expected_points THEN
        RAISE EXCEPTION 'Correct submission points_awarded (%) must equal expected points (%)',
            NEW.points_awarded, v_expected_points;
    END IF;

    IF NEW.is_correct = FALSE AND NEW.points_awarded <> 0 THEN
        RAISE EXCEPTION 'Incorrect submission points_awarded (%) must be 0',
            NEW.points_awarded;
    END IF;

    IF NEW.round_id IS NOT NULL THEN
        IF v_question_scope <> 'MAIN' THEN
            RAISE EXCEPTION 'Main-round submission must reference a MAIN scope question (found %)',
                v_question_scope;
        END IF;

        IF v_question_round IS DISTINCT FROM NEW.round_id THEN
            RAISE EXCEPTION 'Question % does not belong to round %',
                NEW.question_id, NEW.round_id;
        END IF;
    ELSE
        IF v_question_scope <> 'SUPER_OVER' OR v_question_round IS NOT NULL THEN
            RAISE EXCEPTION 'Super Over submission must reference a SUPER_OVER question with NULL round_id';
        END IF;

        SELECT tbq.tie_break_id
          INTO v_tie_break_id
          FROM tie_break_questions tbq
         WHERE tbq.id = NEW.tie_break_question_id
           AND tbq.question_id = NEW.question_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Super Over question slot % does not match question %',
                NEW.tie_break_question_id, NEW.question_id;
        END IF;

        SELECT EXISTS (
            SELECT 1
              FROM tie_break_participants tbp
             WHERE tbp.tie_break_id = v_tie_break_id
               AND tbp.team_id = NEW.team_id
        ) INTO v_is_participant;

        IF NOT v_is_participant THEN
            RAISE EXCEPTION 'Team % is not a registered participant in tie_break %',
                NEW.team_id, v_tie_break_id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$;
