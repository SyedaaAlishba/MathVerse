# MathVerse Backend — Service Architecture Plan

**Status:** Updated & Aligned with Approved Decisions  
**Stack:** Java 21, Spring Boot 3.4.3, Spring Data JPA, PostgreSQL 19, Flyway (`V1`–`V31`)
**Authoritative References:** PRD v1.6 (`docs/prd/`), DDD v1.4 (`docs/ddd/`), API Specification (`docs/api/`), QA & Testing Plan (`docs/qa/`)

---

## 1. Architecture Overview

- All business logic, state transitions, authorization checks, and transaction boundaries live in `@Service` classes using **constructor injection**.
- Controllers and repositories contain **no** business logic; controllers never expose JPA entities directly.
- **Append-only discipline:** `SubmissionService`, `ScoringService`, and `AuditLogService` only pass **new** entity instances (`id == null`) to `AppendOnlyRepository.save()`, ensuring `EntityManager.persist()` (pure `INSERT`) and never `merge()`.
- **Database-first enforcement:** PostgreSQL `V1`–`V31` constraints and triggers remain authoritative; services perform matching transactional validation and row-level locking (`PESSIMISTIC_WRITE`).
- **Runtime identity separation:** Ordinary repositories use `mathverse_app`; only the permanent competition-deletion executor uses `mathverse_deletion`.

### Current PostgreSQL roles and permissions

- `mathverse_app` is the ordinary application runtime role. It has no ownership, role memberships, schema-creation, database-creation, or `TRUNCATE` privileges. Its effective `DELETE` privileges are limited to `teams`, `team_members`, and `question_options`. It has no `DELETE` on competition-deletion data, including `competitions`, `rounds`, `competition_teams`, `round_questions`, `round_participation`, `round_scores`, `qualifications`, `tie_breaks`, `tie_break_questions`, `tie_break_participants`, `submissions`, or `score_events`; it also cannot delete `audit_logs`.
- `mathverse_app` has `SELECT, INSERT` on `submissions`, `score_events`, and `audit_logs`; `SELECT, INSERT, UPDATE` on ordinary mutable competition and question tables; and `SELECT, INSERT` on `tie_break_participants`. `question_images` receives `SELECT, INSERT` when present. The authoritative complete grant list and its post-migration assertions are in [`setup_application_role.sql`](../../deployment/database/setup_application_role.sql).
- `mathverse_deletion` is a separate `LOGIN`, `NOINHERIT` role with no memberships or object ownership. V31 gives it `SELECT` on the deletion workflow's required tables, `INSERT` on `audit_logs`, `UPDATE` on `questions`, and `DELETE` on `submissions`, `score_events`, `qualifications`, `round_scores`, `round_participation`, `round_questions`, `tie_break_questions`, `tie_break_participants`, `tie_breaks`, `rounds`, `competition_teams`, and `competitions`. It cannot delete audit history or team/question master rows.
- V31 ([`V31__separate_competition_deletion_privileges.sql`](../../backend/src/main/resources/db/migration/V31__separate_competition_deletion_privileges.sql)) checks role attributes, memberships, and ownership; removes `PUBLIC`/`mathverse_app` access to competition-deletion `DELETE`/`TRUNCATE`; verifies the runtime role's effective deletion boundary; and updates the append-only triggers to require both `current_user = 'mathverse_deletion'` and the transaction-local deletion setting. The post-migration grant script reasserts the expected role boundary.

### Permanent competition deletion

The HTTP controller requires an active authenticated Admin. `CompetitionDeletionService` and `CompetitionDeletionExecutor` also enforce the Admin authority and bind the actor ID to the authenticated principal; the executor reloads the active Admin from the database.

The ordinary and deletion paths use **separate Hikari data sources, EntityManagerFactories, and transaction managers**. They may point at the same `DB_URL`, but do not share a connection or transaction. The executor performs the final eligibility checks, ordered row deletes, shared-question update, and deletion-audit insert through the deletion EntityManager in one `competitionDeletionTransactionManager` transaction. A failure rolls back that transaction, including the audit event. The controller's earlier authentication lookup is not part of this transaction; the executor revalidates the Admin inside it.

`DB_DELETION_USERNAME` and `DB_DELETION_PASSWORD` are currently configured in the backend process and used only by the lazy deletion pool. Separate pools isolate ordinary SQL sessions, but do not isolate the credential from code running in that process.

---

## 2. Service Responsibilities & Dependencies

