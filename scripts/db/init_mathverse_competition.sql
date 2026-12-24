-- ============================================================================
-- MathVerse local initialization: one competition + four rounds
--
-- Target: local PostgreSQL database `mathverse` ONLY.
-- Never run against any test, staging, production, remote, or other database.
--
-- Proposed script only; it has not been executed.
-- Requires the existing MathVerse schema, including Flyway migration V16 or later.
-- Inserts only: no existing records are updated, deleted, or replaced.
-- Any failed precondition or inserted-result check aborts the transaction.
--
-- Suggested review-then-apply command (local `mathverse` only):
--   psql -v ON_ERROR_STOP=1 -d mathverse -f scripts/db/init_mathverse_competition.sql
-- Run that command only when intentionally applying this initialization.
-- ============================================================================

BEGIN;

DO $mathverse_init$
DECLARE
    v_competition_id UUID;
    v_mind_maze_round_id UUID;
    v_algebra_arena_round_id UUID;
    v_number_quest_round_id UUID;
    v_data_detectives_round_id UUID;
    v_created_at TIMESTAMPTZ;
    v_inserted_count INTEGER;
    v_missing_competition_columns TEXT;
    v_missing_round_columns TEXT;

    c_competition_name CONSTANT TEXT := 'MathVerse Competition';
    c_competition_status CONSTANT TEXT := 'NOT_STARTED';
    c_round_status CONSTANT TEXT := 'READY';
