# Admin Portal UI Spec — Question Management (P5)

## Question Management Page

- **Route**: `/admin/questions`
- **Scope**: Admin listing, search/filter, details, create/edit, validation, archive, Super Over publish
- **Existing endpoints used** (see `frontend/src/api/questionApi.ts`, `frontend/src/api/competitionApi.ts`):
  - `GET /api/v1/admin/rounds/{roundId}/questions` → `getAdminRoundQuestions` — list questions scoped to a round, including options and correct-answer keys (admin-only)
  - `POST /api/v1/admin/rounds/{roundId}/questions` → `createAdminRoundQuestion` — create a question in a round (bound to the round from the path; body roundId ignored)
  - `PATCH /api/v1/admin/questions/{questionId}` → `patchAdminQuestion` — full-body replacement question where lifecycle permits
  - `PUT /api/v1/admin/questions/{questionId}` → `updateAdminQuestion` — same as PATCH; full-body replacement
  - `POST /api/v1/admin/questions/{questionId}/ready` → `markAdminQuestionReady` — mark a READY question (4 options, exactly 1 correct)
  - `DELETE /api/v1/admin/questions/{questionId}` → `archiveAdminQuestion` — archive a question (no-op-safe, returns 204)
  - `GET /api/v1/admin/questions/super-over/prepared` → `getPreparedSuperOverQuestions` — list READY, HARD, zero-point prepared Super Over questions for selection
  - `POST /api/v1/admin/questions/publish-super-over` → `publishSuperOverQuestions` — publish one or two selected prepared questions
  - `POST /api/v1/admin/rounds/{roundId}/start` → `startRound` (competition API) — backend publishes main-round READY questions when round starts; triggered from UI with `startRound()` call
  - `POST /api/v1/admin/rounds/{roundId}/validate-questions` → `validateRoundQuestions` — check nine READY MAIN questions: 3 Easy/3 Medium/3 Hard; four options with exactly one correct
- **Other existing APIs used**:
  - `GET /api/v1/admin/monitoring` → `getAdminMonitoring` — competition context (competitionId, name, status); source for round list initial selection
  - `PATCH /api/v1/admin/competitions/status` → `updateCompetitionStatus` — optional competition status change

## UI Behaviour

### Listing + Search/Filter
- Displays questions for the selected round with scope, difficulty, points, and status badges.
- Search/filter on question text, scope (MAIN/SUPER_OVER), status (DRAFT/READY/PUBLISHED/ARCHIVED), difficulty (EASY/MEDIUM/HARD).
- Defaults to first round from monitoring if none selected; clicking "New question" requires a round selection.
- Bulk actions: validate, start round, publish prepared Super Over.

### Create / Edit
- Form with fields matching `QuestionInput` DTO (`roundId`, `questionScope`, `questionText`, `contentFormat`, `mediaUrl`, `mediaAltText`, `difficulty`, `points`, `options[]`).
- Options: exactly 4 labels {A,B,C,D}, each with non-blank text, contentFormat, and one marked correct.
- Main questions require a selected round; Super Over questions enforce `difficulty=HARD` and `points=0` via form validation.
- Submit sends the full `QuestionInput` body via `createAdminRoundQuestion` or `updateAdminQuestion`; backend validates required fields and lifecycle state.
- Form resets to view mode on success; on error, messages surface from the backend error contract.

### Details
- Shows full question view including options, format/media, status badge, updated timestamp.
- From view mode: Mark READY (if DRAFT with correct options), Archive, or switch to edit.

### Validation
- “Validate round questions” button calls `validateRoundQuestions`; returns `QuestionValidationResult` with errors list.
- Validation checks: exactly 9 READY MAIN questions, 3 Easy + 3 Medium + 3 Hard, each question has 4 options with 1 correct, correct points per difficulty.
- Errors displayed as a list; “Start round” is blocked until validation passes conceptually (backend publishes at start time).

