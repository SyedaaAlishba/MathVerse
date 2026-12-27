-- ============================================================================
-- MathVerse post-migration application grants
-- ============================================================================
-- Run as a PostgreSQL administrator after Flyway has created all application
-- tables. Connect to the target database and pass its name as the required
-- psql variable target_database, for example:
--   psql -X -v ON_ERROR_STOP=1 -v target_database=mathverse_staging -d mathverse_staging -f deployment/database/setup_application_role.sql
-- mathverse_user, mathverse_app, and mathverse_deletion must already exist;
-- bootstrap missing roles with bootstrap_roles.sql.
--
-- Transaction safety: the entire script runs in one transaction (BEGIN ... COMMIT).
-- If any check or statement raises an error, the transaction aborts and every
-- change made since BEGIN is rolled back -- including the temporary membership
-- GRANT/SET ROLE/REVOKE/RESET ROLE cycle used for table-level operations as the
-- table owner. The cycle is conditional: it runs when the script executor is not a
-- PostgreSQL superuser (using session_user dynamically), and is skipped when the
-- executor is a superuser. Run psql with ON_ERROR_STOP=1 so that a failure stops
-- execution immediately and psql exits with a nonzero status; without
-- ON_ERROR_STOP=1 psql would continue past errors.
--
-- Exact execution command:
--   psql -X -v ON_ERROR_STOP=1 -v target_database=mathverse_staging -d mathverse_staging -f deployment/database/setup_application_role.sql
-- ============================================================================

\if :{?target_database}
\else
\echo 'Required psql variable target_database is not set.'
\quit 3
\endif

SELECT :'target_database' <> '' AND current_database() = :'target_database'
    AS target_database_matches
\gset
\if :target_database_matches
\else
\echo 'Connected database does not match target_database; no grants applied.'
\quit 3
\endif

BEGIN;

-- Determine whether the script executor is a PostgreSQL superuser.
-- On Neon, the executor (session_user) is NOT a superuser (member of
-- neon_superuser only), so the temporary membership GRANT/SET ROLE/REVOKE/RESET
-- ROLE cycle is needed to safely apply table-level grants. On a true superuser,
-- this cycle can be skipped entirely since the executor already has all
-- privileges. The detection uses session_user dynamically instead of a hardcoded
-- role name, making the script portable across Neon and standard PostgreSQL.
SELECT rolsuper AS _is_superuser FROM pg_roles WHERE rolname = session_user
\gset

