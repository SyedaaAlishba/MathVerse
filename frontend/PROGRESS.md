# 2026-12-09 — P6 Admin Results Management (frontend, existing APIs only)

**Scope (P6 only):** `/admin/results` Admin Results Management UI. No P7 work, no backend/DB/contract/competition-rule changes, no unrelated refactoring, no commits.

**Inspected existing contracts (no invented APIs):**
- Backend: `RoundController` (`GET /api/v1/admin/rounds`, `GET /api/v1/admin/rounds/{roundId}`, `POST /{roundId}/verify-results`, `POST /{roundId}/publish-results`; class-level `@PreAuthorize("hasRole('ADMIN')")` + `resolveAdmin` requiring an ACTIVE `AdminUser`), `RoundService.verifyResults` / `RoundService.publishResults` (two separate methods with separate state guards, both idempotent; reconciliation of submissions/`score_events`/`round_scores` before verification; publication requires persisted `resultsVerifiedAt`/`resultsVerifiedBy`), `RoundStatusDto`, `RoundStatus`, `AdminService`/`AdminMonitoringResponse` (`pendingVerificationCount`), `SuperOverController` `GET /api/v1/admin/super-over/eligibility` + `SuperOverEligibilityView`/`SuperOverEligibilityTeamView` (the only admin endpoint returning team score numbers), `QualificationService` (`MAX_QUALIFYING_ROUND_NUMBER = 3`, qualification finalized inside verification), `ApiExceptionHandler` (conflict body is the generic `publicMessage` with code `INVALID_STATE_TRANSITION`), `SecurityConfig` (deny-by-default, JSON 401/403), API Specification §10.2–§10.5 / §11.1 and API Addendum §6.
- Frontend: existing `competitionApi.ts` (`listAdminRounds`, `getAdminRound`, `verifyRoundResults`, `publishRoundResults` — already present and unchanged), `monitoringApi.ts`, `superOverApi.ts` (`getSuperOverEligibility`), `httpClient` error normalization, `types/api.ts` (`RoundStatusDto`, `SuperOverEligibilityView`), Card/Button/LoadingIndicator. No endpoint, DTO field, or business rule invented.

**Verified before implementing:** verification and publication are **separate** backend actions (two endpoints, two service methods; publish returns 409 until verification is persisted), so the UI exposes two independent, status-gated buttons and never chains them.

**Implemented (frontend):**
- Route/nav: `/admin/results` route in `frontend/src/App.tsx`; "Results" link in `frontend/src/layouts/AdminLayout.tsx`.
- Page: `frontend/src/pages/admin/AdminResultsPage.tsx` + `frontend/src/styles/adminResults.css`.
  - Rounds + result status: rounds table for the monitoring competition (number, name, status badge, results stage, verified at, published at, Inspect) plus a competition context card (status, pending verification count, participating teams, global pause).
  - Round results inspection: full `RoundStatusDto` detail (`closedAt`, `resultsVerifiedAt/By`, `resultsPublishedAt/By`) via `getAdminRound`, reloaded after every action.
  - Verify: `verifyRoundResults(roundId)` enabled only for `RESULTS_PENDING`; otherwise an explicit required-vs-current status note.
  - Publish: `publishRoundResults(roundId)` enabled only for `RESULTS_VERIFIED`; otherwise an explicit note. The two calls are independent — never chained.
  - Qualification status + next-round eligibility: read-only wording mirroring backend rules (Rounds 1–3 finalize qualification on verification; later main rounds create no further main-round qualification; teams see `QUALIFIED`/`ELIMINATED` only after publication; no admin endpoint exposes per-team qualification rows) plus previous/next-round facts derived from loaded round statuses against documented start preconditions (API §10.4 / §11.1). No eligibility decision is computed in the frontend.
  - Team scores: `getSuperOverEligibility(competitionId)` panel (`round4Status`, `maxCumulativeScore`, `round4CorrectAnswers`, tied teams), labelled as the only admin endpoint returning team score numbers; `409` handled with the documented Round 4 precondition.
  - States: loading indicators for monitoring/rounds/detail/scores; empty states (no rounds, no selection, no tied teams); success alert echoing the returned status; `401` → session-expired wording, `403` → not-permitted wording, `409` → `INVALID_STATE_TRANSITION: <message>`, network → connection message; retry buttons. Answer keys are never requested or displayed (this page does not use the admin questions endpoint).

**Admin UI documentation:** appended an "Admin Results Management (P6)" section to `docs/design/ADMIN_PORTAL_UI_SPEC.md` (route, endpoints, separate-action confirmation, behaviour, states, limitations, tests).

**Tests added/updated:**
- `frontend/tests/unit/adminResultsPage.test.tsx` — 17 tests, all passing: round list + context, empty state, rounds failure, monitoring failure + retry, inspect + timestamps, verify call + refresh, publish call, status-gated separate actions, verify disabled after publication, `409` conflict, `401` unauthorized, `403` forbidden, team scores success, team scores `409`, team scores failure + retry, qualification/next-round wording, previous-round precondition.
- `frontend/tests/unit/adminLayout.test.tsx` — added assertion for the new "Results" nav link.

**Files changed/created:**
- `frontend/src/pages/admin/AdminResultsPage.tsx` (new), `frontend/src/styles/adminResults.css` (new), `frontend/tests/unit/adminResultsPage.test.tsx` (new)
- `frontend/src/App.tsx` (route), `frontend/src/layouts/AdminLayout.tsx` (nav link), `frontend/tests/unit/adminLayout.test.tsx` (one assertion)
- `docs/design/ADMIN_PORTAL_UI_SPEC.md`, `PROGRESS.md`

