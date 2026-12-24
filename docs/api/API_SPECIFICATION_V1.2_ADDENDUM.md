# API Specification v1.2 Addendum — Team Competition Recovery

**Date:** 2026-12-08  
**Compatibility:** Sections 1–5 are additive clarifications to API Specification v1.2; existing contracts remain unchanged except for the stated Team state field, accepted-submission read endpoint, deterministic question order, and played-round results rule. Section 6 supersedes the earlier Super Over workflow contract on the existing Super Over route families; request/response alignment is required. No database schema change is specified by this addendum.

## 1. Team State — Current Round ID

`GET /api/v1/team/state` keeps its existing response and adds `round.roundId`:

```json
{
  "serverTime": "2026-12-08T10:30:00Z",
  "round": {
    "roundId": "00000000-0000-0000-0000-000000000001",
    "roundNumber": 1,
    "name": "Mind Maze",
    "status": "ACTIVE",
    "deadlineAt": "2026-12-08T10:45:00Z",
    "remainingSeconds": 900
  },
  "participation": { "status": "ELIGIBLE" },
  "paused": false
}
```

`round.roundId` is the UUID of the current round selected by the existing competition-state rules only when that round is `ACTIVE` or `PAUSED`, the authenticated Team has an `ELIGIBLE` participation row for it, and the participation round belongs to the resolved competition. It is `null` for other round states or when that participation/competition match cannot be established. If there is no current round, `round` remains `null`. Team identity is derived from the authenticated session; no Team ID request parameter is accepted.

## 2. Accepted Submissions — Team Recovery

### `GET /api/v1/team/rounds/{roundId}/submissions`

Returns accepted main-round submissions for the authenticated Team and requested eligible round. The backend validates the active Team, participation eligibility, round relationship, and competition relationship. Authorization is Team-only; callers cannot select another Team's data.

Response is `200 OK`, an array with only these fields:

```json
[
  {
    "questionId": "00000000-0000-0000-0000-000000000002",
    "selectedOptionId": "00000000-0000-0000-0000-000000000003",
    "status": "ACCEPTED"
  }
]
```

An empty array means the Team has no accepted submissions in that round. The projection never contains correctness, correct-option identifiers, points, awarded scores, or answer-key data. The authenticated Team ID is never accepted from the request.

Existing errors and security behavior apply: authentication is required; wrong-role or ineligible access is forbidden; unknown rounds return the existing not-found error contract.

## 3. Published Question Ordering

`GET /api/v1/team/rounds/{roundId}/questions` preserves the existing team-safe question fields and published-question selection. The response list is now ordered by `createdAt` ascending, then question UUID ascending as a deterministic tie-breaker. Its 1-based array position is the stable display question number; no mutable question-number column is added. Option ordering remains `optionLabel` ascending. This defines presentation order only and does not alter question selection or competition rules.

## 4. Team Results — Played Rounds Only

`GET /api/v1/team/results` keeps its existing response fields and returns a round result only when both conditions hold: the round is `RESULTS_PUBLISHED`, and the authenticated Team has an existing `round_participation` record for that round. Rounds without a participation record are omitted, even if results for those rounds have been published.

Participation is determined from the round-participation record, not from the round score. A participating Team's published round remains in the response when its score is zero. The response's `cumulativePoints` continues to sum that Team's published results for participated rounds through the current result; qualification status and visibility remain governed by the existing publication and verification rules. The response DTO and endpoint authorization are unchanged.

## 5. Data Model

No DDD entities, tables, constraints, triggers, or migrations change. The new response projection reads existing append-only submissions and returns only the fields required to restore a Team's accepted-answer state.

## 6. Super Over — Approved Workflow Contract

This section supersedes conflicting Super Over workflow descriptions in the earlier API v1.2 text. Super Over is a separate tie-break after Round 4; it is never Round 5. It awards no normal-competition points, does not change normal-round scores, and has independent Super Over pause/resume as well as existing global pause behavior.

