-- ============================================================================
-- V21: Competition lifecycle (ARCHIVED) + flexible creation + permanent
--      competition-scoped deletion; questions/teams remain independent master
--      records. Questions are assigned to rounds per competition via
--      round_questions instead of being bound permanently to one round.
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 1. Competition status: add ARCHIVED (keep every existing value + history)
-- ---------------------------------------------------------------------------
ALTER TABLE competitions DROP CONSTRAINT chk_competitions_status;
ALTER TABLE competitions
    ADD CONSTRAINT chk_competitions_status
    CHECK (status IN ('NOT_STARTED', 'ACTIVE', 'COMPLETED', 'ARCHIVED'));

-- ---------------------------------------------------------------------------
-- 2. Explicit per-competition team membership
-- ---------------------------------------------------------------------------
CREATE TABLE competition_teams (
    id             UUID        NOT NULL,
    competition_id UUID        NOT NULL,
    team_id        UUID        NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_competition_teams PRIMARY KEY (id),
    CONSTRAINT fk_competition_teams_competition FOREIGN KEY (competition_id) REFERENCES competitions (id),
    CONSTRAINT fk_competition_teams_team FOREIGN KEY (team_id) REFERENCES teams (id),
    CONSTRAINT uq_competition_teams_competition_team UNIQUE (competition_id, team_id)
);

CREATE INDEX idx_competition_teams_team ON competition_teams (team_id);

-- Backfill membership from proven historical participation (nothing invented).
INSERT INTO competition_teams (id, competition_id, team_id, created_at)
SELECT gen_random_uuid(), r.competition_id, rp.team_id, MIN(rp.created_at)
FROM round_participation rp
JOIN rounds r ON r.id = rp.round_id
GROUP BY r.competition_id, rp.team_id
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- 3. Question assignments per round (questions are shared master records)
-- ---------------------------------------------------------------------------
CREATE TABLE round_questions (
    id          UUID        NOT NULL,
    round_id    UUID        NOT NULL,
    question_id UUID        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_round_questions PRIMARY KEY (id),
    CONSTRAINT fk_round_questions_round FOREIGN KEY (round_id) REFERENCES rounds (id),
    CONSTRAINT fk_round_questions_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT uq_round_questions_round_question UNIQUE (round_id, question_id)
);

CREATE INDEX idx_round_questions_question ON round_questions (question_id);

-- Backfill assignments from legacy questions.round_id.
INSERT INTO round_questions (id, round_id, question_id, created_at)
SELECT gen_random_uuid(), q.round_id, q.id, q.created_at
FROM questions q
WHERE q.question_scope = 'MAIN' AND q.round_id IS NOT NULL
ON CONFLICT DO NOTHING;

-- Questions are independent; drop the legacy hard binding of a question to
-- exactly one round. Legacy column remains (nullable, no FK) but is no longer
-- the source of truth; round_questions is. First release the old submission FK
-- that still protects questions.round_id.
ALTER TABLE submissions DROP CONSTRAINT IF EXISTS fk_submissions_round_question;
ALTER TABLE questions DROP CONSTRAINT IF EXISTS fk_questions_round;
ALTER TABLE questions DROP CONSTRAINT IF EXISTS chk_questions_scope_round;
ALTER TABLE questions ALTER COLUMN round_id DROP NOT NULL;

-- Super Over questions (round_id NULL) and MAIN questions (assigned through
-- round_questions) are both valid; enforce only scope-appropriate presence.
ALTER TABLE questions
    ADD CONSTRAINT chk_questions_scope_round
    CHECK (
        (question_scope = 'MAIN')
        OR
        (question_scope = 'SUPER_OVER' AND round_id IS NULL)
    );

-- Clear legacy single-round pointers; assignments live in round_questions.
UPDATE questions SET round_id = NULL WHERE question_scope = 'MAIN';

-- Repoint submission→question round integrity from legacy questions.round_id
-- to explicit round_questions assignment.
ALTER TABLE submissions
    ADD CONSTRAINT fk_submissions_round_question
    FOREIGN KEY (round_id, question_id)
    REFERENCES round_questions (round_id, question_id);