**Verification status (P6):**
- Frontend tests (full suite, `npm test` in `frontend/`): **199 tests — 199 passed, 0 failed** (P5's 10 pre-existing failures are now fixed — see P5 section below). P6 added 17 tests, all passing; no previously passing test regressed.
- Focused run of `adminResultsPage.test.tsx` + `adminLayout.test.tsx`: **23/23 passed**.
- Production build (`npm run build` = `tsc -b && vite build`): **passes** — `tsc -b` exits 0 with zero TypeScript errors across the whole project (P5 files included), and `vite build` completes successfully.
- Backend `mvn clean verify` — not run: no backend files were changed.

**Remaining limitations (documented, not worked around):**
- No existing admin endpoint exposes per-round team score rows or per-team qualification records, so the page does not show them (no endpoint was invented). Team score numbers appear only through the admin Super Over eligibility preview (cumulative Rounds 1–4, tied teams only, available after Round 4 is verified/published).
- The backend conflict response body is generic by contract (`The requested state transition is not allowed`), so the UI shows the error code plus the documented precondition instead of internal reconciliation details.
- Pre-existing P5 breakage (10 failing tests + build errors) remains out of P6 scope. Note: `PROGRESS.md` and the P5 test/component files were being modified concurrently by another session during P6; P6 did not touch them.

---

# 2026-12-09 P5 Admin Question Management

**Scope (P5 only):** Admin Question Management UI. No other Admin modules started. No backend, DB, contract, competition-rule, or unrelated refactor changes, no commits.

**Investigation of the 10 remaining P5 failures (evidence from the actual rendered DOM):**
- The claim that jsdom splits the "Round 1" text into separate DOM text nodes is **false**. Vitest dumps of the rendered DOM show `<p data-testid="round-info" role="paragraph" aria-label="Round 1">Round 1</p>` — "Round 1" is a **single intact text node**. `screen.getByText("Round 1")` matches it whenever the component is actually mounted; **jsdom is not the cause of any failure**.
- Real cause 1 (tests 4–10): those tests never called `render()`. After RTL's `afterEach cleanup()` the document body was empty, so every query found nothing. Their `document.querySelectorAll('p[role="paragraph"]')` + `Array.find(...)` + `expect(roundParagraph).not.toBeNull()` checks passed **vacuously** (`find` returns `undefined`, which is not `null`). A `getByText("Round 1")` in those tests would fail only because nothing was mounted — not because of text splitting.
- Real cause 2 (test 3): the component rendered two buttons both with visible text "New question", so `getByText("New question")` threw "Found multiple elements". Component root cause: a duplicate button (`aria-label="Select a round"`, visible text "New question") alongside the real "New question" button.
- Real cause 3 (all 10): the component stub never called the mocked APIs (`onCreate`/`onMarkReady`/`onValidate`/`onStartRound`/`onArchive` were no-ops), so every API-call assertion failed; test 7 asserted async validation errors synchronously without awaiting; the broken `aria-label="Round {round.roundNumber}"` template literal (missing `${}`) stored a literal label.
- Real cause 4 (queries): in this jsdom/RTL version, `role="paragraph"` elements compute an **empty accessible name** (both `aria-label` and text content are ignored by the accessible-name computation), so `getByRole("paragraph", { name: "Round 1" })` cannot match by name. Button roles and labelable inputs (`getByRole("button")`, `getByLabelText`) work correctly.

**Fixes applied (P5 files only):**
- `frontend/src/pages/admin/AdminQuestionsPage.tsx`: removed the duplicate "New question" button; fixed `aria-label` to `` `Round ${round.roundNumber}` ``; wired all form/actions to the mocked API functions (`createAdminRoundQuestion`, `markAdminQuestionReady`, `validateRoundQuestions` with rendered error display, `startRound`, `archiveAdminQuestion`, `publishSuperOverQuestions`); mounted-page fetch of prepared Super Over questions via `getPreparedSuperOverQuestions`; wired the textarea `onChange` and form controls; removed dead code (unused `React` import, unused `monitoring`/`makeQuestion`/unused state). All TS errors in the file resolved.
- `frontend/tests/unit/adminQuestionsPage.test.tsx`: added the missing `render()` calls to tests 4–10; replaced the vacuous `querySelectorAll`/`textContent` checks with queries against the actual rendered DOM (`getByText` for intact paragraph text, since `role="paragraph"` names are empty in this environment); buttons via `getByRole("button", { name })`; textarea via `getByLabelText("Question text")`; test 7 awaits `findByText` for the async backend errors; `beforeEach` now supplies resolved mock defaults for every API the page calls; removed unused imports (`Route`/`Routes`, `httpClient` helpers, unused questionApi functions); fixed the types import path to `../../src/types/api`; imported `startRound` from `../../src/api/competitionApi`. No test was skipped, weakened, or removed — all 12 original tests still run with the same assertions.

**Files changed:**
- `frontend/tests/unit/adminQuestionsPage.test.tsx` — test file (queries fixed to actual DOM, missing `render()` calls added, async assertions awaited, import path `../../types/api` → `../../src/types/api`, `startRound` imported, unused imports removed)
- `frontend/src/pages/admin/AdminQuestionsPage.tsx` — component (duplicate button removed, broken `aria-label` template literal fixed, API handlers wired, dead code removed)
- `frontend/src/styles/adminQuestions.css` — styles (unchanged)
- `PROGRESS.md`

**Verification status (P5):**
- P5 `adminQuestionsPage.test.tsx`: **12/12 passed** (was 2/12).
- Full frontend suite (`vitest run`): **199/199 passed, 0 failed** (22 files).
- TypeScript (`tsc -b`): **exits 0, zero errors** across the whole project including P5 files.
- Production build (`npm run build` = `tsc -b && vite build`): **passes**.
- No P6/P7 files touched. No backend/contract changes. No commits made.
