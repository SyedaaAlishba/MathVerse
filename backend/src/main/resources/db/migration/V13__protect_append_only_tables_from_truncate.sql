-- ============================================================================
-- V13: Protect append-only tables from TRUNCATE operations
-- ============================================================================
-- Row-level BEFORE DELETE triggers (V12) do not fire on TRUNCATE in PostgreSQL.
-- Statement-level BEFORE TRUNCATE triggers block accidental or unauthorized
-- truncation of append-only competition and audit tables.
-- ============================================================================

CREATE OR REPLACE FUNCTION fn_prevent_append_only_truncate()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'Table "%" is append-only and cannot be truncated', TG_TABLE_NAME;
END;
$$;

CREATE TRIGGER trg_submissions_prevent_truncate
    BEFORE TRUNCATE ON submissions
    FOR EACH STATEMENT
    EXECUTE FUNCTION fn_prevent_append_only_truncate();

CREATE TRIGGER trg_score_events_prevent_truncate
    BEFORE TRUNCATE ON score_events
    FOR EACH STATEMENT
    EXECUTE FUNCTION fn_prevent_append_only_truncate();

CREATE TRIGGER trg_audit_logs_prevent_truncate
    BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT
    EXECUTE FUNCTION fn_prevent_append_only_truncate();