\if :_is_superuser
-- Superuser path: the executor has full privileges. Skip the temporary
-- membership GRANT/SET ROLE/REVOKE/RESET ROLE cycle. Table-level grants
-- and validation blocks still execute (superuser has all privileges), but
-- the explicit temporary membership cycle is omitted as it is unnecessary.
\else
-- Non-superuser path (e.g. Neon): use session_user dynamically for the
-- temporary membership cycle. The GRANT/SET ROLE/REVOKE/RESET ROLE sequence
-- preserves the exact same Neon behavior, with session_user replacing the
-- formerly hardcoded neondb_owner reference, making the script portable across
-- Neon and standard PostgreSQL deployments.
GRANT mathverse_user TO session_user WITH INHERIT FALSE, SET TRUE;
SET ROLE mathverse_user;
\endif

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_user') THEN
        RAISE EXCEPTION 'mathverse_user must exist before application grants are applied';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_app') THEN
        RAISE EXCEPTION 'mathverse_app must exist before application grants are applied';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_deletion') THEN
        RAISE EXCEPTION 'mathverse_deletion must exist before application grants are applied';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM pg_roles
        WHERE rolname = 'mathverse_app'
          AND (NOT rolcanlogin OR rolsuper OR rolcreatedb OR rolcreaterole
               OR rolreplication OR rolbypassrls OR rolinherit)
    ) THEN
        RAISE EXCEPTION 'mathverse_app has unsafe role attributes; review it before application grants are applied';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM pg_roles
        WHERE rolname = 'mathverse_deletion'
          AND (NOT rolcanlogin OR rolsuper OR rolcreatedb OR rolcreaterole
               OR rolreplication OR rolbypassrls OR rolinherit)
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion has unsafe role attributes; review it before application grants are applied';
    END IF;
    -- Neon PG 16+ compatibility: mathverse_app must not be a member of any
    -- role (prevents inheriting or SET ROLE into privileged roles). The
    -- automatic cloud_admin-granted creator membership (where mathverse_app is
    -- the roleid, SET FALSE, INHERIT FALSE) is expected and harmless.
    IF EXISTS (
        SELECT 1
        FROM pg_auth_members
        WHERE member = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) THEN
        RAISE EXCEPTION 'mathverse_app is a member of another role; it must not inherit or SET ROLE into privileged roles';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM pg_auth_members m
        WHERE m.roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
          AND NOT (m.set_option = false AND m.inherit_option = false)
    ) THEN
        RAISE EXCEPTION 'mathverse_app has role memberships with SET or INHERIT enabled; review them before application grants are applied';
    END IF;
    -- Neon PG 16+ compatibility: mathverse_deletion must not be a member of
    -- any role (prevents inheriting or SET ROLE into privileged roles). The
    -- automatic cloud_admin-granted creator membership (where mathverse_deletion
    -- is the roleid, SET FALSE, INHERIT FALSE) is expected and harmless.
    IF EXISTS (
        SELECT 1
        FROM pg_auth_members
        WHERE member = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion is a member of another role; it must not inherit or SET ROLE into privileged roles';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM pg_auth_members m
        WHERE m.roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
          AND NOT (m.set_option = false AND m.inherit_option = false)
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion has role memberships with SET or INHERIT enabled; review them before application grants are applied';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM pg_database
        WHERE datdba = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) OR EXISTS (
        SELECT 1 FROM pg_namespace
        WHERE nspname = current_schema()
          AND nspowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) OR EXISTS (
        SELECT 1 FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = current_schema()
          AND c.relowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) OR EXISTS (
        SELECT 1 FROM pg_proc p
        JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE n.nspname = current_schema()
          AND p.proowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) OR EXISTS (
        SELECT 1 FROM pg_type t
        JOIN pg_namespace n ON n.oid = t.typnamespace
        WHERE n.nspname = current_schema()
          AND t.typowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) THEN
        RAISE EXCEPTION 'mathverse_app owns database objects; review it before application grants are applied';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM pg_database
        WHERE datdba = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) OR EXISTS (
        SELECT 1 FROM pg_namespace
        WHERE nspowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) OR EXISTS (
        SELECT 1 FROM pg_class
        WHERE relowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) OR EXISTS (
        SELECT 1 FROM pg_proc
        WHERE proowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) OR EXISTS (
        SELECT 1 FROM pg_type
        WHERE typowner = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion owns database objects; review it before application grants are applied';
    END IF;
END
$$;

-- Any new or changed cascading FK that touches these data or master tables
-- requires a security review. Only the two V27 preview-token cascades are approved.
DO $$
DECLARE
    v_reviewed_tables TEXT[] := ARRAY[
        'admin_users',
        'audit_logs',
        'competitions',
        'competition_teams',
        'csv_preview_tokens',
        'qualifications',
        'question_options',
        'questions',
        'round_participation',
        'round_questions',
        'round_scores',
        'rounds',
        'score_events',
        'submissions',
        'team_members',
        'teams',
        'tie_break_participants',
        'tie_break_questions',
        'tie_breaks'
    ];
BEGIN
    IF EXISTS (
        SELECT 1
        FROM (VALUES
            ('fk_csv_preview_tokens_admin', 'csv_preview_tokens', 'admin_users'),
            ('fk_csv_preview_tokens_competition', 'csv_preview_tokens', 'competitions')
        ) AS approved(constraint_name, child_table, parent_table)
        WHERE NOT EXISTS (
            SELECT 1
            FROM pg_constraint c
            JOIN pg_class child ON child.oid = c.conrelid
            JOIN pg_namespace child_schema ON child_schema.oid = child.relnamespace
            JOIN pg_class parent ON parent.oid = c.confrelid
            JOIN pg_namespace parent_schema ON parent_schema.oid = parent.relnamespace
            WHERE c.contype = 'f'
              AND c.conname = approved.constraint_name
              AND child_schema.nspname = 'public'
              AND child.relname = approved.child_table
              AND parent_schema.nspname = 'public'
              AND parent.relname = approved.parent_table
              AND c.confdeltype = 'c'
        )
    ) THEN
        RAISE EXCEPTION 'An approved V27 ON DELETE CASCADE is missing or changed; security review required';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_constraint c
        JOIN pg_class child ON child.oid = c.conrelid
        JOIN pg_namespace child_schema ON child_schema.oid = child.relnamespace
        JOIN pg_class parent ON parent.oid = c.confrelid
        JOIN pg_namespace parent_schema ON parent_schema.oid = parent.relnamespace
        WHERE c.contype = 'f'
          AND c.confdeltype = 'c'
          AND child_schema.nspname = 'public'
          AND parent_schema.nspname = 'public'
          AND (child.relname = ANY(v_reviewed_tables) OR parent.relname = ANY(v_reviewed_tables))
          AND NOT (
              (c.conname = 'fk_csv_preview_tokens_admin'
               AND child.relname = 'csv_preview_tokens'
               AND parent.relname = 'admin_users')
              OR
              (c.conname = 'fk_csv_preview_tokens_competition'
               AND child.relname = 'csv_preview_tokens'
               AND parent.relname = 'competitions')
          )
    ) THEN
        RAISE EXCEPTION 'Unexpected ON DELETE CASCADE touches protected MathVerse data; security review required';
    END IF;
