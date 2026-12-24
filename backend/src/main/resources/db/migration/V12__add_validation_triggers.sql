-- ============================================================================
-- V12: Add mandatory validation and immutability database triggers
-- ============================================================================

-- 1. Validate submissions against question scope, option correctness, points,
--    and Super Over participant membership.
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

    IF NEW.is_correct = TRUE AND NEW.points_awarded <> v_question_points THEN
        RAISE EXCEPTION 'Correct submission points_awarded (%) must equal question points (%)',
            NEW.points_awarded, v_question_points;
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

CREATE TRIGGER trg_submissions_validate_insert
    BEFORE INSERT ON submissions
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_submission();

-- 2. Enforce submission immutability (accepted submissions cannot be altered or deleted)
CREATE OR REPLACE FUNCTION fn_prevent_submission_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'Accepted submissions are immutable and cannot be %d', LOWER(TG_OP);
END;
$$;

CREATE TRIGGER trg_submissions_immutable
    BEFORE UPDATE OR DELETE ON submissions
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_submission_mutation();

-- 3. Validate score_events against the referenced main-round submission
CREATE OR REPLACE FUNCTION fn_validate_score_event()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_sub_team_id       UUID;
    v_sub_round_id      UUID;
    v_sub_tbq_id        UUID;
    v_sub_is_correct    BOOLEAN;
    v_sub_points        INTEGER;
    v_question_scope    VARCHAR(20);
BEGIN
    SELECT s.team_id, s.round_id, s.tie_break_question_id, s.is_correct, s.points_awarded, q.question_scope
      INTO v_sub_team_id, v_sub_round_id, v_sub_tbq_id, v_sub_is_correct, v_sub_points, v_question_scope
      FROM submissions s
      JOIN questions q ON q.id = s.question_id
     WHERE s.id = NEW.submission_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Referenced submission % does not exist', NEW.submission_id;
    END IF;

    IF v_sub_round_id IS NULL OR v_sub_tbq_id IS NOT NULL OR v_question_scope <> 'MAIN' THEN
        RAISE EXCEPTION 'Score events can only reference main-round submissions (submission %)',
            NEW.submission_id;
    END IF;

    IF v_sub_is_correct IS DISTINCT FROM TRUE THEN
        RAISE EXCEPTION 'Score events can only be created for correct submissions (submission %)',
            NEW.submission_id;
    END IF;

    IF v_sub_team_id IS DISTINCT FROM NEW.team_id OR v_sub_round_id IS DISTINCT FROM NEW.round_id THEN
        RAISE EXCEPTION 'Score event team/round does not match submission %', NEW.submission_id;
    END IF;

    IF v_sub_points IS DISTINCT FROM NEW.points_awarded THEN
        RAISE EXCEPTION 'Score event points_awarded (%) must match submission points_awarded (%)',
            NEW.points_awarded, v_sub_points;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_score_events_validate_insert
    BEFORE INSERT ON score_events
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_score_event();

-- 4. Enforce score_events immutability
CREATE OR REPLACE FUNCTION fn_prevent_score_event_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'Score events are immutable and cannot be %d', LOWER(TG_OP);
END;
$$;

CREATE TRIGGER trg_score_events_immutable
    BEFORE UPDATE OR DELETE ON score_events
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_score_event_mutation();

-- 5. Validate that tie_break_questions reference only SUPER_OVER questions
CREATE OR REPLACE FUNCTION fn_validate_tie_break_question_scope()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_question_scope VARCHAR(20);
BEGIN
    SELECT q.question_scope
      INTO v_question_scope
      FROM questions q
     WHERE q.id = NEW.question_id;

    IF NOT FOUND OR v_question_scope <> 'SUPER_OVER' THEN
        RAISE EXCEPTION 'tie_break_questions must reference a question with question_scope = SUPER_OVER';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_tie_break_questions_validate_scope
    BEFORE INSERT OR UPDATE ON tie_break_questions
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_tie_break_question_scope();

-- 6. Enforce audit_logs append-only semantics
CREATE OR REPLACE FUNCTION fn_prevent_audit_log_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'Audit logs are append-only and cannot be %d', LOWER(TG_OP);
END;
$$;

CREATE TRIGGER trg_audit_logs_append_only
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_audit_log_mutation();