| Service | Package | Key Methods & Responsibilities | Repositories | Service Dependencies | Transaction Boundary |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `AuditLogService` | `audit` | `recordEvent(...)`, `getAuditLogs(...)` — Append-only audit trail with structured `JSONB` `details` (no secrets/passwords) | `AuditLogRepository` | None | `@Transactional` (write), `@Transactional(readOnly = true)` (reads) |
| `AuthService` | `auth` | `authenticateTeam(...)`, `authenticateAdmin(...)` — Verify credentials against `password_hash`, enforce `ACTIVE` status, record `TEAM_LOGIN`/`ADMIN_LOGIN` (+ failed attempts) | `TeamRepository`, `AdminUserRepository` | `AuditLogService` | `@Transactional(readOnly = true)` + audit write |
| `TeamService` | `team` | `previewImport(...)`, `importTeams(...)`, `getTeams(...)`, `updateTeamStatus(...)`, `resetTeamPassword(teamId, newTemporaryPassword, reason, actingAdmin)` — Transactional CSV import (2–3 members), Admin password reset (stores secure hash only, never logs plaintext, does not return a credential; response is `{teamId,status=PASSWORD_RESET,resetAt}`; credential delivery is external; logs `ACCOUNT_RECOVERY_COMPLETED`) | `TeamRepository`, `TeamMemberRepository` | `AuditLogService` | `@Transactional` (writes), `@Transactional(readOnly = true)` (reads) |
| `CompetitionService` | `competition` | `getCompetition(...)`, `updateStatus(...)` — Competition lifecycle (`NOT_STARTED` → `ACTIVE` → `COMPLETED`) | `CompetitionRepository`, `RoundRepository` | `AuditLogService` | `@Transactional` / `@Transactional(readOnly = true)` |
| `CompetitionDeletionService` | `competition` | `preview(...)`, `deleteCompetition(...)` — Admin-authorized preview and delegation of permanent deletion | `CompetitionRepository` | `CompetitionDeletionExecutor` | Preview uses the ordinary persistence unit; deletion delegates to the dedicated transaction |
| `CompetitionDeletionExecutor` | `competition` | `deleteCompetition(...)` — Revalidates the active Admin, confirmation, status/blockers, then deletes only the selected competition's records and appends its audit event | Deletion EntityManager | `AuditLogService` (event construction) | One `@Transactional` transaction using `competitionDeletionTransactionManager` |
| `QuestionService` | `question` | `createQuestion(...)`, `updateDraftQuestion(...)`, `markReady(...)`, `archiveQuestion(...)`, `getRoundQuestionsForTeam(...)` (never exposes `is_correct`) | `QuestionRepository`, `QuestionOptionRepository`, `RoundRepository`, `AdminUserRepository` | `AuditLogService` | `@Transactional` / `@Transactional(readOnly = true)` |
| `RoundService` | `round` | `startRound(roundId, adminId)` (requires previous round `RESULTS_PUBLISHED` for R2–R4, validates 9 `READY` questions, publishes, sets `started_at`/`deadline_at`), `pauseRound(roundId, adminId)`, `resumeRound(roundId, adminId)`, `adjustRoundTimer(roundId, adminId, ...)` (authenticated ACTIVE Admin-only, no Event Lead approval or mandatory reason, updates shared `deadline_at` when `ACTIVE` or `remaining_seconds_at_pause` when `PAUSED`, does not pause/resume/close, logs `ROUND_TIMER_ADJUSTED` with `admin_id`, `previous_deadline`, `new_deadline`, `timestamp`), `closeExpiredRounds()` (automatic at `server_now >= deadline_at`; no manual early close) | `RoundRepository`, `CompetitionRepository`, `QuestionRepository`, `TeamRepository`, `RoundParticipationRepository`, `RoundScoreRepository` | `AuditLogService`, `ScoringService` | `@Transactional` with `PESSIMISTIC_WRITE` lock on `Round` |
| `SubmissionService` | `submission` | `submitAnswer(...)` — Validates team `ACTIVE`, round `ACTIVE` (not `PAUSED`), `server_now < deadline_at`, `ELIGIBLE` participation, option belongs to question; inserts `Submission` (idempotent on `uq_submissions_team_question`); delegates scoring to `ScoringService` | `SubmissionRepository`, `RoundRepository`, `RoundParticipationRepository`, `QuestionRepository`, `QuestionOptionRepository`, `TeamRepository` | `ScoringService` | `@Transactional` (single atomic tx) |
| `ScoringService` | `scoring` | `recordMainRoundScore(submission)` (creates `ScoreEvent` for correct main-round submissions & updates `RoundScore` in same tx; `V12` trigger only validates, never creates `ScoreEvent`), `reconcileRoundScores(roundId)` | `ScoreEventRepository`, `RoundScoreRepository` | None | `@Transactional(propagation = MANDATORY)` |
| `LeaderboardService` | `leaderboard` | `getLeaderboard(...)` — Computes `SUM(round_scores.total_points)` DESC (excludes Super Over; equal points = equal rank) | `RoundScoreRepository`, `TeamRepository`, `RoundRepository` | None | `@Transactional(readOnly = true)` |
| `QualificationService` | `qualification` | **Two separate operations:**<br>1. `verifyRoundResults(roundId)` (**Automatic system operation** after round closure & score calculation, `RESULTS_PENDING` → `RESULTS_VERIFIED`): automatically reconciles accepted `Submission`s, `ScoreEvent`s, and `RoundScore` totals, and calculates qualification outcomes (60% cumulative thresholds: `810`/`1620`/`2430`). If reconciliation succeeds, marks `RESULTS_VERIFIED` (ready for publication) and logs `RESULTS_VERIFIED` & `QUALIFICATION_FINALIZED`. If reconciliation fails, blocks publication and generates an Admin alert. Admin does not manually verify individual submissions or scores.<br>2. `publishRoundResults(roundId, adminId)` (**Admin operation**, `RESULTS_VERIFIED` → `RESULTS_PUBLISHED`): sets `results_published_at`, makes results & Qualified/Eliminated status visible to teams, creates next-round `RoundParticipation` & `RoundScore`, logs `RESULTS_PUBLISHED`. Next round can start only after `RESULTS_PUBLISHED` (Admin manually starts next round). | `QualificationRepository`, `RoundRepository`, `RoundScoreRepository`, `RoundParticipationRepository`, `AdminUserRepository` | `ScoringService`, `AuditLogService` | `@Transactional` |
| `SuperOverService` | `superover` | `createSuperOver(...)` (after Round 4 `RESULTS_VERIFIED`/`RESULTS_PUBLISHED` when ≥2 teams share max cumulative points), `activateQuestionSlot(...)`, `pauseSuperOver(...)`, `resumeSuperOver(...)`, `evaluateActiveSlot(...)` (row-locked `TieBreak`, highest correct-answer count then earliest correct `TIMESTAMPTZ`, otherwise `UNRESOLVED`) | `TieBreakRepository`, `TieBreakQuestionRepository`, `TieBreakParticipantRepository`, `SubmissionRepository`, `QuestionRepository`, `RoundRepository`, `TeamRepository` | `LeaderboardService`, `AuditLogService` | `@Transactional` with `PESSIMISTIC_WRITE` lock on `TieBreak` |