END
$$;

-- Database & Schema Security (USAGE only; never CREATE or ownership)
REVOKE ALL PRIVILEGES ON DATABASE :"target_database" FROM mathverse_app;
GRANT CONNECT ON DATABASE :"target_database" TO mathverse_app;
REVOKE ALL PRIVILEGES ON DATABASE :"target_database" FROM mathverse_deletion;
GRANT CONNECT ON DATABASE :"target_database" TO mathverse_deletion;

REVOKE ALL PRIVILEGES ON SCHEMA public FROM mathverse_app;
GRANT USAGE ON SCHEMA public TO mathverse_app;
REVOKE ALL PRIVILEGES ON SCHEMA public FROM mathverse_deletion;
GRANT USAGE ON SCHEMA public TO mathverse_deletion;

-- Revoke all existing direct privileges on tables, sequences, and functions.
-- On Neon Postgre 16+ the tables are owned by mathverse_user (Flyway creator).
-- The temporary explicit membership (SET TRUE, INHERIT FALSE) is granted by the
-- executor via the conditional cycle below (GRANT/SET ROLE when executor is not a
-- superuser, skipped when executor is a superuser). After the table-level grants,
-- the temporary membership is revoked via grantor-specific REVOKE. This
-- distinguishes the temporary explicit membership (SET TRUE, INHERIT FALSE, for
-- this session only) from the automatic cloud_admin-granted creator membership
-- (SET FALSE, INHERIT FALSE) that remains in place.
-- Superusers skip the entire temporary membership cycle as they already have
-- all privileges required for table-level operations.
REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA public FROM mathverse_app;
REVOKE ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public FROM mathverse_app;
REVOKE ALL PRIVILEGES ON ALL FUNCTIONS IN SCHEMA public FROM mathverse_app;
REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA public FROM PUBLIC;

