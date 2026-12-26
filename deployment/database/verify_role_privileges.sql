-- ============================================================================
-- MathVerse PostgreSQL Privilege & Ownership Verification Queries (Read-Only)
-- ============================================================================

-- 1. Role attributes of the migration, runtime, and deletion identities
SELECT
    rolname,
    rolsuper,
    rolinherit,
    rolcreaterole,
    rolcreatedb,
    rolcanlogin,
    rolreplication,
    rolbypassrls
FROM pg_roles
WHERE rolname IN ('mathverse_user', 'mathverse_app', 'mathverse_deletion')
ORDER BY rolname;

-- 2. Role memberships of runtime/deletion identities.
-- Neon PG 16+ compatibility: the automatic cloud_admin-granted creator
-- membership (where mathverse_app / mathverse_deletion is the roleid,
-- SET FALSE, INHERIT FALSE) is expected and harmless. What is NOT allowed:
--   (a) mathverse_app or mathverse_deletion appearing as a MEMBER of any role
--       (would let them inherit or SET ROLE into privileged roles), and
--   (b) any membership where they are the roleid with SET TRUE or INHERIT TRUE.
-- Expected result: 0 rows (no disallowed memberships).
SELECT
    u.rolname AS member_role,
    r.rolname AS granted_role,
    m.admin_option,
    m.inherit_option,
    m.set_option
FROM pg_auth_members m
JOIN pg_roles u ON u.oid = m.member
JOIN pg_roles r ON r.oid = m.roleid
WHERE (u.rolname IN ('mathverse_app', 'mathverse_deletion')
       AND m.member = u.oid)                                    -- role is a member of another role
   OR (r.rolname IN ('mathverse_app', 'mathverse_deletion')
       AND NOT (m.set_option = false AND m.inherit_option = false))  -- role granted with SET/INHERIT
ORDER BY u.rolname, r.rolname;

-- 3. Ownership of all application tables
SELECT
    tablename,
    tableowner
FROM pg_tables
WHERE schemaname = 'public'
  AND tablename <> 'flyway_schema_history'
ORDER BY tablename;

-- 4. Count of tables owned by mathverse_app (expected: 0)
SELECT
    COUNT(*) AS tables_owned_by_mathverse_app
FROM pg_tables
WHERE schemaname = 'public'
  AND tableowner = 'mathverse_app';

-- 4b. Count of tables owned by mathverse_deletion (expected: 0)
SELECT
    COUNT(*) AS tables_owned_by_mathverse_deletion
FROM pg_tables
WHERE schemaname = 'public'
  AND tableowner = 'mathverse_deletion';

-- 5. Effective table privileges for mathverse_app across all 16 application tables
SELECT
    t.tablename,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'SELECT')     AS can_select,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'INSERT')     AS can_insert,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'UPDATE')     AS can_update,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'DELETE')     AS can_delete,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'TRUNCATE')   AS can_truncate,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'REFERENCES') AS can_references,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'TRIGGER')    AS can_trigger
FROM pg_tables t
WHERE t.schemaname = 'public'
  AND t.tablename <> 'flyway_schema_history'
ORDER BY t.tablename;

-- 5b. Team table DELETE privileges under V31/V32 least-privilege design
--    mathverse_app must NOT have DELETE on teams or team_members (V24 grant revoked by V31/V32).
--    mathverse_deletion MUST have DELETE on teams and team_members (V32 grant).
SELECT
    t.tablename,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'DELETE')     AS app_can_delete,
    has_table_privilege('mathverse_deletion', format('public.%I', t.tablename), 'DELETE') AS deletion_can_delete
FROM (VALUES ('teams'), ('team_members')) AS t(tablename)
ORDER BY t.tablename;
-- Expected: app_can_delete = false for both rows; deletion_can_delete = true for both rows.