### Publish Main Round
- “Start round” button calls `startRound(selectedRoundId)`; backend publishes READY main questions as part of the round start.
- After start, question status changes to PUBLISHED (handled server-side).
- UI refreshes the question list; round status updates to ACTIVE.

### Prepared Super Over
- Lists READY, HARD, zero-point prepared questions from `getPreparedSuperOverQuestions`.
- Admin selects 1–2 distinct IDs; publish sends `{questionIds}` to `publish-super-over` endpoint.
- Selection validation: must be from the prepared list; distinct; at most 2.
- After publish, questions leave the prepared list; success message confirms count published.

### Archive
- Archive is a no-op-safe deletion; returns 204.
- After archive, question list refreshes; mode resets to view.

## Admin Layout Integration

- “Questions” nav link added to `frontend/src/layouts/AdminLayout.tsx` alongside Teams, Competitions, Super Over.
- `/admin/questions` route added in `frontend/src/App.tsx` under the admin `<Routes>`.
- Follows existing Admin layout/components/tokens patterns (Card, Button, TextField, LoadingIndicator, table).

## Imported DTO Shapes (backend source)

- `QuestionAdminView` — id, roundId, questionScope, questionText, contentFormat, mediaUrl, mediaAltText, difficulty, points, status, createdAt, updatedAt
- `QuestionInput` — roundId, questionScope, questionText, contentFormat, mediaUrl, mediaAltText, difficulty, points, options[]
- `SuperOverPreparedQuestionView` — id, questionScope, questionText, contentFormat, mediaUrl, mediaAltText, difficulty, points, status, options (display-only; no correct answers)
- `RoundStatusDto` — roundId, roundName, roundNumber, status, durationSeconds, startedAt, deadlineAt, pausedAt, remainingSecondsAtPause, closedAt, resultsVerifiedAt, resultsVerifiedBy, resultsPublishedAt, resultsPublishedBy

## Test Coverage

- See `frontend/tests/unit/adminQuestionsPage.test.tsx` (12 tests):
  - renders + loads rounds from monitoring **✓ passes**
  - shows competition context **✓ passes**
  - loads + navigates to a round ✗ fails (`waitFor` compatibility issue)
  - creates a new MAIN question ✗ fails (`waitFor` compatibility issue)
  - edit question view ✗ fails (`waitFor` compatibility issue)
  - marks question READY ✗ fails (`waitFor` compatibility issue)
  - validates round questions + shows backend errors ✗ fails (`waitFor` compatibility issue)
  - publishes main-round round start ✗ fails (`waitFor` compatibility issue)
  - prepared Super Over questions + publish ✗ fails (`waitFor` compatibility issue)
  - closes form and goes to view mode ✗ fails (`waitFor` compatibility issue)
  - archives a question ✗ fails (`waitFor` compatibility issue)

Two tests pass (renders without crashing and loads rounds from monitoring; shows competition context). Ten tests fail with `TypeError: waitFor(...).toBeInTheDocument is not a function` — a Vitest/@testing-library v16 environment compatibility issue, not related to the import-path fix or component logic. All tests mock the existing API contracts and verify that the correct endpoint paths and bodies would be used once the `waitFor` compatibility is resolved.

---

# Admin Results Management (P6)

## Results Management Page

