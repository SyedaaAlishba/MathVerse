-- Move permanent competition deletion privileges off the ordinary runtime role.
-- mathverse_deletion must be provisioned by an administrator before this migration.
DO $$
DECLARE
    v_role pg_roles%ROWTYPE;
BEGIN
    SELECT * INTO v_role FROM pg_roles WHERE rolname = 'mathverse_app';
    IF NOT FOUND THEN
        RAISE EXCEPTION 'mathverse_app must exist before V31';
    END IF;

    IF NOT v_role.rolcanlogin
       OR v_role.rolsuper
       OR v_role.rolcreatedb
       OR v_role.rolcreaterole
       OR v_role.rolreplication
       OR v_role.rolbypassrls
       OR v_role.rolinherit THEN
        RAISE EXCEPTION 'mathverse_app has unsafe role attributes; review it before V31';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_auth_members
        WHERE member = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
           OR roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) THEN
        RAISE EXCEPTION 'mathverse_app has role memberships; review them before V31';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = current_schema()
          AND c.relowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) OR EXISTS (
        SELECT 1
        FROM pg_namespace
        WHERE nspname = current_schema()
          AND nspowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) OR EXISTS (
        SELECT 1
        FROM pg_database
        WHERE datdba = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) OR EXISTS (
        SELECT 1
        FROM pg_proc p
        JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE n.nspname = current_schema()
          AND p.proowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) OR EXISTS (
        SELECT 1
        FROM pg_type t
        JOIN pg_namespace n ON n.oid = t.typnamespace
        WHERE n.nspname = current_schema()
          AND t.typowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) THEN
        RAISE EXCEPTION 'mathverse_app owns database objects; review ownership before V31';
    END IF;

    SELECT * INTO v_role FROM pg_roles WHERE rolname = 'mathverse_deletion';
    IF NOT FOUND THEN
        RAISE EXCEPTION 'mathverse_deletion must be provisioned before V31';
    END IF;

    IF NOT v_role.rolcanlogin
       OR v_role.rolsuper
       OR v_role.rolcreatedb
       OR v_role.rolcreaterole
       OR v_role.rolreplication
       OR v_role.rolbypassrls
       OR v_role.rolinherit THEN
        RAISE EXCEPTION 'mathverse_deletion has unsafe role attributes; review it before V31';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_auth_members
        WHERE member = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
           OR roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion has role memberships; review them before V31';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_database
        WHERE datdba = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) OR EXISTS (
        SELECT 1
        FROM pg_namespace
        WHERE nspname = current_schema()
          AND nspowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) OR EXISTS (
        SELECT 1
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = current_schema()
          AND c.relowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) OR EXISTS (
        SELECT 1
        FROM pg_proc p
        JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE n.nspname = current_schema()
          AND p.proowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) OR EXISTS (
        SELECT 1
        FROM pg_type t
        JOIN pg_namespace n ON n.oid = t.typnamespace
        WHERE n.nspname = current_schema()
          AND t.typowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion owns database objects; review ownership before V31';
    END IF;

    EXECUTE format('REVOKE ALL PRIVILEGES ON SCHEMA %I FROM mathverse_deletion', current_schema());
    EXECUTE format('GRANT USAGE ON SCHEMA %I TO mathverse_deletion', current_schema());
END
$$;

REVOKE DELETE, TRUNCATE ON TABLE
    submissions,
    score_events,
    qualifications,
    round_scores,
    round_participation,
    round_questions,
    tie_break_questions,
    tie_break_participants,
    tie_breaks,
    rounds,
    competition_teams,
    competitions
FROM PUBLIC, mathverse_app, mathverse_deletion;

DO $$
BEGIN
    EXECUTE format(
        'REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA %I FROM mathverse_deletion',
        current_schema()
    );
    EXECUTE format(
        'REVOKE ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA %I FROM mathverse_deletion',
        current_schema()
    );
    EXECUTE format(
        'REVOKE ALL PRIVILEGES ON ALL FUNCTIONS IN SCHEMA %I FROM mathverse_deletion',
        current_schema()
    );
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM unnest(ARRAY[
            'submissions',
            'score_events',
            'qualifications',
            'round_scores',
            'round_participation',
            'round_questions',
            'tie_break_questions',
            'tie_break_participants',
            'tie_breaks',
            'rounds',
            'competition_teams',
            'competitions'
        ]) AS protected_table(table_name)
        WHERE has_table_privilege('mathverse_app', format('%I.%I', current_schema(), table_name), 'DELETE')
           OR has_table_privilege('mathverse_app', format('%I.%I', current_schema(), table_name), 'TRUNCATE')
           OR has_table_privilege('mathverse_deletion', format('%I.%I', current_schema(), table_name), 'TRUNCATE')
    ) THEN
        RAISE EXCEPTION 'Unexpected DELETE or TRUNCATE privilege on competition-deletion tables';
    END IF;
END
$$;

GRANT SELECT ON TABLE
    admin_users,
    competitions,
    rounds,
    round_participation,
    round_scores,
    qualifications,
    round_questions,
    submissions,
    score_events,
    competition_teams,
    tie_breaks,
    tie_break_questions,
    tie_break_participants,
    audit_logs,
    questions
TO mathverse_deletion;
GRANT INSERT ON TABLE audit_logs TO mathverse_deletion;
GRANT UPDATE ON TABLE questions TO mathverse_deletion;
GRANT DELETE ON TABLE
    submissions,
    score_events,
    qualifications,
    round_scores,
    round_participation,
    round_questions,
    tie_break_questions,
    tie_break_participants,
    tie_breaks,
    rounds,
    competition_teams,
    competitions
TO mathverse_deletion;

CREATE OR REPLACE FUNCTION fn_prevent_submission_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE'
       AND current_user = 'mathverse_deletion'
       AND COALESCE(current_setting('mathverse.competition_deletion', true), '') = 'true' THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'Accepted submissions are immutable and cannot be %', LOWER(TG_OP);
END;
$$;

CREATE OR REPLACE FUNCTION fn_prevent_score_event_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE'
       AND current_user = 'mathverse_deletion'
       AND COALESCE(current_setting('mathverse.competition_deletion', true), '') = 'true' THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'Score events are immutable and cannot be %', LOWER(TG_OP);
END;
$$;