-- 5c. Assertions — fail if any required team DELETE privilege is missing or unwanted.
--     Read-only: division-by-zero in a SELECT raises an error without modifying data.
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_app', 'public.teams', 'DELETE') THEN 0 ELSE 1 END)
    AS fail_if_mathverse_app_can_delete_teams;
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_app', 'public.team_members', 'DELETE') THEN 0 ELSE 1 END)
    AS fail_if_mathverse_app_can_delete_team_members;
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_deletion', 'public.teams', 'DELETE') THEN 1 ELSE 0 END)
    AS fail_if_mathverse_deletion_cannot_delete_teams;
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_deletion', 'public.team_members', 'DELETE') THEN 1 ELSE 0 END)
    AS fail_if_mathverse_deletion_cannot_delete_team_members;

-- 5d. SELECT permissions required for team tables under V31/V32
--    mathverse_app needs SELECT on teams and team_members for normal operations.
--    mathverse_deletion needs SELECT on teams and team_members (V32 grant).
SELECT
    t.tablename,
    has_table_privilege('mathverse_app', format('public.%I', t.tablename), 'SELECT')     AS app_can_select,
    has_table_privilege('mathverse_deletion', format('public.%I', t.tablename), 'SELECT') AS deletion_can_select
FROM (VALUES ('teams'), ('team_members')) AS t(tablename)
ORDER BY t.tablename;
-- Expected: both roles can SELECT on both tables.

-- 6. Protected-table privilege check for the ordinary runtime identity
--    (expected: SELECT/INSERT=true; UPDATE/DELETE/TRUNCATE=false)
SELECT
    p.table_name,
    has_table_privilege('mathverse_app', format('public.%I', p.table_name), 'SELECT')   AS can_select,
    has_table_privilege('mathverse_app', format('public.%I', p.table_name), 'INSERT')   AS can_insert,
    has_table_privilege('mathverse_app', format('public.%I', p.table_name), 'UPDATE')   AS can_update,
    has_table_privilege('mathverse_app', format('public.%I', p.table_name), 'DELETE')   AS can_delete,
    has_table_privilege('mathverse_app', format('public.%I', p.table_name), 'TRUNCATE') AS can_truncate,
    has_table_privilege('mathverse_app', format('public.%I', p.table_name), 'TRIGGER')  AS can_trigger
FROM (VALUES ('submissions'), ('score_events'), ('audit_logs')) AS p(table_name);

-- 6b. csv_preview_tokens privilege check (regression guard: setup_application_role.sql must re-grant
--    the V27 SELECT/INSERT/UPDATE after its blanket REVOKE ALL; DELETE must remain absent).
SELECT
    'csv_preview_tokens' AS table_name,
    has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'SELECT')   AS can_select,
    has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'INSERT')   AS can_insert,
    has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'UPDATE')   AS can_update,
    has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'DELETE')   AS can_delete,
    has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'TRUNCATE') AS can_truncate,
    has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'REFERENCES') AS can_references,
    has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'TRIGGER')  AS can_trigger;
-- Expected: can_select/can_insert/can_update = true; can_delete/can_truncate/can_references/can_trigger = false.

-- 6c. Assertions — fail if csv_preview_tokens grants drift from least privilege (SELECT/INSERT/UPDATE only, no DELETE).
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'SELECT')  THEN 1 ELSE 0 END)
    AS fail_if_csv_preview_tokens_missing_select;
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'INSERT')  THEN 1 ELSE 0 END)
    AS fail_if_csv_preview_tokens_missing_insert;
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'UPDATE')  THEN 1 ELSE 0 END)
    AS fail_if_csv_preview_tokens_missing_update;
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'DELETE')  THEN 0 ELSE 1 END)
    AS fail_if_csv_preview_tokens_has_delete;
SELECT 1 / (CASE WHEN has_table_privilege('mathverse_app', 'public.csv_preview_tokens', 'TRUNCATE') THEN 0 ELSE 1 END)
    AS fail_if_csv_preview_tokens_has_truncate;

