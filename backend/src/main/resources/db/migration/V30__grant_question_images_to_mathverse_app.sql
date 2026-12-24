-- ============================================================================
-- V30: Grant SELECT/INSERT on question_images to mathverse_app (role-safe, idempotent)
-- ==========================================================================--
-- Ensures fresh database provisioning is role-safe: mathverse_app must have
-- SELECT and INSERT privileges on the question_images table created by V19.
-- This migration is safe to re-run idempotently.
-- ============================================================================

DO $$
BEGIN
    -- Check that the question_images table exists (created by V19)
    IF to_regclass('public.question_images') IS NOT NULL THEN
        -- Check that the mathverse_app role exists
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_app') THEN
            -- Grant SELECT if missing (idempotent)
            IF NOT EXISTS (
                SELECT 1 FROM information_schema.table_privileges
                WHERE table_name = 'question_images'
                AND grantee = 'mathverse_app'
                AND privilege_type = 'SELECT'
            ) THEN
                GRANT SELECT ON TABLE question_images TO mathverse_app;
            END IF;
            -- Grant INSERT if missing (idempotent)
            IF NOT EXISTS (
                SELECT 1 FROM information_schema.table_privileges
                WHERE table_name = 'question_images'
                AND grantee = 'mathverse_app'
                AND privilege_type = 'INSERT'
            ) THEN
                GRANT INSERT ON TABLE question_images TO mathverse_app;
            END IF;
        END IF;
    END IF;
END
$$;