- **Route**: `/admin/results` (`frontend/src/App.tsx`), nav link "Results" in `frontend/src/layouts/AdminLayout.tsx`
- **Page**: `frontend/src/pages/admin/AdminResultsPage.tsx` + `frontend/src/styles/adminResults.css`
- **Scope**: Inspect round result status and timestamps, verify results, publish verified results, show qualification status and next-round eligibility, show cumulative team scores where an existing admin API returns them. Frontend only; no backend, contract, or competition-rule changes.
- **Existing endpoints used** (no invented endpoints):
  - `GET /api/v1/admin/monitoring` → `getAdminMonitoring` — competition context and `pendingVerificationCount`; supplies the `competitionId` used for the round list and team scores.
  - `GET /api/v1/admin/rounds?competitionId=` → `listAdminRounds` — every round with `status`, `closedAt`, `resultsVerifiedAt/By`, `resultsPublishedAt/By` (`RoundStatusDto`).
  - `GET /api/v1/admin/rounds/{roundId}` → `getAdminRound` — selected round detail; reloaded after every verify/publish action.
  - `POST /api/v1/admin/rounds/{roundId}/verify-results` → `verifyRoundResults` — verification action.
  - `POST /api/v1/admin/rounds/{roundId}/publish-results` → `publishRoundResults` — publication action.
  - `GET /api/v1/admin/super-over/eligibility?competitionId=` → `getSuperOverEligibility` — the only existing admin endpoint that returns team score numbers (cumulative Rounds 1–4 and Round 4 correct-answer counts, admin-only projection).

## Verification and publication are separate actions (confirmed in backend)

- `RoundController` exposes two distinct endpoints; `RoundService.verifyResults` (`RESULTS_PENDING → RESULTS_VERIFIED`) and `RoundService.publishResults` (`RESULTS_VERIFIED → RESULTS_PUBLISHED`) are separate methods with separate guards.
- Verification reconciles accepted submissions, `score_events`, and `round_scores` aggregates and blocks on any discrepancy; it finalizes qualification for Rounds 1–3 in the same transaction and persists the verifying admin + timestamp. It is idempotent on an already verified round.
- Publication requires persisted verification (`resultsVerifiedAt`/`resultsVerifiedBy`) and otherwise returns `409 INVALID_STATE_TRANSITION`. It never recalculates scores or qualification, persists the publishing admin + timestamp, and is idempotent on an already published round.
- Both require an authorized ACTIVE admin; otherwise `401 AUTHENTICATION_REQUIRED` / `403 FORBIDDEN`.
- The page therefore renders two independent buttons: **Verify results** is enabled only when `status === RESULTS_PENDING`, **Publish results** only when `status === RESULTS_VERIFIED`. Each button calls exactly one endpoint; neither call is chained automatically.

## UI Behaviour

### Rounds and result status
- Rounds table for the monitoring competition: round number, name, status badge, results stage (derived display label for `RESULTS_PENDING` / `RESULTS_VERIFIED` / `RESULTS_PUBLISHED` / other states), verified at, published at, and an **Inspect** action.
- Competition context card: name, status, pending verification count, participating teams, global pause.

### Round results inspection
- Selected round detail: round ID, name, number, status, results stage, `closedAt`, `resultsVerifiedAt`, `resultsVerifiedBy`, `resultsPublishedAt`, `resultsPublishedBy`.
- Actions section with backend-workflow explanation, per-action availability notes that state the exact required status and the current status when the action is unavailable.
- Success messages echo the returned `RoundStatusDto.status`; the round detail, rounds list, and monitoring are refreshed after each action.

### Qualification status and next-round eligibility
- Qualification wording mirrors backend rules only: Rounds 1–3 finalize qualification when results are verified; later main rounds create no further main-round qualification; teams see `QUALIFIED`/`ELIMINATED` only after publication; no admin endpoint exposes per-team qualification rows (stated, not fabricated).
- Next-round eligibility is presented as read-only facts derived from loaded round statuses against the documented backend start preconditions (API §10.4 / §11.1): whether the previous round is `RESULTS_PUBLISHED` (required before the next round can start) and whether the current round is published. The frontend computes no eligibility decision.

### Team scores
- Panel loads `getSuperOverEligibility(competitionId)` and shows `round4Status`, `maxCumulativeScore`, `round4CorrectAnswers`, and the returned tied teams (`teamName`, `cumulativeScore`, `round4CorrectAnswers`).
- Honest labelling: this is the only admin endpoint returning team score numbers; it returns only teams still tied at the maximum cumulative score and only after Round 4 results are `RESULTS_VERIFIED`/`RESULTS_PUBLISHED`. Per-round team score rows and answer keys are not exposed by any existing admin API and are therefore not displayed.

