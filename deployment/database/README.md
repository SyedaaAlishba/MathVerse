# Database Deployment — PostgreSQL

Planning and configuration documentation for the **PostgreSQL** database.

## Status

- **Engine:** PostgreSQL 19 (managed via Flyway migrations in `backend/src/main/resources/db/migration/`)
- **Hosting Provider:** To be finalized
- **Local Development:** See `deployment/local/docker-compose.yml`

## Append-Only Table Protection (`V12` & `V13`)

`submissions`, `score_events`, and `audit_logs` are append-only tables:
- **`V12`** enforces row-level `BEFORE UPDATE OR DELETE` immutability triggers.
- **`V13`** adds statement-level `BEFORE TRUNCATE` triggers (`fn_prevent_append_only_truncate()`) on `submissions`, `score_events`, and `audit_logs` because PostgreSQL `TRUNCATE` does not fire row-level `BEFORE DELETE` triggers.
- **`V31`** moves the permanent competition-deletion path to `mathverse_deletion`.
  The trigger allows deletion of `submissions` and `score_events` only in a
  transaction using that identity with the transaction-local deletion setting.
  `mathverse_app` has no DELETE privilege on either protected table.
- **`V32`** grants `SELECT, DELETE` on `teams` and `team_members` to
  `mathverse_deletion` and revokes `DELETE` on `team_members` from `mathverse_app`.

## Foreign-Key Cascade Review Gate

Do not add or change an `ON DELETE CASCADE` relationship touching competition,
submission/scoring, shared team/question, or audit data without a security review.
The only currently approved cascades in this scope are V27's
`csv_preview_tokens` references to `admin_users` and `competitions`; these remove
ephemeral preview tokens, not competition records or audit history.

The post-migration grant script fails if these expected relationships change or
if another cascade touches the reviewed tables. The read-only
[`verify_role_privileges.sql`](verify_role_privileges.sql) query reports the
allowlisted cascades and returns unexpected cascades separately (expected: zero
rows). Any approved change must update the allowlist and verification together.

## Role & Privilege Separation

MathVerse separates the **trusted migration/owner account** from the **least-privilege application runtime account**:

1. **Migration / Owner Role (`mathverse_user`)**
   - Owns all 16 application tables, indexes, constraints, and triggers.
   - Executes Flyway migrations (`spring.flyway.user` / `spring.flyway.password`).
   - **Must NOT be used** as the normal Spring Boot runtime datasource account.

2. **Application Runtime Role (`mathverse_app`)**
   - Used by Spring Boot at runtime (`spring.datasource.username` / `spring.datasource.password`).
   - `LOGIN`, `NOSUPERUSER`, `NOCREATEDB`, `NOCREATEROLE`, `NOREPLICATION`, `NOINHERIT`.
   - Does **not** own any tables and cannot `ALTER TABLE`, `DROP`, or disable triggers.
   - Has **no `TRUNCATE`** privileges on any table.
   - **`audit_logs`:** `SELECT, INSERT` only.
   - **`submissions`, `score_events`:** `SELECT, INSERT` only; no `UPDATE`, `DELETE`, `TRUNCATE`, `REFERENCES`, or `TRIGGER` privileges.
   - **`teams`:** `SELECT, INSERT, UPDATE` (service deletion is limited to teams not linked to any competition; foreign keys also prevent deleting referenced teams). `mathverse_app` does NOT have DELETE on `teams` — DELETE is delegated exclusively to `mathverse_deletion` via V32.
   - **`admin_users`, `questions`:** `SELECT, INSERT, UPDATE`.
   - **Other operational tables:** `team_members` and `question_options` have `SELECT, INSERT, UPDATE, DELETE`; `competitions`, `rounds`, `round_participation`, `round_scores`, `qualifications`, `tie_breaks`, `tie_break_questions`, `competition_teams`, and `round_questions` have `SELECT, INSERT, UPDATE`; `tie_break_participants` has `SELECT, INSERT` only.
   - **Competition-deletion tables:** `mathverse_app` has no `DELETE` on `competitions`, `rounds`, `competition_teams`, `round_questions`, `round_participation`, `round_scores`, `qualifications`, `tie_breaks`, `tie_break_questions`, `tie_break_participants`, `submissions`, or `score_events`. Only `mathverse_deletion` receives the workflow's required `DELETE` privileges.