### Eligibility and Admin selection

The Super Over may be created only after Round 4 results are verified and the backend confirms a tie at the maximum score. Compare the tied teams' Round 4 correct-answer counts; the comparison determines whether a Super Over remains necessary. If the teams are still tied, an authorized ACTIVE Admin manually selects the participating teams from the tied teams. The backend validates the selected set; teams are not enrolled automatically.

An Admin prepares five Hard, zero-point Super Over questions. The Admin selects one or two of those prepared questions for publication through the existing `POST /api/v1/admin/questions/publish-super-over` operation, with body `{ "questionIds": ["…"] }`. The IDs must be distinct and selected from the five prepared questions. Only that selected set is published and attached to the Super Over. All selected questions are available to participating teams simultaneously; there is no sequential question progression.

### Admin discovery (read-only; nothing is enrolled automatically)

**Eligible participant preview.** `GET /api/v1/admin/super-over/eligibility?competitionId={uuid}` (authorized ACTIVE Admin only; `competitionId` required) returns `200` with `SuperOverEligibilityView`. The read is available only after Round 4 results are `RESULTS_VERIFIED` or `RESULTS_PUBLISHED`; otherwise the existing `409 INVALID_STATE_TRANSITION` error applies (unknown competition `404`, invalid request `400`, wrong role `403`, unauthenticated `401`). Unknown Round 4 also returns `409`. The backend reuses the Super Over creation calculation: cumulative score = `SUM(round_scores.total_points)` across Rounds 1–4 of the same competition (missing rows = 0; Super Over excluded); only ACTIVE Round 4 `ELIGIBLE` teams are considered; teams are identified that are tied at the maximum cumulative score; their Round 4 correct-answer counts are compared; only teams still tied after that comparison are returned. It does not enroll participants; an authorized ACTIVE Admin manually selects at least two eligible teams at create time; existing Super Over creation validation (`POST /api/v1/admin/super-over`, including verified Round 4 + still-tied set + published one-or-two questions + one per competition) is unchanged.

```json
{
  "competitionId": "00000000-0000-0000-0000-000000000001",
  "round4Status": "RESULTS_VERIFIED",
  "maxCumulativeScore": 1350,
  "round4CorrectAnswers": 2,
  "eligibleTeams": [
    {
      "teamId": "00000000-0000-0000-0000-000000000002",
      "teamName": "Team Alpha",
      "cumulativeScore": 1350,
      "round4CorrectAnswers": 2
    }
  ]
}
```

`round4Status` is `RESULTS_VERIFIED` or `RESULTS_PUBLISHED`. `maxCumulativeScore` is the maximum cumulative score; `round4CorrectAnswers` is the Round 4 correct-answer count shared by the still-tied teams after comparison. `eligibleTeams[].cumulativeScore` equals `maxCumulativeScore`; `eligibleTeams[].round4CorrectAnswers` equals `round4CorrectAnswers`. `eligibleTeams` may contain one or fewer entries when earlier stages (no maximum-score tie, or the Round 4 correct-answer comparison resolving the tie) mean no Super Over is needed; at least two entries are required for create. Correct-answer counts appear only on this ADMIN discovery projection; they are never added to the normal leaderboard, team APIs, or Super Over team projections. No answer keys, per-question correctness, per-question awarded points, or secrets are returned.

**Prepared question discovery.** `GET /api/v1/admin/questions/super-over/prepared` (authorized ACTIVE Admin only) returns `200` `List<SuperOverPreparedQuestionView>` containing only eligible prepared `READY` questions with `questionScope = SUPER_OVER`, `difficulty = HARD`, `points = 0`, four options, scope/status validation applied. Content and selection fields: `id`, `questionScope`, `questionText`, `contentFormat`, `mediaUrl`, `mediaAltText`, `difficulty`, `points`, `status`, `createdAt`, `options[{ id, optionLabel, optionText, contentFormat, mediaUrl, mediaAltText }]`. Ordered by `createdAt` ascending then `id` ascending. No correct answers (`isCorrect`), answer keys, per-question awarded points, or secrets are returned. The Admin selects one or two distinct question IDs and publishes through the existing `POST /api/v1/admin/questions/publish-super-over` operation with body `{ "questionIds": ["…"] }`; existing question publication validation and workflow apply.