-- ---------------------------------------------------------------------------
-- 4. Submissions: per-competition isolation; reuse across competitions
-- ---------------------------------------------------------------------------
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS competition_id UUID NULL;

-- Migration-time backfill must bypass runtime append-only protection; we are
-- only ADDING a derived column, never changing accepted answer content.
ALTER TABLE submissions DISABLE TRIGGER trg_submissions_immutable;

-- Backfill competition for MAIN-round submissions.
UPDATE submissions s
SET competition_id = r.competition_id
FROM rounds r
WHERE s.round_id = r.id AND s.competition_id IS NULL;

-- Backfill competition for Super Over submissions.
UPDATE submissions s
SET competition_id = tb.competition_id
FROM tie_break_questions tbq
JOIN tie_breaks tb ON tb.id = tbq.tie_break_id
WHERE s.tie_break_question_id = tbq.id AND s.competition_id IS NULL;

ALTER TABLE submissions ENABLE TRIGGER trg_submissions_immutable;

-- Safety: nothing may be orphaned; every historical submission must resolve.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM submissions WHERE competition_id IS NULL) THEN
        RAISE EXCEPTION 'V21: cannot backfill submissions.competition_id; orphaned submissions exist';
    END IF;
END $$;

ALTER TABLE submissions ALTER COLUMN competition_id SET NOT NULL;
ALTER TABLE submissions
    ADD CONSTRAINT fk_submissions_competition FOREIGN KEY (competition_id) REFERENCES competitions (id);

-- Replace global per-team/question uniqueness with per-competition uniqueness.
ALTER TABLE submissions DROP CONSTRAINT IF EXISTS uq_submissions_team_question;
ALTER TABLE submissions
    ADD CONSTRAINT uq_submissions_team_question_competition
    UNIQUE (team_id, question_id, competition_id);

CREATE INDEX IF NOT EXISTS idx_submissions_competition ON submissions (competition_id);

-- ---------------------------------------------------------------------------
-- 5. Submission trigger: check round_questions assignment (not questions.round_id)
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fn_validate_submission()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_question_scope   VARCHAR(20);
    v_question_points  INTEGER;
    v_option_correct   BOOLEAN;
    v_tie_break_id     UUID;
    v_is_participant   BOOLEAN;
    v_expected_points  INTEGER;
BEGIN
    SELECT q.question_scope, q.points
      INTO v_question_scope, v_question_points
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

        -- Derive + verify competition scope from the round itself.
        SELECT r.competition_id INTO NEW.competition_id
          FROM rounds r WHERE r.id = NEW.round_id;

        IF NOT EXISTS (
            SELECT 1 FROM round_questions rq
             WHERE rq.round_id = NEW.round_id AND rq.question_id = NEW.question_id
        ) THEN
            RAISE EXCEPTION 'Question % does not belong to round %',
                NEW.question_id, NEW.round_id;
        END IF;
    ELSE
        IF v_question_scope <> 'SUPER_OVER' THEN
            RAISE EXCEPTION 'Super Over submission must reference a SUPER_OVER question';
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

        SELECT tb.competition_id INTO NEW.competition_id
          FROM tie_breaks tb WHERE tb.id = v_tie_break_id;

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

-- ---------------------------------------------------------------------------
-- 6. Controlled permanent deletion: allow DELETE on append-only tables ONLY
--    when the transaction-local flag set by CompetitionDeletionService is set.
--    No other path (incl. append-only repositories) can remove rows; UPDATE
--    remains forbidden everywhere; audit_logs stays append-only.
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fn_prevent_submission_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE'
       AND COALESCE(current_setting('mathverse.competition_deletion', true), '') = 'true' THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'Accepted submissions are immutable and cannot be %d', LOWER(TG_OP);
END;
$$;

CREATE OR REPLACE FUNCTION fn_prevent_score_event_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE'
       AND COALESCE(current_setting('mathverse.competition_deletion', true), '') = 'true' THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'Score events are immutable and cannot be %d', LOWER(TG_OP);
END;
$$;
