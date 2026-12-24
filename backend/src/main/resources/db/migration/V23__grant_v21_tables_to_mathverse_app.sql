-- ============================================================================
-- V23: Grant least-privilege runtime DML on V21 tables to mathverse_app
-- ============================================================================
-- V21 created competition_teams and round_questions without granting runtime
-- privileges to mathverse_app. Monitoring (AdminService -> TeamRepository),
-- competition management, and deletion require access to these tables.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE competition_teams TO mathverse_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE round_questions   TO mathverse_app;
    END IF;
END
$$;