BEGIN
    -- ------------------------------------------------------------------
    -- Safety gates: correct local database and required schema.
    -- ------------------------------------------------------------------

    IF current_database() <> 'mathverse' THEN
        RAISE EXCEPTION
            'Wrong database %; expected local database mathverse',
            current_database();
    END IF;

    IF current_user <> 'mathverse_user' THEN
        RAISE EXCEPTION
            'Wrong user %; expected mathverse_user',
            current_user;
    END IF;

    -- Reject remote servers. Unix-domain sockets report NULL server address.
    IF inet_server_addr() IS NOT NULL
       AND NOT (
           inet_server_addr() <<= inet '127.0.0.0/8'
           OR inet_server_addr() = inet '::1'
           OR inet_server_addr() <<= inet '::ffff:127.0.0.0/104'
       )
    THEN
        RAISE EXCEPTION
            'Refusing non-local PostgreSQL server address %',
            inet_server_addr();
    END IF;

    -- Serialize check-and-insert against other runs of this script.
    PERFORM pg_advisory_xact_lock(hashtext('mathverse_init_mathverse_competition'));

    IF to_regclass('public.competitions') IS NULL THEN
        RAISE EXCEPTION
            'Missing required table public.competitions; run Flyway migrations first';
    END IF;

    IF to_regclass('public.rounds') IS NULL THEN
        RAISE EXCEPTION
            'Missing required table public.rounds; run Flyway migrations first';
    END IF;

    SELECT string_agg(required.column_name, ', ' ORDER BY required.column_name)
      INTO v_missing_competition_columns
      FROM unnest(ARRAY[
          'id',
          'name',
          'status',
          'created_at',
          'updated_at',
          'global_paused'
      ]) AS required(column_name)
     WHERE NOT EXISTS (
         SELECT 1
           FROM information_schema.columns AS actual
          WHERE actual.table_schema = 'public'
            AND actual.table_name = 'competitions'
            AND actual.column_name = required.column_name
     );

    IF v_missing_competition_columns IS NOT NULL THEN
        RAISE EXCEPTION
            'Missing required public.competitions columns: %',
            v_missing_competition_columns;
    END IF;

    SELECT string_agg(required.column_name, ', ' ORDER BY required.column_name)
      INTO v_missing_round_columns
      FROM unnest(ARRAY[
          'id',
          'competition_id',
          'round_number',
          'round_name',
          'duration_seconds',
          'status',
          'started_at',
          'deadline_at',
          'paused_at',
          'remaining_seconds_at_pause',
          'closed_at',
          'results_verified_at',
          'results_published_at',
          'created_at',
          'updated_at',
          'results_verified_by',
          'results_published_by'
      ]) AS required(column_name)
     WHERE NOT EXISTS (
         SELECT 1
           FROM information_schema.columns AS actual
          WHERE actual.table_schema = 'public'
            AND actual.table_name = 'rounds'
            AND actual.column_name = required.column_name
     );

    IF v_missing_round_columns IS NOT NULL THEN
        RAISE EXCEPTION
            'Missing required public.rounds columns: %',
            v_missing_round_columns;
    END IF;

    -- Do not create a duplicate name or overwrite/reuse any existing record.
    IF EXISTS (
        SELECT 1
          FROM public.competitions
         WHERE name = c_competition_name
    ) THEN
        RAISE EXCEPTION
            'Competition named % already exists; refusing to insert another',
            c_competition_name;
    END IF;

    -- Fresh random UUIDs; no IDs are taken from existing records.
    v_competition_id := gen_random_uuid();
    v_mind_maze_round_id := gen_random_uuid();
    v_algebra_arena_round_id := gen_random_uuid();
    v_number_quest_round_id := gen_random_uuid();
    v_data_detectives_round_id := gen_random_uuid();

    IF EXISTS (
        SELECT 1
          FROM public.competitions
         WHERE id = v_competition_id
    ) THEN
        RAISE EXCEPTION 'Freshly generated competition UUID collision';
    END IF;

    IF EXISTS (
        SELECT 1
          FROM public.rounds
         WHERE id IN (
             v_mind_maze_round_id,
             v_algebra_arena_round_id,
             v_number_quest_round_id,
             v_data_detectives_round_id
         )
    ) THEN
        RAISE EXCEPTION 'Freshly generated round UUID collision';
    END IF;

    IF v_mind_maze_round_id IN (
           v_algebra_arena_round_id,
           v_number_quest_round_id,
           v_data_detectives_round_id
       )
       OR v_algebra_arena_round_id IN (
           v_number_quest_round_id,
           v_data_detectives_round_id
       )
       OR v_number_quest_round_id = v_data_detectives_round_id
    THEN
        RAISE EXCEPTION 'Freshly generated round UUIDs are not distinct';
    END IF;

    v_created_at := CURRENT_TIMESTAMP;

    -- ------------------------------------------------------------------
    -- Insert exactly one competition.
    -- ------------------------------------------------------------------
    INSERT INTO public.competitions (
        id,
        name,
        status,
        created_at,
        updated_at,
        global_paused
    )
    VALUES (
        v_competition_id,
        c_competition_name,
        c_competition_status,
        v_created_at,
        v_created_at,
        FALSE
    );

    GET DIAGNOSTICS v_inserted_count = ROW_COUNT;
    IF v_inserted_count <> 1 THEN
        RAISE EXCEPTION
            'Expected to insert exactly 1 competition; inserted %',
            v_inserted_count;
    END IF;

    -- ------------------------------------------------------------------
    -- Insert exactly four READY rounds; all lifecycle fields start NULL.
    -- created_at / updated_at are required bookkeeping, not lifecycle fields.
    -- ------------------------------------------------------------------
    INSERT INTO public.rounds (
        id,
        competition_id,
        round_number,
        round_name,
        duration_seconds,
        status,
        started_at,
        deadline_at,
        paused_at,
        remaining_seconds_at_pause,
        closed_at,
        results_verified_at,
        results_published_at,
        created_at,
        updated_at,
        results_verified_by,
        results_published_by
    )
    VALUES
        (
            v_mind_maze_round_id,
            v_competition_id,
            1,
            'Mind Maze',
            900,
            c_round_status,
            NULL, NULL, NULL, NULL, NULL, NULL, NULL,
            v_created_at,
            v_created_at,
            NULL,
            NULL
        ),
        (
            v_algebra_arena_round_id,
            v_competition_id,
            2,
            'Algebra Arena',
            1500,
            c_round_status,
            NULL, NULL, NULL, NULL, NULL, NULL, NULL,
            v_created_at,
            v_created_at,
            NULL,
            NULL
        ),
        (
            v_number_quest_round_id,
            v_competition_id,
            3,
            'Number Quest',
            1500,
            c_round_status,
            NULL, NULL, NULL, NULL, NULL, NULL, NULL,
            v_created_at,
            v_created_at,
            NULL,
            NULL
        ),
        (
            v_data_detectives_round_id,
            v_competition_id,
            4,
            'Data Detectives',
            900,
            c_round_status,
            NULL, NULL, NULL, NULL, NULL, NULL, NULL,
            v_created_at,
            v_created_at,
            NULL,
            NULL
        );

    GET DIAGNOSTICS v_inserted_count = ROW_COUNT;
    IF v_inserted_count <> 4 THEN
        RAISE EXCEPTION
            'Expected to insert exactly 4 rounds; inserted %',
            v_inserted_count;
    END IF;

    -- ------------------------------------------------------------------
    -- Verify this transaction created the requested rows before COMMIT.
    -- ------------------------------------------------------------------
    IF (
        SELECT count(*)
          FROM public.competitions
         WHERE name = c_competition_name
    ) <> 1 THEN
        RAISE EXCEPTION 'Post-insert check: competition name count is not 1';
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM public.competitions
         WHERE id = v_competition_id
           AND name = c_competition_name
           AND status = c_competition_status
           AND global_paused = FALSE
           AND created_at = v_created_at
           AND updated_at = v_created_at
    ) THEN
        RAISE EXCEPTION 'Post-insert check: competition values are incorrect';
    END IF;

    IF (
        SELECT count(*)
          FROM public.rounds
         WHERE competition_id = v_competition_id
    ) <> 4 THEN
        RAISE EXCEPTION 'Post-insert check: round count is not 4';
    END IF;

    IF (
        SELECT count(*)
          FROM public.rounds
         WHERE competition_id = v_competition_id
           AND status = c_round_status
           AND started_at IS NULL
           AND deadline_at IS NULL
           AND paused_at IS NULL
           AND remaining_seconds_at_pause IS NULL
           AND closed_at IS NULL
           AND results_verified_at IS NULL
           AND results_published_at IS NULL
           AND results_verified_by IS NULL
           AND results_published_by IS NULL
           AND created_at = v_created_at
           AND updated_at = v_created_at
    ) <> 4 THEN
        RAISE EXCEPTION
            'Post-insert check: status or NULL lifecycle fields are incorrect';
    END IF;

    IF (
        SELECT count(*)
          FROM public.rounds AS actual
         INNER JOIN (
             VALUES
                 (1, 'Mind Maze', 900),
                 (2, 'Algebra Arena', 1500),
                 (3, 'Number Quest', 1500),
                 (4, 'Data Detectives', 900)
         ) AS expected(round_number, round_name, duration_seconds)
             ON actual.round_number = expected.round_number
            AND actual.round_name = expected.round_name
            AND actual.duration_seconds = expected.duration_seconds
         WHERE actual.competition_id = v_competition_id
    ) <> 4 THEN
        RAISE EXCEPTION
            'Post-insert check: round numbers, names, or durations are incorrect';
    END IF;
END;
$mathverse_init$;

COMMIT;
