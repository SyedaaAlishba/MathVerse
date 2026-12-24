-- ============================================================================
-- V22: Backward-compatible sync from legacy questions.round_id provenance
--      into round_questions assignment. round_questions remains source of truth;
--      questions are independent master records. No rows are removed.
-- ============================================================================

CREATE OR REPLACE FUNCTION fn_sync_round_question_from_legacy_round_id()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.question_scope = 'MAIN' AND NEW.round_id IS NOT NULL THEN
        INSERT INTO round_questions (id, round_id, question_id, created_at)
        VALUES (gen_random_uuid(), NEW.round_id, NEW.id, COALESCE(NEW.created_at, now()))
        ON CONFLICT (round_id, question_id) DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_questions_sync_round_question
    AFTER INSERT ON questions
    FOR EACH ROW
    EXECUTE FUNCTION fn_sync_round_question_from_legacy_round_id();
