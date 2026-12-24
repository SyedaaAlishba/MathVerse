# Team Portal UI Specification

> **Status:** Design specification (Phase 3 foundation). No UI implementation in this task.
> **Source:** Moved and structured from `MATHVERSE UI_UX & SCREEN FLOW SPECIFICATION.pdf` (v1.0, Development Baseline) participant/related sections, aligned with `CONTEXT.md` and PRD/DDD/API rules.
> **Visual references (non-production):**
> - `docs/design/references/leaderboard-reference/01_leaderboard.png`
> - `docs/design/references/competition-reference/02_awaiting_room.png`
> - `docs/design/references/competition-reference/03_competition_question.png`
> - `docs/design/references/results-reference/04_round_result.png`
> - `docs/design/references/login-reference/MathVerse_01_Login.png` (login reference only; login screen is not redesigned/specified here beyond existing flow context)

This document preserves the existing four team-screen specifications. Do not redesign or omit requirements during implementation.

---

## Global Participant Rules (apply to all four screens)

### Participant flow
`Team Login -> Team Dashboard -> Waiting Screen -> Round Instructions -> Active Competition -> Round Completed -> Results Publication -> Leaderboard`

### User category
- **Team / Participant** only. Separate interface and access permissions from Admin.

### UI state handling (must be implemented)
| State | Expected UI behavior |
|---|---|
| Loading | Show loading indicator |
| API Error | Display understandable error |
| Internet Disconnected | Show connection warning |
| Session Expired | Redirect to login |
| Round Waiting | Display waiting screen |
| Round Active | Display competition interface |
| Round Paused | Show paused status and frozen timer |
| Round Closed | Disable answer submission |
| Submission Accepted | Show confirmation |
| Already Submitted | Show existing submission status |

- The frontend must never assume that an action succeeded until the backend confirms it.

### Design and usability requirements
- The interface must be responsive.
- The competition screen must work on the team's laptop.
- Important controls must be easy to identify.
- Timer visibility must be clear.
- Question navigation must be simple.
- Submission confirmation must be visible.
- Participants must not see unauthorized scores or answer keys.
- Admin actions must provide clear confirmation feedback.
- Destructive or irreversible actions should require confirmation.

### Navigation and access restrictions
- TEAM users can access participant screens only.
- ADMIN users can access administrative screens only.
- Teams cannot navigate to another team's private information.
- Admin-only controls must not appear in the participant interface.
- Direct URL access must still be protected by backend authorization.

### Acceptance criteria relevant to these screens
1. Teams can log in and access their dashboard.
2. Participants can navigate all nine questions.
3. Teams can submit answers and see submission confirmation.
4. Timer and round states remain synchronized with the backend.
5. Correctness and scores remain hidden during active rounds.
6. Published results and leaderboard display correctly.
8. UI responds appropriately to errors and network interruptions.
9. Participant and Admin interfaces enforce their respective access restrictions.

### Data / security invariants (non-negotiable)
- Frontend never decides validity, deadline, score, qualification, or winner - backend + PostgreSQL enforce.
- No answer keys, `isCorrect`, per-question awarded points, or explanations to teams during an active round.
- Server/database time is authoritative; timer must reflect authoritative server time.
- One final answer per question; cannot change; no duplicate scoring; late answers not accepted.
- Qualification is backend enforced (810 / 1620 / 2430 cumulative thresholds); no manual overrides.
- Leaderboard: cumulative points DESC; equal points = equal rank (1,2,2,4). Correct-answer count and submission speed are not ranking criteria. Super Over excluded.

---

## 1. Leaderboard

**Reference:** `docs/design/references/leaderboard-reference/01_leaderboard.png`

### Purpose
Show the competition's live team standings in a clear, read-only view. Active-round standings are provisional; Admin-published final results remain authoritative.

### Layout & components (required)
- Team ranking.
- Team name.
- Cumulative score, labeled Provisional while rounds are active and final when published.
- Qualification information where applicable.

### Data & behavior
- The Team leaderboard is available live during active rounds; Admin publication is not required to display provisional standings.
- Accepted answers update provisional standings using backend-provided scores and ranks. Do not compute or infer scores/ranks client-side.
- Admin-published final results remain authoritative. Publication controls final results and qualification visibility, not live leaderboard visibility.
- Ranking rule (approved baseline): cumulative points DESC; **equal points = equal rank** (1,2,2,4). Correct-answer count and submission speed are not ranking criteria.
- Super Over is excluded from leaderboard/main score display.
- Label active-round standings **Provisional**; authenticated teams only.
- Qualification information is shown only where applicable and only after publication/verification rules allow it.

### Interactions
- Read-only screen (no team mutation actions).
- Loading state while fetching.
- Understandable API error state.
- Empty/no-standings state must be handled clearly; do not infer unpublished scores or ranks client-side.

### Restrictions
- TEAM users only; no admin controls.
- Teams cannot navigate to another team's private information.
- No answer keys, correctness, per-question awarded points, or explanations.
- No manual rank editing or client-side tie-breaking.

---