-- 7. Competition-deletion-table DELETE must be exclusive to mathverse_deletion
SELECT
    p.table_name,
    has_table_privilege('mathverse_app', format('public.%I', p.table_name), 'DELETE') AS app_can_delete,
    has_table_privilege('mathverse_deletion', format('public.%I', p.table_name), 'DELETE') AS deletion_can_delete,
    has_table_privilege('mathverse_app', format('public.%I', p.table_name), 'TRUNCATE') AS app_can_truncate,
    has_table_privilege('mathverse_deletion', format('public.%I', p.table_name), 'TRUNCATE') AS deletion_can_truncate
FROM (VALUES
    ('submissions'),
    ('score_events'),
    ('qualifications'),
    ('round_scores'),
    ('round_participation'),
    ('round_questions'),
    ('tie_break_questions'),
    ('tie_break_participants'),
    ('tie_breaks'),
    ('rounds'),
    ('competition_teams'),
    ('competitions')
) AS p(table_name);

-- 8. Deletion identity must not be able to delete audit history
SELECT
    has_table_privilege('mathverse_deletion', 'public.audit_logs', 'INSERT') AS can_insert_audit,
    has_table_privilege('mathverse_deletion', 'public.audit_logs', 'DELETE') AS can_delete_audit;

-- 9. Schema privileges on public
SELECT
    has_schema_privilege('mathverse_app', 'public', 'USAGE') AS app_schema_usage,
    has_schema_privilege('mathverse_app', 'public', 'CREATE') AS app_schema_create,
    has_schema_privilege('mathverse_deletion', 'public', 'USAGE') AS deletion_schema_usage,
    has_schema_privilege('mathverse_deletion', 'public', 'CREATE') AS deletion_schema_create;

-- 9b. Deletion identity must not own the database or create database objects
SELECT
    pg_get_userbyid(datdba) = 'mathverse_deletion' AS deletion_owns_database,
    has_database_privilege('mathverse_deletion', current_database(), 'CREATE') AS deletion_db_create
FROM pg_database
WHERE datname = current_database();

-- 10. Database CONNECT privilege on the database to which this is connected
SELECT
    has_database_privilege('mathverse_app', current_database(), 'CONNECT') AS app_db_connect,
    has_database_privilege('mathverse_app', current_database(), 'CREATE') AS app_db_create,
    has_database_privilege('mathverse_deletion', current_database(), 'CONNECT') AS deletion_db_connect,
    has_database_privilege('mathverse_deletion', current_database(), 'CREATE') AS deletion_db_create;

-- 11. Sequence permissions (expected: 0 rows for UUID-only schema)
SELECT
    c.relname AS sequence_name,
    has_sequence_privilege('mathverse_app', c.oid, 'USAGE')  AS can_usage,
    has_sequence_privilege('mathverse_app', c.oid, 'SELECT') AS can_select,
    has_sequence_privilege('mathverse_app', c.oid, 'UPDATE') AS can_update
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public'
  AND c.relkind = 'S'
ORDER BY c.relname;

-- 12. Custom trigger function privileges in public schema
SELECT
    p.proname AS function_name,
    has_function_privilege('mathverse_app', p.oid, 'EXECUTE') AS can_execute
FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public'
ORDER BY p.proname;

-- 13. Flyway history table access for mathverse_app (expected: all false)
SELECT
    has_table_privilege('mathverse_app', 'public.flyway_schema_history', 'SELECT')   AS can_select,
    has_table_privilege('mathverse_app', 'public.flyway_schema_history', 'INSERT')   AS can_insert,
    has_table_privilege('mathverse_app', 'public.flyway_schema_history', 'UPDATE')   AS can_update,
    has_table_privilege('mathverse_app', 'public.flyway_schema_history', 'DELETE')   AS can_delete,
    has_table_privilege('mathverse_app', 'public.flyway_schema_history', 'TRUNCATE') AS can_truncate;