-- Ensure future objects created by mathverse_user do not grant blanket privileges
-- (handled by setup_default_privileges.sql executed as mathverse_user in Step 4).
-- ============================================================================
-- Protected tables: the ordinary application role has SELECT and INSERT only.
-- V31 assigns the deletion workflow to mathverse_deletion; no UPDATE, DELETE,
-- TRUNCATE, REFERENCES, or TRIGGER privilege is granted here.
-- ============================================================================
GRANT SELECT, INSERT ON TABLE submissions  TO mathverse_app;
GRANT SELECT, INSERT ON TABLE score_events TO mathverse_app;
GRANT SELECT, INSERT ON TABLE audit_logs   TO mathverse_app;

-- ============================================================================
-- Mutable operational tables: least-privilege DML
-- admin_users and questions have no DELETE grant.
-- mathverse_app has SELECT, INSERT and UPDATE on teams.
-- mathverse_app has SELECT, INSERT and UPDATE on csv_preview_tokens (no DELETE; tokens are invalidated/consumed via column updates).
-- mathverse_app has DELETE on question_options only where required by existing application workflows.
-- Team DELETE is delegated to mathverse_deletion through V32.
-- mathverse_app has no DELETE on team_members.
-- Competition-deletion tables are DELETE-only for mathverse_deletion.
-- ============================================================================
GRANT SELECT, INSERT, UPDATE ON TABLE teams                  TO mathverse_app;
GRANT SELECT, INSERT, UPDATE ON TABLE team_members              TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE admin_users            TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE competitions           TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE csv_preview_tokens     TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE rounds                 TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE questions              TO mathverse_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE question_options       TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE round_participation    TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE round_scores           TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE qualifications         TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE tie_breaks             TO mathverse_app;
GRANT SELECT, INSERT, UPDATE         ON TABLE tie_break_questions    TO mathverse_app;
GRANT SELECT, INSERT                 ON TABLE tie_break_participants TO mathverse_app;

-- V19 uploaded question images: append-only; no UPDATE/DELETE/TRUNCATE.
-- Grant image privileges only after the migration has created the table.
DO $$
BEGIN
    IF to_regclass('public.question_images') IS NOT NULL THEN
        EXECUTE 'GRANT SELECT, INSERT ON TABLE public.question_images TO mathverse_app';
    END IF;
    IF to_regclass('public.competition_teams') IS NOT NULL THEN
        EXECUTE 'GRANT SELECT, INSERT, UPDATE ON TABLE public.competition_teams TO mathverse_app';
    END IF;
    IF to_regclass('public.round_questions') IS NOT NULL THEN
        EXECUTE 'GRANT SELECT, INSERT, UPDATE ON TABLE public.round_questions TO mathverse_app';
    END IF;

END
$$;

-- Return to the original session user and revoke the temporary SET membership.
-- PostgreSQL 16+ revocation is grantor-specific: REVOKE ... GRANTED BY
-- revokes only the membership grant made by the script executor (session_user)
-- -- the temporary SET TRUE, INHERIT FALSE membership used for table-level
-- operations as mathverse_user. The automatic cloud_admin-granted creator
-- membership (SET FALSE, INHERIT FALSE, grantor = cloud_admin) is granted by a
-- different grantor and is NOT removed by this REVOKE; it remains in place. A
-- plain REVOKE without GRANTED BY defaults to the current revoker as grantor,
-- so it likewise never removes memberships granted by cloud_admin; those can be
-- removed only by cloud_admin or a superuser.
\if :_is_superuser
-- Superuser path: no temporary membership was granted, so there is nothing
-- to revoke. Skip RESET ROLE and the grantor-specific REVOKE.
\else
-- Non-superuser path (e.g. Neon): revoke the temporary membership using
-- session_user dynamically. The GRANTED BY clause ensures only the temporary
-- grant made by the executor is removed, leaving the automatic
-- cloud_admin-granted membership intact.
RESET ROLE;
REVOKE mathverse_user FROM session_user GRANTED BY session_user;