### Create and manually start

The existing `POST /api/v1/admin/super-over` operation creates the selected tie-break. Its request contract is:

```json
{
  "competitionId": "00000000-0000-0000-0000-000000000001",
  "participantTeamIds": [
    "00000000-0000-0000-0000-000000000002",
    "00000000-0000-0000-0000-000000000004"
  ],
  "durationSeconds": 300
}
```

`competitionId` identifies the Round 4 competition. `participantTeamIds` contains the Admin-selected teams that remain tied after the Round 4 correct-answer comparison. It must identify at least two eligible members of that tied set. The already-published one-or-two question selection is attached to this Super Over. `durationSeconds` is the single overall duration, in positive seconds, for the Super Over.

The existing `POST /api/v1/admin/super-over/{tieBreakId}/start-question` operation is the manual start action for the whole Super Over timer. At start, the backend records one authoritative `startedAt` and `deadlineAt` shared by all selected questions and participating teams. The API name is retained for compatibility; it does not mean questions start one at a time. At `serverNow >= deadlineAt`, the backend automatically ends the Super Over.

**Independent Super Over pause/resume.** An authorized ACTIVE Admin may call `POST /api/v1/admin/super-over/{tieBreakId}/pause` (ACTIVE -> PAUSED) and `POST /api/v1/admin/super-over/{tieBreakId}/resume` (PAUSED -> ACTIVE); no request body. Pause snapshots `remainingSecondsAtPause`, freezes the shared timer, rejects Team submissions while paused, and leaves `deadlineAt` unchanged until resume. Resume restores `deadlineAt` from the preserved remaining time (without consuming time spent paused), shifts every selected question's `deadlineAt` to that same restored shared deadline, clears `remainingSecondsAtPause`, and rejects any other current status. All selected questions remain available simultaneously. Pause/resume is independent of Round 1–4 pause/resume and `Competition.globalPaused`; it does not pause, resume, or otherwise alter Rounds 1–4. Both operations are concurrency-serialized, invalid transitions are rejected, and append-only `SUPER_OVER_PAUSED` / `SUPER_OVER_RESUMED` Admin audit events are recorded. Competition-wide pause, when separately active, still rejects Team submissions.

### Team questions and submissions

The existing Team Super Over read flow remains under:

- `GET /api/v1/team/super-over` — Team's Super Over state and separate Super Over results/standings; it is not the normal four-round leaderboard.
- `GET /api/v1/team/super-over/questions/current` — all one or two published questions for the active Super Over, available simultaneously. The response contains question content and options only; it never contains answer keys, correctness, or awarded points.
- `POST /api/v1/team/super-over/questions/{tieBreakQuestionId}/submissions` — accepts `{ "selectedOptionId": "..." }` for a selected question. The authenticated Team must be one of the Admin-selected participants. The server enforces the shared deadline and selected-option ownership. Super Over submissions award no normal-competition points and never update normal scores or leaderboard totals.

**Winner selection.** First count correctly answered published Super Over questions per participating Team. The Team with the highest correct-answer count wins. If counts are equal, the Team with the earliest server-authoritative `acceptedAt` of a correct submission wins. Incorrect submissions and submissions accepted after the shared deadline do not count; attempting every published question is not required. Submissions for questions outside the attached published Super Over set do not count. If no correct submission exists or the deciding timestamps are exactly tied, the result is UNRESOLVED. The server automatically closes the Super Over at the deadline. If no unique winner is determined, an authorized ACTIVE Admin resolves it through the existing `POST /api/v1/admin/super-over/{tieBreakId}/resolve` operation with a mandatory nonblank `resolutionNote` and selected `winnerTeamId`; the authenticated Admin is the actor and the action is audited. Event Lead is not an application role or entity.