## 2. Awaiting Room / Instructions

**Reference:** `docs/design/references/competition-reference/02_awaiting_room.png`

This screen covers the pre-round participant holding/instruction flow (Waiting Screen + Round Instructions Screen) as defined in the UI/UX spec.

### 2A. Team Dashboard / Waiting Screen

#### Purpose
Confirm team identity and show current competition/round waiting state before active play.

#### Layout & components (required)
- Team name.
- Team login status.
- Competition status.
- Next round information.
- Waiting message before the competition or next round.

#### Behavior
- Display when the participant is authenticated but no round is currently active for interaction (or when waiting for next round/start/publication flow as controlled by backend state).
- Refresh/poll or react to backend state changes so the team moves forward when the competition process allows.
- Session-expired state redirects to login.

### 2B. Round Instructions Screen

#### Purpose
Show the round briefing before the team enters active competition.

#### Layout & components (required)
- Round name.
- Round duration.
- Number of questions.
- Competition instructions.
- Start/wait status as controlled by the competition process.

#### Behavior
- Instructions are informational; the competition process (backend state) controls when the round becomes active.
- Do not expose question content, answer keys, or scoring internals beyond approved instructions.
- Round duration/number of questions must match authoritative round configuration.

### Interactions (both)
- Loading indicator during data fetch.
- Understandable error on API failure.
- Connection warning on internet disconnect.
- Waiting/paused/status messaging must be clear and non-ambiguous.

### Restrictions
- TEAM users only.
- No admin controls (start/pause/resume/close/adjust/publish are admin-only).
- Frontend must not assume transition success until backend confirms state.

---

## Super Over (separate from the four-round flow)

### Awaiting Room access

- Super Over is a conditional tie-break after verified Round 4 results. It is not Round 5 and must not appear as a normal round.
- The Team reaches Super Over through the existing Awaiting Room flow when backend state confirms that the authenticated Team is a selected participant.
- Teams not selected by the Admin remain in the normal post-Round-4 flow and cannot open or submit to the tie-break.

### Active Super Over

- Show the one or two Admin-selected, published Hard questions together at the same time. Do not show a question sequence or per-question timer.
- Show one shared, server-authoritative overall timer. Disable submissions when the backend reports the Super Over ended, expired, paused (Super Over-specific or competition-wide), or globally paused.
- Allow a participating Team to submit an answer to each available question once, subject to backend acceptance and idempotency. Show accepted/locked state without correctness feedback.
- Do not display points for Super Over answers. Main-round scores remain unchanged.

### Separate results and standings

- After completion or Admin resolution, show the Super Over outcome and its separate participant standings from backend data. Keep this information separate from normal-round results and the normal leaderboard.
- The backend supplies the winner and any standings order/ranks. The UI must not calculate a ranking or infer a winner from question answers.
- Do not show answer keys, per-answer correctness, or awarded points. Show a clear waiting/expired state while the overall deadline or unresolved Admin decision is pending.
- Admin has independent Super Over pause/resume; it is not Round 1–4 global pause/resume. While Super Over is PAUSED, its shared timer is frozen and Team submissions are disabled; no Team pause control is provided.

### Verified backend API integration (2026-12-08 audit)

Use existing endpoints only; do not invent routes/fields. All endpoints require authenticated session + CSRF for POST.

| UI need | Endpoint | Request | Verified response / behavior |
|---|---|---|---|
| Detect participant Super Over state | `GET /api/v1/team/super-over` | none | `200 SuperOverTeamView { tieBreakId, competitionId, status: READY|ACTIVE|PAUSED|COMPLETED|UNRESOLVED, currentQuestionNumber, deadlineAt, remainingSecondsAtPause, winnerTeamId, participating, questions[], standings[] }`. `questions[]` items are `SuperOverQuestionSlotView { tieBreakQuestionId, questionNumber, questionId, durationSeconds, startedAt, deadlineAt, closedAt }`. `standings[]` is empty unless status is COMPLETED/UNRESOLVED; item is `{ teamId, teamName, score }` (Super Over-only aggregate; no rank field). |
| Load active simultaneous questions | `GET /api/v1/team/super-over/questions/current` | none | `200 TeamQuestionView[]` (1-2 selected questions). Team-safe only (`id, questionScope, questionText, contentFormat, mediaUrl, mediaAltText, difficulty, points, options[{id, optionLabel, optionText, contentFormat, mediaUrl, mediaAltText}]`); no answer keys/correctness/awarded points. Backend rejects when team is not a participant, Super Over is not ACTIVE/PAUSED, or selected slots are not active. |
| Submit answer for a selected question | `POST /api/v1/team/super-over/questions/{tieBreakQuestionId}/submissions` | JSON `{ "selectedOptionId": UUID }` | `201 SubmissionResponse { status:"ACCEPTED", submissionId, questionId, acceptedAt, alreadyAccepted }`. `tieBreakQuestionId` is the path slot id from team view/questions flow. Server enforces ACTIVE (not paused/globally paused), shared deadline, participant membership, option belongs to question, one accepted answer per team/question (idempotent retry returns already accepted). |

