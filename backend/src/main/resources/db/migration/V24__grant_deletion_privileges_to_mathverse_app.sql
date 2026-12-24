-- ============================================================================
-- V24: Grant least-privilege runtime DML to mathverse_app for competition
--      lifecycle, deletion, and monitoring.
-- ============================================================================
-- This migration is self-contained: it grants every permission mathverse_app
-- needs at runtime, so a database provisioned only by Flyway (without also
-- running deployment/database/setup_application_role.sql) works correctly.
--
-- Append-only tables (submissions, score_events, audit_logs) keep SELECT+INSERT
-- only, EXCEPT submissions/score_events also get DELETE because their
-- V12/V21 triggers enforce that DELETE is only permitted when the
-- transaction-local GUC mathverse.competition_deletion='true' is set — which
-- only CompetitionDeletionService sets.
--
-- audit_logs stays SELECT+INSERT only (no DELETE): the deletion service only
-- appends a COMPETITION_DELETED event.
--
-- Shared master tables (teams, question_options) keep their existing grants;
-- they are preserved by deletion, never removed.
-- ============================================================================

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_app') THEN
        -- -----------------------------------------------------------
        -- Append-only: SELECT + INSERT only (no UPDATE, DELETE, TRUNCATE)
        -- submissions and score_events additionally get DELETE because their
        -- V12/V21 triggers enforce that DELETE is only permitted when the
        -- transaction-local GUC mathverse.competition_deletion='true' is set.
        -- -----------------------------------------------------------
        GRANT SELECT, INSERT, DELETE ON TABLE score_events      TO mathverse_app;
        GRANT SELECT, INSERT, DELETE ON TABLE submissions       TO mathverse_app;
        GRANT SELECT, INSERT ON TABLE audit_logs        TO mathverse_app;

        -- -----------------------------------------------------------
        -- Mutable operational tables: least-privilege DML
        -- -----------------------------------------------------------
        GRANT SELECT, INSERT, UPDATE         ON TABLE teams                  TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE team_members           TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE         ON TABLE admin_users            TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE competitions           TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE rounds                 TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE         ON TABLE questions              TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE question_options       TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE round_participation    TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE round_scores           TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE qualifications         TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE tie_breaks             TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE tie_break_questions    TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE tie_break_participants TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE competition_teams      TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE round_questions        TO mathverse_app;

        -- -----------------------------------------------------------
        -- V19 question images: append-only
        -- -----------------------------------------------------------
        IF to_regclass('public.question_images') IS NOT NULL THEN
            EXECUTE 'GRANT SELECT, INSERT ON TABLE public.question_images TO mathverse_app';
        END IF;
    END IF;
END
$$;

-- ============================================================================
-- Verification hint (run as a superuser to confirm):
--   SELECT tablename,
--          has_table_privilege('mathverse_app', tablename, 'SELECT')   AS can_select,
--          has_table_privilege('mathverse_app', tablename, 'INSERT')   AS can_insert,
--          has_table_privilege('mathverse_app', tablename, 'UPDATE')   AS can_update,
--          has_table_privilege('mathverse_app', tablename, 'DELETE')   AS can_delete
--   FROM pg_tables WHERE schemaname='public' AND tablename <> 'flyway_schema_history';
-- ============================================================================