-- Post-cleanup assertions: confirm the temporary membership is gone and the
-- expected automatic membership remains.
--   * The temporary explicit membership granted by session_user (SET TRUE,
--     INHERIT FALSE) for this session's table-level operations must no longer
--     exist.
--   * No membership where mathverse_user is the granted role (roleid) may
--     remain with SET TRUE or INHERIT TRUE. On Neon this leaves exactly the
--     automatic cloud_admin-granted creator membership (SET FALSE, INHERIT
--     FALSE, grantor = cloud_admin); on superuser-provisioned instances it
--     leaves zero memberships. Either way, no SET-capable membership survives
--     the cleanup.
DO $$
DECLARE
    v_temporary_memberships INTEGER;
    v_disallowed_memberships INTEGER;
BEGIN
    SELECT COUNT(*) INTO v_temporary_memberships
    FROM pg_auth_members m
    WHERE m.roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_user')
      AND m.member = (SELECT oid FROM pg_roles WHERE rolname = session_user)
      AND m.grantor = (SELECT oid FROM pg_roles WHERE rolname = session_user);

    IF v_temporary_memberships <> 0 THEN
        RAISE EXCEPTION 'Temporary SET membership of session_user in mathverse_user was not revoked';
    END IF;

    SELECT COUNT(*) INTO v_disallowed_memberships
    FROM pg_auth_members m
    WHERE m.roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_user')
      AND NOT (m.set_option = false AND m.inherit_option = false);

    IF v_disallowed_memberships <> 0 THEN
        RAISE EXCEPTION 'mathverse_user still has a SET or INHERIT role membership after cleanup';
    END IF;
END
$$;
\endif

-- Keep this post-migration grant step aligned with V31's deletion allowlist.
DO $$
DECLARE
    v_expected_selects TEXT[] := ARRAY[
        'admin_users',
        'competitions',
        'rounds',
        'round_participation',
        'round_scores',
        'qualifications',
        'round_questions',
        'submissions',
        'score_events',
        'competition_teams',
        'tie_breaks',
        'tie_break_questions',
        'tie_break_participants',
        'audit_logs',
        'questions'
    ];
    v_expected_deletes TEXT[] := ARRAY[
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
    ];
    v_expected_app_deletes TEXT[] := ARRAY[
        'question_options'
    ];
BEGIN
    IF EXISTS (
        SELECT 1
        FROM unnest(v_expected_selects) AS expected(table_name)
        WHERE NOT has_table_privilege('mathverse_deletion', expected.table_name, 'SELECT')
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion is missing a V31 competition-deletion SELECT grant';
    END IF;

    IF NOT has_table_privilege('mathverse_deletion', 'audit_logs', 'INSERT')
       OR NOT has_table_privilege('mathverse_deletion', 'questions', 'UPDATE') THEN
        RAISE EXCEPTION 'mathverse_deletion is missing a V31 audit or question UPDATE grant';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM unnest(v_expected_deletes) AS expected(table_name)
        WHERE NOT has_table_privilege('mathverse_deletion', expected.table_name, 'DELETE')
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion is missing a V31 competition-deletion DELETE grant';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM unnest(v_expected_app_deletes) AS expected(table_name)
        WHERE NOT has_table_privilege('mathverse_app', expected.table_name, 'DELETE')
    ) THEN
        RAISE EXCEPTION 'mathverse_app is missing a required DELETE grant for question-option workflows';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
          AND c.relkind IN ('r', 'p', 'v', 'm', 'f')
          AND has_table_privilege('mathverse_app', c.oid, 'DELETE')
          AND NOT (c.relname = ANY(v_expected_app_deletes))
    ) THEN
        RAISE EXCEPTION 'mathverse_app has DELETE outside question_options';
    END IF;
END
$$;

-- Note: All tables use UUID primary keys (no PostgreSQL sequences exist).
-- Note: V12/V13 custom functions are trigger functions invoked internally by PostgreSQL;
--       mathverse_app does not call them directly and requires no EXECUTE grant.
-- Note: Future Flyway migrations executed by mathverse_user that add new tables
--       must explicitly GRANT only the required permissions to mathverse_app.
COMMIT;