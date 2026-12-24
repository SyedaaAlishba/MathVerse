-- ============================================================================
-- V32: Least-privilege grants for eligible-team bulk deletion
-- ============================================================================
-- mathverse_deletion is granted SELECT and DELETE on teams and team_members only,
-- so the deletion transaction can read and remove teams during bulk eligible-team
-- deletion. TRUNCATE is not granted. No existing grants on mathverse_deletion,
-- mathverse_app, or any other role/table are modified, so unrelated pre-existing
-- privileges do not cause this migration to fail.
-- mathverse_app keeps its existing grants (no DELETE on teams), unchanged here.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_deletion') THEN
        GRANT SELECT, DELETE ON TABLE teams TO mathverse_deletion;
        GRANT SELECT, DELETE ON TABLE team_members TO mathverse_deletion;
    END IF;
    -- Ensure mathverse_app does NOT have DELETE on team_members,
    -- since team DELETE is delegated exclusively to mathverse_deletion.
    REVOKE DELETE ON TABLE team_members FROM mathverse_app;
END
$$;

DO $$
BEGIN
    -- Narrow verification of only the grants this migration provisions.
    -- Pre-existing grants on other tables or roles (including mathverse_app) are
    -- not asserted, so they cannot cause this migration to fail.
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_deletion') THEN
        IF NOT has_table_privilege('mathverse_deletion',
                                   format('%I.%I', current_schema(), 'teams'), 'SELECT')
           OR NOT has_table_privilege('mathverse_deletion',
                                      format('%I.%I', current_schema(), 'teams'), 'DELETE')
           OR NOT has_table_privilege('mathverse_deletion',
                                      format('%I.%I', current_schema(), 'team_members'), 'SELECT')
           OR NOT has_table_privilege('mathverse_deletion',
                                      format('%I.%I', current_schema(), 'team_members'), 'DELETE') THEN
            RAISE EXCEPTION 'mathverse_deletion missing intended SELECT/DELETE on teams/team_members after V32';
        END IF;
    END IF;
END
$$;