3. **Competition Deletion Role (`mathverse_deletion`)**
   - A separate `LOGIN`, `NOINHERIT` identity used only by the dedicated deletion transaction pool.
   - Has no memberships, ownership, schema creation, database creation, or role-management privileges.
   - Receives `SELECT` on the deletion workflow's required tables, `UPDATE` on `questions`, `INSERT` on `audit_logs`, and `DELETE` only on competition-owned tables deleted by `CompetitionDeletionExecutor`.
   - Additionally receives `SELECT, DELETE` on `teams` and `team_members` via V32.
   - Cannot delete `audit_logs`, change schema objects, or truncate tables. Its credentials are configured separately as `DB_DELETION_USERNAME` and `DB_DELETION_PASSWORD`; they are not used by the normal datasource or Flyway.

## Provisioning & Verification

Provision roles before Flyway and privileges through migrations plus the post-migration
application-grant script. All three roles (`mathverse_user`, `mathverse_app`,
`mathverse_deletion`) must exist before Flyway starts. `mathverse_app` must exist
before V19 and `mathverse_deletion` before V31. V32 requires `mathverse_deletion` to
exist (V31 enforces this prerequisite). The complete application-grant script is a
post-migration step because its unconditional table grants require the tables to exist.

1. As a PostgreSQL administrator, create only missing roles with
   [`bootstrap_roles.sql`](bootstrap_roles.sql). Existing roles are checked but
   not altered; unsafe attributes or memberships on the migration, runtime, or
   deletion identities stop the script.
   The bootstrap contains no passwords or database/table grants.
   ```text
   psql -X -v ON_ERROR_STOP=1 -d postgres -f deployment/database/bootstrap_roles.sql
   ```
2. PostgreSQL roles are cluster-wide. Set passwords interactively with
   `\password` only for roles newly created in step 1; retain existing role
   credentials and do not rotate them as part of database provisioning. Never
   put passwords in SQL files or commands. The fixed role names cannot have
   different passwords per database on the same PostgreSQL cluster. Keep the
   deletion credential distinct from the ordinary runtime credential.
3. Create the target database owned by `mathverse_user`. Choose its name explicitly
   (for example `mathverse_staging`); do not assume it is `mathverse`.
4. Configure `DB_URL`, `DB_USERNAME=mathverse_app`,
   `DB_DELETION_USERNAME=mathverse_deletion`,
   `DB_MIGRATION_USERNAME=mathverse_user`, and separate passwords for all
   identities. Only the deletion transaction path receives the deletion
   datasource; ordinary repositories and Flyway must not use it.
5. Run Flyway as `mathverse_user`. V31 revokes competition-deletion-table
   DELETE from `mathverse_app` and grants the dedicated deletion role the
   required scoped table privileges. V32 grants `SELECT, DELETE` on `teams`
   and `team_members` to `mathverse_deletion` and revokes `DELETE` on
   `team_members` from `mathverse_app`. Provision `mathverse_deletion` with a
   separate secret before V31 is applied (V31 enforces this prerequisite).
6. After Flyway has created all application tables, run
   [`setup_application_role.sql`](setup_application_role.sql) as a PostgreSQL
   administrator, connected to the same target database. Its required
   `target_database` psql variable must match the connected database:
   ```text
   psql -X -v ON_ERROR_STOP=1 -v target_database=mathverse_staging -d mathverse_staging -f deployment/database/setup_application_role.sql
   ```
7. Run [`verify_role_privileges.sql`](verify_role_privileges.sql) against the
   same target to verify role attributes, table ownership, and privileges.

`setup_application_role.sql` resets direct application grants without restoring
competition-deletion-table DELETE to `mathverse_app`, retains the least-privilege table
policy, and revokes blanket default privileges. Future Flyway migrations that
add tables must explicitly grant only the required privileges to each role;
the deletion role must remain exclusive to the deletion workflow.
