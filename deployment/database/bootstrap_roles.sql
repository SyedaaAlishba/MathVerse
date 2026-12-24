-- ============================================================================
-- MathVerse role-only bootstrap
-- ============================================================================
-- Run as a PostgreSQL administrator before Flyway. This script creates only
-- missing roles and never changes existing role attributes or memberships.
-- Set passwords separately only for newly created roles; never store them here.
-- ============================================================================

DO $$
DECLARE
    v_role pg_roles%ROWTYPE;
BEGIN
    SELECT * INTO v_role FROM pg_roles WHERE rolname = 'mathverse_user';
    IF NOT FOUND THEN
        CREATE ROLE mathverse_user
            LOGIN
            NOSUPERUSER
            NOCREATEDB
            NOCREATEROLE
            NOREPLICATION
            NOBYPASSRLS
            INHERIT;
    ELSIF NOT v_role.rolcanlogin
       OR v_role.rolsuper
       OR v_role.rolcreatedb
       OR v_role.rolcreaterole
       OR v_role.rolreplication
       OR v_role.rolbypassrls
       OR NOT v_role.rolinherit THEN
        RAISE EXCEPTION 'Existing mathverse_user role has unsafe attributes; review it without automatic changes';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_auth_members
        WHERE member = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_user')
           OR roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_user')
    ) THEN
        RAISE EXCEPTION 'mathverse_user has role memberships; review them without automatic changes';
    END IF;

    SELECT * INTO v_role FROM pg_roles WHERE rolname = 'mathverse_app';
    IF NOT FOUND THEN
        CREATE ROLE mathverse_app
            LOGIN
            NOSUPERUSER
            NOCREATEDB
            NOCREATEROLE
            NOREPLICATION
            NOBYPASSRLS
            NOINHERIT;
    ELSIF NOT v_role.rolcanlogin
       OR v_role.rolsuper
       OR v_role.rolcreatedb
       OR v_role.rolcreaterole
       OR v_role.rolreplication
       OR v_role.rolbypassrls
       OR v_role.rolinherit THEN
        RAISE EXCEPTION 'Existing mathverse_app role has unsafe attributes; review it without automatic changes';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_auth_members
        WHERE member = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
           OR roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_app')
    ) THEN
        RAISE EXCEPTION 'mathverse_app has role memberships; review them without automatic changes';
    END IF;

    SELECT * INTO v_role FROM pg_roles WHERE rolname = 'mathverse_deletion';
    IF NOT FOUND THEN
        CREATE ROLE mathverse_deletion
            LOGIN
            NOSUPERUSER
            NOCREATEDB
            NOCREATEROLE
            NOREPLICATION
            NOBYPASSRLS
            NOINHERIT;
    ELSIF NOT v_role.rolcanlogin
       OR v_role.rolsuper
       OR v_role.rolcreatedb
       OR v_role.rolcreaterole
       OR v_role.rolreplication
       OR v_role.rolbypassrls
       OR v_role.rolinherit THEN
        RAISE EXCEPTION 'Existing mathverse_deletion role has unsafe attributes; review it without automatic changes';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_auth_members
        WHERE member = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
           OR roleid = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion has role memberships; review them without automatic changes';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_database
        WHERE datdba = (SELECT oid FROM pg_roles WHERE rolname = 'mathverse_deletion')
    ) THEN
        RAISE EXCEPTION 'mathverse_deletion owns a database; review it without automatic changes';
    END IF;
END
$$;