Required UI state handling (exact):
- `401` / session expired -> redirect to login.
- `403` not a selected participant / forbidden -> show non-participant post-Round-4 state; do not expose Super Over data.
- `404` no Super Over / unknown slot -> show waiting/no-tie-break state (not an error leak).
- `409/400` invalid state (not active, paused, deadline passed, duplicate/invalid selection) -> show backend message-safe state: paused/frozen, ended, already submitted, or unavailable; never assume success.
- Loading/disabled submit while request in flight; after accepted response mark that question submitted/locked.
- Timer uses `deadlineAt`/`remainingSecondsAtPause` and status from backend; when PAUSED show frozen remaining time; when COMPLETED/UNRESOLVED show separate outcome/standings panel.

Genuine contract gap to handle explicitly: backend standings include `score` (isolated Super Over aggregate, currently 100 per correct submission; never normal-round score). The Team UI must not present this as normal points/leaderboard points and must follow the approved "no point awards" presentation rule unless product approval changes. Do not compute winner/rank client-side.

---

## 3. Live Competition

**Reference:** `docs/design/references/competition-reference/03_competition_question.png`

### Purpose
Primary participant screen for answering the active round's MCQ questions under a shared timer.

### Layout & components (required)
- Round name and number.
- Countdown timer.
- Nine-question navigation panel.
- Question text.
- Four MCQ options.
- Submit Answer button.
- Answered and unanswered indicators.
- Submission confirmation.

### Behavior (required)
- All nine questions are accessible during the active round.
- Teams can answer questions in any order.
- Teams can navigate between unanswered questions.
- Each question allows one final submission.
- Submitted answers cannot be changed.
- The interface must not reveal correctness or points during an active round.
- The timer must reflect authoritative server time.

### Submission & state handling
- Submit action sends only the allowed submission payload; no client-supplied correctness, points, team id, or timestamps.
- On submit, show loading/disabled state for the action until backend confirms.
- On accepted submission: show submission confirmation and mark question as answered/submitted.
- On already submitted: show existing submission status; keep answer locked.
- On round paused: show paused status and frozen timer; disable answer submission.
- On round closed / deadline passed: disable answer submission.
- On internet disconnected: show connection warning; do not assume submission succeeded.
- On session expired: redirect to login.
- On API error: display understandable error.

### Layout/UX constraints
- Competition screen must work on the team's laptop.
- Timer visibility must be clear at all times.
- Question navigation must be simple and show answered/unanswered status.
- Important controls (question nav, option selection, submit) must be easy to identify.
- Submission confirmation must be visible.

### Restrictions
- TEAM users only; no admin controls.
- No answer keys, no correctness, no per-question awarded points, no explanations during active round.
- No manual early close.
- No per-team pause.
- Direct URL access protected by backend authorization.

---

## 4. Round Results

**References:** `docs/design/references/results-reference/04_round_result.png`

This screen covers the post-round completion and published-results flow (Round Completed + Results Screen) as defined in the UI/UX spec.

### 4A. Round Completed Screen

#### Purpose
Confirm round completion/submission state while results are not yet published.

#### Layout & components (required)
- Round completion message.
- Submission status.
- Waiting-for-results message.

#### Behavior
- Show after round is closed/completed for the team view.
- Scores and answer correctness must remain hidden until Admin publication.
- Clear waiting state until backend indicates results are published.

### 4B. Results Screen

#### Purpose
Show verified, published round outcome for the team.

#### Layout & components (required)
- Round score.
- Cumulative score.
- Correct answer count, where approved for publication.
- Qualification status.

#### Visibility / behavior
- Visible after Admin verification and publication.
- Verification and publication are separate admin actions; team sees published results only when backend marks them published.
- Teams see qualification only after publication.
- Qualification thresholds (cumulative): 810 after R1, 1620 after R2, 2430 after R3; R4 has no further main qualification.
- Correct answer count is shown only where approved for publication by the backend contract.

### Interactions
- Loading indicator during fetch.
- Understandable API error state.
- Connection warning on disconnect.
- Session expired redirects to login.

### Restrictions
- TEAM users only.
- No unpublished scores/correctness/answer keys.
- No client-side qualification decision.
- No admin verification/publish controls.

---

## Visual Direction Notes (Team Portal)

- Use the unified MathVerse cosmic theme from `DESIGN_SYSTEM.md`.
- 70% neutral deep-space surfaces, 20% purple structure/interaction, 10% pink/orange accent.
- Team portal may use richer cosmic atmosphere than Admin, but readability and timer/question clarity come first.
- Respect reduced-motion preferences; keep animations minimal and purposeful.

## Implementation Handoff Checklist

- [ ] Map each screen to existing backend contracts before building.
- [ ] Keep TEAM/Admin route guards intact.
- [ ] Use server-authoritative timer/state.
- [ ] Handle loading/error/disconnected/session-expired/paused/closed/submitted states.
- [ ] Do not expose answer keys/correctness/points during active rounds.
- [ ] Verify against reference screenshots and this spec.