-- 14. Cascading foreign keys touching competition, shared-master, or audit data.
-- Expected rows: only the two V27 csv_preview_tokens cleanup constraints.
SELECT
    c.conname AS constraint_name,
    format('%I.%I', child_schema.nspname, child.relname) AS referencing_table,
    format('%I.%I', parent_schema.nspname, parent.relname) AS referenced_table,
    'CASCADE' AS on_delete_action
FROM pg_constraint c
JOIN pg_class child ON child.oid = c.conrelid
JOIN pg_namespace child_schema ON child_schema.oid = child.relnamespace
JOIN pg_class parent ON parent.oid = c.confrelid
JOIN pg_namespace parent_schema ON parent_schema.oid = parent.relnamespace
WHERE c.contype = 'f'
  AND c.confdeltype = 'c'
  AND child_schema.nspname = 'public'
  AND parent_schema.nspname = 'public'
  AND (
      child.relname = ANY(ARRAY[
          'admin_users', 'audit_logs', 'competitions', 'competition_teams',
          'csv_preview_tokens', 'qualifications', 'question_options', 'questions',
          'round_participation', 'round_questions', 'round_scores', 'rounds',
          'score_events', 'submissions', 'team_members', 'teams',
          'tie_break_participants', 'tie_break_questions', 'tie_breaks'
      ])
      OR parent.relname = ANY(ARRAY[
          'admin_users', 'audit_logs', 'competitions', 'competition_teams',
          'csv_preview_tokens', 'qualifications', 'question_options', 'questions',
          'round_participation', 'round_questions', 'round_scores', 'rounds',
          'score_events', 'submissions', 'team_members', 'teams',
          'tie_break_participants', 'tie_break_questions', 'tie_breaks'
      ])
  )
ORDER BY c.conname;

-- 15. Unreviewed cascading foreign keys (expected: 0 rows)
SELECT
    c.conname AS unexpected_cascade_constraint,
    format('%I.%I', child_schema.nspname, child.relname) AS referencing_table,
    format('%I.%I', parent_schema.nspname, parent.relname) AS referenced_table
FROM pg_constraint c
JOIN pg_class child ON child.oid = c.conrelid
JOIN pg_namespace child_schema ON child_schema.oid = child.relnamespace
JOIN pg_class parent ON parent.oid = c.confrelid
JOIN pg_namespace parent_schema ON parent_schema.oid = parent.relnamespace
WHERE c.contype = 'f'
  AND c.confdeltype = 'c'
  AND child_schema.nspname = 'public'
  AND parent_schema.nspname = 'public'
  AND (
      child.relname = ANY(ARRAY[
          'admin_users', 'audit_logs', 'competitions', 'competition_teams',
          'csv_preview_tokens', 'qualifications', 'question_options', 'questions',
          'round_participation', 'round_questions', 'round_scores', 'rounds',
          'score_events', 'submissions', 'team_members', 'teams',
          'tie_break_participants', 'tie_break_questions', 'tie_breaks'
      ])
      OR parent.relname = ANY(ARRAY[
          'admin_users', 'audit_logs', 'competitions', 'competition_teams',
          'csv_preview_tokens', 'qualifications', 'question_options', 'questions',
          'round_participation', 'round_questions', 'round_scores', 'rounds',
          'score_events', 'submissions', 'team_members', 'teams',
          'tie_break_participants', 'tie_break_questions', 'tie_breaks'
      ])
  )
  AND NOT (
      (c.conname = 'fk_csv_preview_tokens_admin'
       AND child.relname = 'csv_preview_tokens'
       AND parent.relname = 'admin_users')
      OR
      (c.conname = 'fk_csv_preview_tokens_competition'
       AND child.relname = 'csv_preview_tokens'
       AND parent.relname = 'competitions')
  )
ORDER BY c.conname;