---

## 3. Dependency Order & Implementation Roadmap

1. **Task 05.2 (First Coding Task):** `AuditLogService`
2. **Task 05.3:** `TeamService` & `AuthService`
3. **Task 05.4:** `CompetitionService` & `QuestionService`
4. **Task 05.5:** `ScoringService` & `RoundService`
5. **Task 05.6:** `SubmissionService`
6. **Task 05.7:** `LeaderboardService` & `QualificationService`
7. **Task 05.8:** `SuperOverService`

---

## 4. Schema & Document Consistency Notes

- **Schema:** All columns required for separate verification/publication (`results_verified_at` and `results_published_at`), `adjustRoundTimer()` (`deadline_at` and `remaining_seconds_at_pause`), and `resetTeamPassword()` (`teams.password_hash`) were already present by V13; the V31 deletion-role change does not add schema columns.
- **Foreign-key delete actions:** Competition-deletion and shared-history relationships must remain restrictive unless a security review approves an exception. The current intentional `ON DELETE CASCADE` relationships are V27's `csv_preview_tokens` → `admin_users` and `csv_preview_tokens` → `competitions`; the read-only verification script reports these and flags any additional cascade touching deletion, shared-master, or audit tables. Review any change to an existing cascade as well as any new one.
- **PRD v1.6 vs. Approved Decisions:** PRD Section 15.4.B mentions Event Lead approval for outage timer adjustments, whereas the approved decision for `RoundService.adjustRoundTimer()` allows an authenticated ACTIVE Admin to adjust the shared timer without Event Lead approval or a mandatory reason field.