Team views keep Super Over results/standings separate from normal-round results and the normal leaderboard. They expose no correctness or point awards. Any standings order and rank beyond the resolved winner must be supplied by the backend contract; the frontend must not invent a ranking rule.

### Implementation verification note (2026-12-08, source-audited)

The audited backend now conforms to the approved workflow on the existing route families (`SuperOverController`/`SuperOverService`, `QuestionController.publish-super-over`, Flyway V9/V17/V18):
- Create requires `competitionId`, `participantTeamIds` (>=2 distinct, must be eligible Round 4 ACTIVE max-cumulative-score teams still tied after Round 4 correct-answer comparison), and positive `durationSeconds`. Duplicate Super Over per competition is rejected (DB unique index + service lock).
- Super Over is created only when Round 4 is `RESULTS_VERIFIED` or `RESULTS_PUBLISHED` and a verified winning-position max-score tie exists; Round 4 correct-answer comparison is applied before accepting selected participants.
- Admin publishes one or two questions via `POST /api/v1/admin/questions/publish-super-over` with `{ "questionIds": [...] }`; selected IDs must be distinct, belong to the five prepared READY SUPER_OVER/HARD/0-point questions, and only selected questions are attached/started.
- Manual start (`POST /admin/super-over/{tieBreakId}/start-question`) starts the whole Super Over once (READY -> ACTIVE), sets one shared `startedAt`/`deadlineAt` for the tie break and all selected slots, and rejects global-paused/invalid states.
- Admin discovery (read-only, correct-answer counts only here, never on normal leaderboard or team APIs): `GET /api/v1/admin/super-over/eligibility?competitionId=...` returns teams still tied at maximum cumulative score across rounds 1–4 after Round 4 correct-answer comparison, available once Round 4 is `RESULTS_VERIFIED`/`RESULTS_PUBLISHED`; `GET /api/v1/admin/questions/super-over/prepared` returns prepared READY SUPER_OVER HARD zero-point questions for selecting one or two `questionIds`; nothing is auto-enrolled.
- Team current questions endpoint returns all active selected questions simultaneously as a JSON array of `TeamQuestionView` (no answer keys/correctness/points). Team submission accepts `{ "selectedOptionId" }` for a `tieBreakQuestionId`; server enforces participant membership, ACTIVE state (rejecting Super Over-specific or competition-wide pause), shared deadline, option ownership, and idempotent one-answer-per-team-per-question behavior (same selected option returns the already-accepted submission; a different option conflicts).
- Resolution requires ACTIVE admin, UNRESOLVED state, mandatory nonblank `resolutionNote`, and `winnerTeamId` that is a registered participant; action is audited.
- Independent Super Over pause/resume freezes and restores Super Over deadline/remaining seconds. Existing global competition pause/resume also freezes/restores Super Over as before; independent Super Over pause/resume does not change competition-wide or Round 1–4 pause. No Team pause/resume endpoint is added.

Verified contract gaps / tensions (other items; no backend change made here):
- The addendum states "awards zero points" for submissions, while V18 + service store isolated `points_awarded` as `0/100` for Super Over submissions (`SUPER_OVER_POINTS_AWARDED = 100`) for winner/standing calculation; these points are never written to `score_events`/`round_scores` and do not affect normal leaderboard scores. Team/admin views expose Super Over `standings[].score` (isolated aggregate) and admin/standing projections must be treated as Super Over-only.
- `SuperOverTeamView` does not include `startedAt`/`closedAt`/`resolutionNote`; `SuperOverStandingView` has no rank field (frontend must not invent ranks). The addendum's stale "not yet conform" note is superseded by this verification.