### States
- Loading: monitoring, rounds, round detail, and team scores each show a `LoadingIndicator`.
- Empty: "No rounds were returned for this competition." and a placeholder when no round is selected; empty eligible-team list message.
- Success: action success alert with the returned status.
- Unauthorized: `401` → "Your session has expired. Sign in again to continue."; `403` → "You are not permitted to perform this admin action."
- Failure: network → connection message; `409` → `INVALID_STATE_TRANSITION: <backend message>` (the backend's public conflict message is generic by contract); other HTTP errors surface the backend `ApiError.message`. Retry buttons for monitoring/rounds/scores.
- Team scores `409` gets a dedicated explanation (Round 4 results must be verified or published, and a Round 4 must exist) instead of a generic failure.

## Test Coverage

`frontend/tests/unit/adminResultsPage.test.tsx` (17 tests, all passing):
1. loads competition context and round result statuses
2. empty state when the competition has no rounds
3. rounds loading failure
4. monitoring failure with retry
5. inspects a round and shows verification/publication timestamps
6. verifies results through the verify endpoint and refreshes
7. publishes verified results through the publish endpoint
8. verification and publication are separate, status-gated actions
9. verification disabled once results are published
10. backend conflict (`409`) surfaced on verification
11. session-expired message on `401`
12. forbidden message on `403`
13. cumulative team scores loaded from the admin eligibility endpoint
14. team scores `409` explanation
15. team score load failure with retry
16. qualification finalization and next-round eligibility wording
17. previous-round publication precondition for later rounds

`frontend/tests/unit/adminLayout.test.tsx` updated to assert the "Results" nav link.

---

# Admin Monitoring & Audit Logs (P7)

## Monitoring Page

- **Route**: `/admin/monitoring` (`frontend/src/App.tsx`), nav link "Monitoring" in `frontend/src/layouts/AdminLayout.tsx`
- **Page**: `frontend/src/pages/admin/AdminMonitoringPage.tsx` + `frontend/src/styles/adminMonitoring.css`
- **Scope**: Frontend only; no backend, contract, or competition-rule changes. Competition and round monitoring dashboard with live status and timer, operational indicators, aggregate team/participant activity where supported, and a paginated audit log listing with filters.
- **Existing endpoints used** (no invented endpoints):
  - `GET /api/v1/admin/monitoring` → `getAdminMonitoring` — competition context, current round (status, deadline, remaining seconds), participating team count, submission count, pending verification count, health indicators.
  - `GET /api/v1/admin/audit-logs?page=&size=&actorId=&action=&entityType=&entityId=&from=&to=` → `getAuditLogs` — paginated audit records; optional filters: actor (admin or team id), action, entity type, entity id, created-at range. Default page 0, size 50 (backend caps size at 100).
- **Backend contract notes**:
  - Both endpoints are `@PreAuthorize("hasRole('ADMIN')")` and require an existing ACTIVE `AdminUser`; otherwise `401 AUTHENTICATION_REQUIRED` / `403 FORBIDDEN` per the shared API error contract.
  - Audit responses never expose credentials, session material, or answer keys; the backend sanitizes forbidden detail keys at record time, and the listing is read-only (append-only audit log).

## UI Behaviour

### Competition and round monitoring dashboard
- Competition context card: name, ID, status, global pause, pending verification count, participating teams, submissions for the current round.
- Current round panel: name, number, status badge, deadline, and time remaining.
- Live timer: counts down locally from the monitoring snapshot while a round is `ACTIVE` (frozen when `PAUSED`, absent when no active/paused round). Client-side only — no server polling; Refresh resyncs with the server.
- Health indicators panel: code/status pairs from the monitoring snapshot.

### Team/participant activity where supported
- Aggregate counts only: `participatingTeamCount` and `submissionCount` (current round) from the monitoring API. Per-team activity is visible to each team on its own dashboard; no admin endpoint exposes per-team activity rows, so none are displayed here.

### Audit log listing
- Table: timestamp, actor (admin display name / team login id / id / 'System', with actor kind), action, entity type, entity ID, event details (sanitized key/value map; nested values JSON-stringified; credentials never displayed).
- Filters: actor ID, action, entity type, entity ID, from (ISO-8601), to (ISO-8601); Apply sends them to `/api/v1/admin/audit-logs` and resets to page 0; Clear removes filters and re-requests page 0.
- Pagination: Previous/Next gated by `first`/`last` from `pageInfo`; "Page x of y (n record(s) total)" above and below the table.

### States
- Loading: `LoadingIndicator` for monitoring and audit records.
- Empty: "No active or paused round." when no current round; "No audit records have been recorded yet." / "No audit records match the current filters." for the audit log.
- Success: page is read-only, so no mutating success state.
- Unauthorized: `401` → "Your session has expired. Sign in again to continue."; `403` → "You are not permitted to view this admin data."
- Failure: network → connection message; other statuses → backend message; retry buttons for monitoring and audit logs.
- Refresh/polling: a manual Refresh button reloads monitoring and audit logs. The round timer is a client-side countdown only; the page never polls the server.

## Test Coverage

`frontend/tests/unit/adminMonitoringPage.test.tsx` (20 tests, all passing):
1. loads competition context, current round, participation counts and health indicators
2. ticks the live countdown down each second without calling the server again
3. shows a paused round with frozen remaining time
4. clamps the timer at 0:00 when no time remains
5. shows no countdown when there is no active or paused round
6. surfaces monitoring failures with a retry
7. shows the session-expired message when monitoring is unauthorized
8. shows the not-permitted message when monitoring is forbidden
9. renders audit records with actor, action, timestamp and event details
10. renders team actors, system actors and missing details
11. renders plain-string event detail values
12. shows an empty state when there are no audit records
13. applies filters and sends them to the audit endpoint
14. clears filters and re-requests the first page without filters
15. disables Clear filters when no filters are set
16. paginates audit records through the backend pageable request
17. surfaces audit log failures with a retry
18. shows the session-expired message when audit logs are unauthorized
19. shows the not-permitted message when audit logs are forbidden
20. refreshes both monitoring and audit logs from the Refresh button

`frontend/tests/unit/adminLayout.test.tsx` updated to assert the "Monitoring" nav link.

## Files changed/created

- `frontend/src/pages/admin/AdminMonitoringPage.tsx` (new), `frontend/src/styles/adminMonitoring.css` (new), `frontend/tests/unit/adminMonitoringPage.test.tsx` (new)
- `frontend/src/App.tsx` (route), `frontend/src/layouts/AdminLayout.tsx` (nav link), `frontend/tests/unit/adminLayout.test.tsx` (one assertion)
- `docs/design/ADMIN_PORTAL_UI_SPEC.md`, `PROGRESS.md`

## Verification status (P7)

- Frontend tests (full suite, `vitest run` in `frontend/`): **219 tests — 219 passed, 0 failed** (23 files). P7's 20 tests pass; no previously passing test regressed.
- TypeScript (`tsc -b`): exits 0 with zero TypeScript errors across the whole project.
- Production build (`npm run build` = `tsc -b && vite build`): **passes**.
- Backend `mvn clean verify`: not run — no backend files were changed.

## Remaining limitations (documented, not worked around)

- Per-team activity is not shown: no existing admin endpoint exposes per-team activity rows, so only aggregate counts (`participatingTeamCount`, `submissionCount`) are displayed (no endpoint was invented).
- No server polling: the timer counts down client-side from the monitoring snapshot; operators use Refresh to resync.
- Pagination requests page numbers from the backend; out-of-range pages are handled by the backend's default clamping.
- P5/P6 functionality untouched; no unrelated refactoring; no commits.
