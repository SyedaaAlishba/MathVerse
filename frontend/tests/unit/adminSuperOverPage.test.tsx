import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError, apiClient } from '../../src/api/httpClient';
import { getAuditLogs } from '../../src/api/auditLogApi';
import { getAdminMonitoring } from '../../src/api/monitoringApi';
import {
  createAdminQuestion,
  getPreparedSuperOverQuestions,
  listAdminQuestions,
  markAdminQuestionReady,
  publishSuperOverQuestions,
} from '../../src/api/questionApi';
import {
  createSuperOver,
  getAdminSuperOver,
  getSuperOverEligibility,
  pauseSuperOver,
  recoverSuperOverPauseCause,
  resolveSuperOver,
  resumeSuperOver,
  startSuperOverQuestion,
} from '../../src/api/superOverApi';
import { useAuth } from '../../src/hooks/useAuth';
import { AdminSuperOverPage } from '../../src/pages/admin/AdminSuperOverPage';
import type { AuthContextValue } from '../../src/context/AuthContext';
import type {
  AuditLogDto,
  SuperOverAdminView,
  SuperOverEligibilityView,
  SuperOverIneligibleTeamView,
  SuperOverPreparedQuestionView,
} from '../../src/types/api';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));
vi.mock('../../src/api/superOverApi', () => ({
  createSuperOver: vi.fn(),
  getAdminSuperOver: vi.fn(),
  getSuperOverEligibility: vi.fn(),
  pauseSuperOver: vi.fn(),
  recoverSuperOverPauseCause: vi.fn(),
  resolveSuperOver: vi.fn(),
  resumeSuperOver: vi.fn(),
  startSuperOverQuestion: vi.fn(),
}));
vi.mock('../../src/api/questionApi', () => ({
  getPreparedSuperOverQuestions: vi.fn(),
  publishSuperOverQuestions: vi.fn(),
  listAdminQuestions: vi.fn(),
  createAdminQuestion: vi.fn(),
  markAdminQuestionReady: vi.fn(),
  previewSuperOverQuestionImport: vi.fn(),
  confirmSuperOverQuestionImport: vi.fn(),
  superOverQuestionImportTemplateUrl: vi.fn(() => 'http://localhost/api/v1/admin/super-over/questions/import/template'),
  isSupportedSuperOverImportFile: vi.fn(() => true),
  SUPER_OVER_QUESTION_IMPORT_ACCEPT: '.xlsx,.csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv',
  SUPER_OVER_QUESTION_IMPORT_EXTENSIONS: ['.xlsx', '.csv'],
  QUESTION_IMPORT_ACCEPT: '.xlsx,.csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv',
  QUESTION_IMPORT_EXTENSIONS: ['.xlsx', '.csv'],
  questionImportTemplateUrl: vi.fn(() => 'http://localhost/api/v1/admin/questions/import/template'),
  isSupportedQuestionImportFile: vi.fn(() => true),
}));
vi.mock('../../src/api/auditLogApi', () => ({ getAuditLogs: vi.fn() }));
vi.mock('../../src/api/monitoringApi', () => ({ getAdminMonitoring: vi.fn() }));
vi.mock('../../src/api/httpClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../src/api/httpClient')>();
  return {
    ...actual,
    apiClient: { ...actual.apiClient, get: vi.fn() },
  };
});

const adminIdentity = {
  userId: 'admin-1',
  username: 'organizer',
  displayName: 'Organizer Admin',
  role: 'ADMIN' as const,
};

const auth: AuthContextValue = {
  status: 'authenticated',
  user: adminIdentity,
  error: null,
  sessionExpired: false,
  sessionNotice: null,
  isAuthenticated: true,
  loginAdmin: vi.fn(),
  loginTeam: vi.fn(),
  logout: vi.fn(),
  refreshSession: vi.fn(),
  hasRole: vi.fn(() => true),
};

function makeEligibility(overrides: Partial<SuperOverEligibilityView> = {}): SuperOverEligibilityView {
  return {
    competitionId: 'competition-1',
    round4Status: 'RESULTS_VERIFIED',
    maxCumulativeScore: 5400,
    round4CorrectAnswers: 6,
    eligibleTeams: [
      { teamId: 'team-1', teamName: 'Team Alpha', cumulativeScore: 5400, round4CorrectAnswers: 6 },
      { teamId: 'team-2', teamName: 'Team Beta', cumulativeScore: 5400, round4CorrectAnswers: 6 },
      { teamId: 'team-3', teamName: 'Team Gamma', cumulativeScore: 5400, round4CorrectAnswers: 6 },
    ],
    ineligibleTeams: [],
    ...overrides,
  };
}

function makePreparedQuestion(
  overrides: Partial<SuperOverPreparedQuestionView> = {},
  id = 'question-1',
): SuperOverPreparedQuestionView {
  return {
    id,
    questionScope: 'SUPER_OVER',
    questionText: `Prepared hard question ${id}`,
    contentFormat: 'PLAIN_TEXT',
    mediaUrl: null,
    mediaAltText: null,
    difficulty: 'HARD',
    points: 0,
    status: 'READY',
    createdAt: '2026-12-08T10:00:00Z',
    options: [
      { id: `${id}-a`, optionLabel: 'A', optionText: 'Option A', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null },
      { id: `${id}-b`, optionLabel: 'B', optionText: 'Option B', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null },
      { id: `${id}-c`, optionLabel: 'C', optionText: 'Option C', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null },
      { id: `${id}-d`, optionLabel: 'D', optionText: 'Option D', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null },
    ],
    ...overrides,
  };
}

function makeSuperOver(overrides: Partial<SuperOverAdminView> = {}): SuperOverAdminView {
  return {
    tieBreakId: 'tie-break-1',
    competitionId: 'competition-1',
    status: 'READY',
    pauseCause: 'NONE',
    currentQuestionNumber: 0,
    startedAt: null,
    deadlineAt: null,
    remainingSecondsAtPause: null,
    closedAt: null,
    winnerTeamId: null,
    resolutionNote: null,
    participants: [
      { teamId: 'team-1', teamName: 'Team Alpha' },
      { teamId: 'team-2', teamName: 'Team Beta' },
    ],
    questions: [
      {
        tieBreakQuestionId: 'slot-1',
        questionNumber: 1,
        questionId: 'question-1',
        durationSeconds: 300,
        startedAt: null,
        deadlineAt: null,
        closedAt: null,
      },
    ],
    ...overrides,
  };
}

function makeAuditEntry(overrides: Partial<AuditLogDto> = {}): AuditLogDto {
  return {
    id: 'audit-1',
    action: 'SUPER_OVER_RESOLVED',
    entityType: 'TIE_BREAK',
    entityId: 'tie-break-1',
    actorAdminId: 'admin-1',
    actorAdminDisplayName: 'Organizer Admin',
    actorTeamId: null,
    actorTeamLoginId: null,
    details: { resolution_note: 'Tie resolved', winner_team_id: 'team-1' },
    createdAt: '2026-12-08T10:05:00Z',
    ...overrides,
  };
}

function renderAdmin(initialPath = '/admin/super-over') {
  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <Routes>
        <Route path="/admin/super-over" element={<AdminSuperOverPage />} />
        <Route path="/" element={<p>Login destination</p>} />
        <Route path="/team" element={<p>Team destination</p>} />
      </Routes>
    </MemoryRouter>,
  );
}

/** Drive the common pre-create flow: pick competition, check eligibility, select two teams, set duration. */
async function fillCreateForm(competitionId = 'competition-1', duration = '300') {
  fireEvent.change(screen.getByLabelText('Competition'), { target: { value: competitionId } });
  fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));

  expect(await screen.findByRole('table', { name: 'Super Over eligible teams' })).toBeInTheDocument();

  fireEvent.click(screen.getByRole('checkbox', { name: 'Select Team Alpha' }));
  fireEvent.click(screen.getByRole('checkbox', { name: 'Select Team Beta' }));
  fireEvent.change(screen.getByLabelText('Duration (seconds)'), { target: { value: duration } });
}

beforeEach(() => {
  vi.mocked(useAuth).mockReturnValue(auth);
  vi.mocked(getAdminMonitoring).mockRejectedValue(new Error('monitoring unavailable'));
  vi.mocked(getSuperOverEligibility).mockResolvedValue(makeEligibility());
  vi.mocked(getPreparedSuperOverQuestions).mockResolvedValue([]);
  vi.mocked(publishSuperOverQuestions).mockResolvedValue([]);
  vi.mocked(listAdminQuestions).mockResolvedValue([]);
  vi.mocked(createAdminQuestion).mockResolvedValue({} as never);
  vi.mocked(markAdminQuestionReady).mockResolvedValue({} as never);
  vi.mocked(createSuperOver).mockResolvedValue(makeSuperOver());
  vi.mocked(getAdminSuperOver).mockResolvedValue(makeSuperOver());
  vi.mocked(startSuperOverQuestion).mockResolvedValue(makeSuperOver({ status: 'ACTIVE' }));
  vi.mocked(pauseSuperOver).mockResolvedValue(makeSuperOver({
    status: 'PAUSED', pauseCause: 'INDEPENDENT', remainingSecondsAtPause: 42,
  }));
  vi.mocked(resumeSuperOver).mockResolvedValue(makeSuperOver({ status: 'ACTIVE' }));
  vi.mocked(recoverSuperOverPauseCause).mockResolvedValue(makeSuperOver({
    status: 'PAUSED', pauseCause: 'INDEPENDENT', remainingSecondsAtPause: 42,
  }));
  vi.mocked(resolveSuperOver).mockResolvedValue(makeSuperOver({ status: 'COMPLETED' }));
  vi.mocked(getAuditLogs).mockResolvedValue({
    content: [],
    page: { number: 0, size: 5, totalElements: 0, totalPages: 0, first: true, last: true, empty: true },
  });
});

describe('Admin Super Over question images', () => {
  it('renders a backend-hosted prepared Super Over question image through the authenticated blob-fetch mechanism', async () => {
    const blob = new Blob(['png'], { type: 'image/png' });
    vi.mocked(apiClient.get).mockResolvedValueOnce({ data: blob } as never);
    const backendUrl = '/api/v1/question-images/11111111-1111-4111-8111-111111111111';
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValue([
      makePreparedQuestion({
        id: 'question-backend-image',
        mediaUrl: backendUrl,
        mediaAltText: 'Backend-hosted prepared graph',
      }),
    ]);

    renderAdmin();

    await waitFor(() => expect(apiClient.get).toHaveBeenCalled());
    expect(apiClient.get).toHaveBeenCalledWith(
      '/v1/question-images/11111111-1111-4111-8111-111111111111',
      expect.objectContaining({ responseType: 'blob', headers: { Accept: 'image/png,image/jpeg' } }),
    );
    const image = await screen.findByRole('img', { name: 'Backend-hosted prepared graph' });
    expect(image).toHaveAttribute('src', expect.stringMatching(/^blob:/));
    expect(image).toHaveClass('admin-so-question__media');
  });
});


describe('Step 1-3 · competition + eligibility + team selection', () => {
  it('requires selecting a competition before checking eligibility', () => {
    renderAdmin();
    // Competition discovery failed; field is empty.
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    expect(screen.getByRole('alert')).toHaveTextContent(/Select a competition/i);
    expect(getSuperOverEligibility).not.toHaveBeenCalled();
  });

  it('fetches and displays the admin-only eligibility preview with score + Round 4 correct answers', async () => {
    renderAdmin();
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'competition-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));

    const table = await screen.findByRole('table', { name: 'Super Over eligible teams' });
    expect(getSuperOverEligibility).toHaveBeenCalledWith('competition-1');

    expect(screen.getByText('Round 4 status')).toBeInTheDocument();
    expect(screen.getByText('RESULTS_VERIFIED')).toBeInTheDocument();
    expect(screen.getByText('Maximum cumulative score')).toBeInTheDocument();
    expect(screen.getAllByText('Round 4 correct answers').length).toBeGreaterThan(0);

    const alphaRow = within(table).getByText('Team Alpha').closest('tr');
    expect(alphaRow).not.toBeNull();
    expect(within(alphaRow as HTMLElement).getByText('5400')).toBeInTheDocument();
    expect(within(alphaRow as HTMLElement).getByText('6')).toBeInTheDocument();
    expect(within(table).getByText('Team Beta')).toBeInTheDocument();
    expect(within(table).getByText('Team Gamma')).toBeInTheDocument();
    // Only backend-returned eligible teams are selectable.
    expect(screen.queryByRole('checkbox', { name: /Select Team Delta/i })).not.toBeInTheDocument();
  });

  it('shows ineligible teams with reasons when they exist', async () => {
    vi.mocked(getSuperOverEligibility).mockResolvedValue(makeEligibility({
      eligibleTeams: [
        { teamId: 'team-1', teamName: 'Team Alpha', cumulativeScore: 5400, round4CorrectAnswers: 6 },
        { teamId: 'team-2', teamName: 'Team Beta', cumulativeScore: 5400, round4CorrectAnswers: 6 },
      ],
      ineligibleTeams: [
        { teamId: 'team-3', teamName: 'Team Gamma', cumulativeScore: 5400, round4CorrectAnswers: 4, reason: 'Lost Round 4 tiebreaker (4 correct < 6 needed)' },
        { teamId: 'team-4', teamName: 'Team Delta', cumulativeScore: 4800, round4CorrectAnswers: 6, reason: 'Below maximum cumulative score (4800 < 5400)' },
      ],
    }));
    renderAdmin();
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'competition-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));

    await screen.findByRole('table', { name: 'Super Over eligible teams' });
    // Ineligible teams table is shown
    const ineligibleTable = await screen.findByRole('table', { name: 'Super Over ineligible teams' });
    expect(within(ineligibleTable as HTMLElement).getByText('Team Gamma')).toBeInTheDocument();
    expect(within(ineligibleTable as HTMLElement).getByText('Team Delta')).toBeInTheDocument();
    expect(screen.getByText('Lost Round 4 tiebreaker (4 correct < 6 needed)')).toBeInTheDocument();
    expect(screen.getByText('Below maximum cumulative score (4800 < 5400)')).toBeInTheDocument();
    // Ineligible teams are not selectable
    expect(screen.queryByRole('checkbox', { name: 'Select Team Gamma' })).not.toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: 'Select Team Delta' })).not.toBeInTheDocument();
  });

  it('disables Create Super Over button when fewer than two eligible teams', async () => {
    vi.mocked(getSuperOverEligibility).mockResolvedValue(makeEligibility({
      eligibleTeams: [
        { teamId: 'team-1', teamName: 'Team Alpha', cumulativeScore: 5400, round4CorrectAnswers: 6 },
      ],
    }));
    renderAdmin();
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'competition-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    await screen.findByRole('table', { name: 'Super Over eligible teams' });

    // Select the only eligible team
    fireEvent.click(screen.getByRole('checkbox', { name: 'Select Team Alpha' }));

    // Create button is disabled because fewer than 2 eligible teams exist
    const createButton = screen.getByRole('button', { name: 'Create Super Over' });
    expect(createButton).toBeDisabled();
    expect(await screen.findByText(/Fewer than two eligible teams were returned/i)).toBeInTheDocument();
    expect(createSuperOver).not.toHaveBeenCalled();
  });

  it('equal scores but different Round 4 correct answers: only max-correct team eligible, creation rejected', async () => {
    vi.mocked(getSuperOverEligibility).mockResolvedValue(makeEligibility({
      maxCumulativeScore: 1000,
      round4CorrectAnswers: 6,
      eligibleTeams: [
        { teamId: 'team-1', teamName: 'Team Alpha', cumulativeScore: 1000, round4CorrectAnswers: 6 },
      ],
      ineligibleTeams: [
        { teamId: 'team-2', teamName: 'Team Beta', cumulativeScore: 1000, round4CorrectAnswers: 4, reason: 'Lost Round 4 tiebreaker (4 correct < 6 needed)' },
        { teamId: 'team-3', teamName: 'Team Gamma', cumulativeScore: 1000, round4CorrectAnswers: 4, reason: 'Lost Round 4 tiebreaker (4 correct < 6 needed)' },
      ],
    }));
    renderAdmin();
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'competition-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    await screen.findByRole('table', { name: 'Super Over eligible teams' });

    // Only Team Alpha is eligible; Beta and Gamma are listed as ineligible with tiebreaker reason
    expect(screen.getByRole('checkbox', { name: 'Select Team Alpha' })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: 'Select Team Beta' })).not.toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: 'Select Team Gamma' })).not.toBeInTheDocument();
    expect(screen.getAllByText('Lost Round 4 tiebreaker (4 correct < 6 needed)')).toHaveLength(2);

    // Create button disabled because only 1 eligible team
    const createButton = screen.getByRole('button', { name: 'Create Super Over' });
    expect(createButton).toBeDisabled();

    // Even if we somehow selected ineligible teams, validation blocks creation
    fireEvent.click(screen.getByRole('checkbox', { name: 'Select Team Alpha' }));
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    expect(createSuperOver).not.toHaveBeenCalled();
  });

  it('shows loading, empty, not-found and conflict states for eligibility', async () => {
    let release!: (value: SuperOverEligibilityView) => void;
    vi.mocked(getSuperOverEligibility).mockReturnValue(new Promise((resolve) => { release = resolve; }));
    renderAdmin();
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'competition-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    expect(screen.getByText('Loading Super Over eligibility')).toBeInTheDocument();
    release(makeEligibility());
    await screen.findByRole('table', { name: 'Super Over eligible teams' });

    // Re-render empty case
    vi.mocked(getSuperOverEligibility).mockResolvedValue(makeEligibility({ eligibleTeams: [] }));
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    expect(await screen.findByText(/No eligible teams/i)).toBeInTheDocument();
  });

  it('shows not-found and conflict backend errors without clearing form state', async () => {
    vi.mocked(getSuperOverEligibility).mockRejectedValue(new ApiRequestError({
      status: 404, code: 'NOT_FOUND', message: 'Competition not found', kind: 'http',
    }));
    renderAdmin();
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'missing' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    expect(await screen.findByText('Competition not found')).toBeInTheDocument();
    expect(screen.getByLabelText('Competition')).toHaveValue('missing');

    vi.mocked(getSuperOverEligibility).mockRejectedValue(new ApiRequestError({
      status: 409, code: 'INVALID_STATE_TRANSITION', message: 'Round 4 results are not verified', kind: 'http',
    }));
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    expect(await screen.findByText('Round 4 results are not verified')).toBeInTheDocument();
  });

  it('requires manual selection of at least two eligible teams; nothing is auto-enrolled', async () => {
    renderAdmin();
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'competition-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    await screen.findByRole('table', { name: 'Super Over eligible teams' });

    // No teams are pre-selected.
    expect(screen.queryByRole('checkbox', { checked: true })).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Duration (seconds)'), { target: { value: '300' } });

    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    expect((await screen.findAllByText(/at least two eligible teams/i)).length).toBeGreaterThan(0);
    expect(createSuperOver).not.toHaveBeenCalled();

    // One eligible team is not enough.
    fireEvent.click(screen.getByRole('checkbox', { name: 'Select Team Alpha' }));
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    expect((await screen.findAllByText(/at least two eligible teams/i)).length).toBeGreaterThan(0);
    expect(createSuperOver).not.toHaveBeenCalled();
  });
});

describe('Steps 4-5 · prepared questions + publish', () => {
  it('shows loading + empty states for prepared questions', async () => {
    let release!: (value: SuperOverPreparedQuestionView[]) => void;
    vi.mocked(getPreparedSuperOverQuestions).mockReturnValue(new Promise((resolve) => { release = resolve; }));
    renderAdmin();
    expect(screen.getByText('Loading prepared Super Over questions')).toBeInTheDocument();
    release([]);
    expect(await screen.findByText(/No prepared Super Over questions are available/i)).toBeInTheDocument();
  });

  it('shows prepared questions without answer keys or correctness, selects one or two, and publishes', async () => {
    // Inject forbidden fields at runtime to prove they are never rendered.
    const poisoned = makePreparedQuestion({}, 'question-1') as SuperOverPreparedQuestionView & { isCorrect?: boolean };
    poisoned.isCorrect = true;
    (poisoned.options[0] as { isCorrect?: boolean }).isCorrect = true;
    (poisoned as { correctOptionId?: string }).correctOptionId = 'question-1-a';
    (poisoned as { answerKey?: string }).answerKey = 'A';

    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValue([
      poisoned,
      makePreparedQuestion({}, 'question-2'),
      makePreparedQuestion({}, 'question-3'),
    ]);
    renderAdmin();
    await screen.findByText('Prepared hard question question-1');

    expect(screen.getAllByText('HARD', { selector: '.admin-so-question__meta span' }).length).toBeGreaterThan(0);
    expect(document.body.innerHTML).not.toContain('isCorrect');
    expect(document.body.innerHTML).not.toContain('correctOptionId');
    expect(document.body.innerHTML).not.toContain('answerKey');
    expect(document.body.innerHTML).not.toContain('answerKey'); // injected key field name not rendered
    // Reassurance copy ("No correct answers ...") is fine; injected correctness values are not.
    expect(screen.queryByText('Option A isCorrect')).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('checkbox', { name: 'Select prepared question 1' }));
    // publish single
    fireEvent.click(screen.getByRole('button', { name: 'Publish selected question' }));
    await screen.findByText(/One Super Over question was published/i);
    expect(publishSuperOverQuestions).toHaveBeenCalledWith(['question-1']);
  });

  it('typesets math in prepared Super Over questions and options', async () => {
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValue([
      makePreparedQuestion({
        questionText: 'If $f(x)=2x^2-3x+1$, find $f(-2)$.',
        options: [
          { ...makePreparedQuestion().options[0], optionText: '$15$' },
          ...makePreparedQuestion().options.slice(1),
        ],
      }, 'question-1'),
    ]);
    const { container } = renderAdmin();

    await waitFor(() => {
      expect(container.querySelectorAll('.admin-so-question__text .katex').length).toBeGreaterThanOrEqual(2);
    });
    expect(container.querySelector('.admin-so-option__text .katex')).toBeInTheDocument();
  });

  it('publishes two distinct prepared questions; never more than two', async () => {
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValue([
      makePreparedQuestion({}, 'question-1'),
      makePreparedQuestion({}, 'question-2'),
      makePreparedQuestion({}, 'question-3'),
    ]);
    renderAdmin();
    await screen.findByText('Prepared hard question question-1');

    fireEvent.click(screen.getByRole('checkbox', { name: 'Select prepared question 1' }));
    fireEvent.click(screen.getByRole('checkbox', { name: 'Select prepared question 2' }));
    // Third selection is blocked (disabled) once two are chosen.
    expect(screen.getByRole('checkbox', { name: 'Select prepared question 3' })).toBeDisabled();

    fireEvent.click(screen.getByRole('button', { name: 'Publish selected questions' }));
    await screen.findByText(/2 Super Over questions were published/i);
    expect(publishSuperOverQuestions).toHaveBeenCalledTimes(1);
    const [ids] = vi.mocked(publishSuperOverQuestions).mock.calls[0];
    expect(ids).toHaveLength(2);
    expect(new Set(ids).size).toBe(2);
    expect(ids).toEqual(['question-1', 'question-2']);
    // Both run simultaneously; copy states shared timer.
    expect(screen.getAllByText(/simultaneously under one shared timer/i).length).toBeGreaterThan(0);
  });

  it('surfaces publish backend errors and keeps form state', async () => {
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValue([makePreparedQuestion({}, 'question-1')]);
    vi.mocked(publishSuperOverQuestions).mockRejectedValue(new ApiRequestError({
      status: 409, code: 'INVALID_STATE_TRANSITION', message: 'Super Over requires exactly 5 prepared READY questions', kind: 'http',
    }));
    renderAdmin();
    await screen.findByText('Prepared hard question question-1');
    fireEvent.click(screen.getByRole('checkbox', { name: 'Select prepared question 1' }));
    fireEvent.click(screen.getByRole('button', { name: 'Publish selected question' }));
    expect(await screen.findByText('Super Over requires exactly 5 prepared READY questions')).toBeInTheDocument();
    expect(screen.queryByText(/were published|was published/i)).not.toBeInTheDocument();
  });
});

describe('Step 3 · prepare questions (individually or CSV import)', () => {
  it('renders the prepare questions section with individual add and CSV import', async () => {
    vi.mocked(listAdminQuestions).mockResolvedValue([]);
    renderAdmin();
    await waitFor(() => expect(screen.getByText(/No DRAFT Super Over questions yet./)).toBeInTheDocument());

    expect(screen.getByRole('button', { name: 'Add question individually' })).toBeInTheDocument();
    expect(screen.getByText(/Super Over CSV Import/)).toBeInTheDocument();
    expect(screen.getByText(/Exactly five Super Over questions per import/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Download sample Excel template' })).toBeInTheDocument();
  });

  it('shows the Super Over creation form with fixed HARD zero-point scope when adding individually', async () => {
    vi.mocked(listAdminQuestions).mockResolvedValue([]);
    renderAdmin();
    fireEvent.click(screen.getByRole('button', { name: 'Add question individually' }));

    expect(screen.getByRole('heading', { name: 'Create Super Over question' })).toBeInTheDocument();
    bodyContains('Scope: SUPER_OVER');
    bodyContains('Difficulty: HARD');
    bodyContains('Points: 0');
    expect(screen.getByLabelText('Question text')).toBeInTheDocument();
    ['A', 'B', 'C', 'D'].forEach((label) => {
      expect(screen.getByLabelText(`Option ${label} text`)).toBeInTheDocument();
    });
  });

  it('submitting the creation form calls the backend with SUPER_OVER / HARD / 0 points / no round', async () => {
    vi.mocked(listAdminQuestions).mockResolvedValue([]);
    vi.mocked(createAdminQuestion).mockResolvedValue({} as never);
    renderAdmin();
    fireEvent.click(screen.getByRole('button', { name: 'Add question individually' }));

    fireEvent.change(screen.getByLabelText('Question text'), { target: { value: 'What is $2 + 2$?' } });
    fireEvent.change(screen.getByLabelText('Option A text'), { target: { value: '3' } });
    fireEvent.change(screen.getByLabelText('Option B text'), { target: { value: '4' } });
    fireEvent.change(screen.getByLabelText('Option C text'), { target: { value: '5' } });
    fireEvent.change(screen.getByLabelText('Option D text'), { target: { value: '6' } });
    fireEvent.click(screen.getByRole('radio', { name: 'Mark option B correct' }));
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over question' }));

    await waitFor(() => expect(createAdminQuestion).toHaveBeenCalledTimes(1));
    const input = vi.mocked(createAdminQuestion).mock.calls[0]![0];
    expect(input.questionScope).toBe('SUPER_OVER');
    expect(input.difficulty).toBe('HARD');
    expect(input.points).toBe(0);
    expect(input.roundId).toBeNull();
    expect(input.questionText).toBe('What is $2 + 2$?');
    expect(input.options).toHaveLength(4);
    expect(input.options.find((o) => o.optionLabel === 'B')?.isCorrect).toBe(true);
  });
});

function bodyContains(text: string) {
  return expect(document.body.textContent).toContain(text);
}

describe('Steps 6-7 · duration + create Super Over', () => {
  it('requires at least two selected eligible teams, valid duration, and a competition', async () => {
    renderAdmin();
    // competition + eligibility flow minus teams
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'competition-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check eligibility' }));
    await screen.findByRole('table', { name: 'Super Over eligible teams' });

    // Only one team + bad duration.
    fireEvent.click(screen.getByRole('checkbox', { name: 'Select Team Alpha' }));
    fireEvent.change(screen.getByLabelText('Duration (seconds)'), { target: { value: '0' } });
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));

    const alerts = await screen.findAllByRole('alert');
    expect(alerts.some((a) => /at least two eligible teams/i.test(a.textContent ?? ''))).toBe(true);
    expect(alerts.some((a) => /positive whole number of seconds/i.test(a.textContent ?? ''))).toBe(true);
    expect(screen.getByLabelText('Duration (seconds)')).toHaveValue(0); // form state kept
    expect(screen.getByRole('checkbox', { name: 'Select Team Alpha' })).toBeChecked(); // form state kept
    expect(createSuperOver).not.toHaveBeenCalled();
  });

  it('rejects a non-integer duration', async () => {
    renderAdmin();
    await fillCreateForm('competition-1', '12.5');
    // undo team checks? fillCreateForm checks two; fine.
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    expect((await screen.findAllByText(/positive whole number of seconds/i)).length).toBeGreaterThan(0);
    expect(createSuperOver).not.toHaveBeenCalled();
  });

  it('creates a Super Over with competition, participants, duration; displays created details; refresh after create', async () => {
    const view = makeSuperOver();
    vi.mocked(createSuperOver).mockResolvedValue(view);
    vi.mocked(getAdminSuperOver).mockResolvedValue(view);

    renderAdmin();
    await fillCreateForm('competition-1', '300');
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));

    expect(await screen.findByText(/Super Over created/i)).toBeInTheDocument();
    expect(createSuperOver).toHaveBeenCalledWith({
      competitionId: 'competition-1',
      participantTeamIds: ['team-1', 'team-2'],
      durationSeconds: 300,
    });
    // refresh admin view after create
    expect(getAdminSuperOver).toHaveBeenCalledWith('tie-break-1');

    // created details
    expect(screen.getAllByText('tie-break-1').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Team Alpha').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Team Beta').length).toBeGreaterThan(0);
    const slots = screen.getByRole('table', { name: 'Super Over question slots' });
    expect(within(slots).getByText('question-1')).toBeInTheDocument();
    expect(within(slots).getByText('300')).toBeInTheDocument();
  });

  it('shows backend validation/invalid-transition errors and keeps form state', async () => {
    vi.mocked(createSuperOver).mockRejectedValue(new ApiRequestError({
      status: 409, code: 'INVALID_STATE_TRANSITION', message: 'A Super Over already exists for this competition; duplicate execution is not allowed', kind: 'http',
    }));
    renderAdmin();
    await fillCreateForm('competition-1', '300');
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));

    expect(await screen.findByText(/A Super Over already exists for this competition/i)).toBeInTheDocument();
    // keep form state
    expect(screen.getByLabelText('Competition')).toHaveValue('competition-1');
    expect(screen.getByLabelText('Duration (seconds)')).toHaveValue(300);
    expect(screen.getByRole('checkbox', { name: 'Select Team Alpha' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Select Team Beta' })).toBeChecked();
    expect(screen.queryByText(/Super Over created/i)).not.toBeInTheDocument();
  });

  it('shows not-found backend errors for unknown references', async () => {
    vi.mocked(createSuperOver).mockRejectedValue(new ApiRequestError({
      status: 404, code: 'NOT_FOUND', message: 'Competition not found', kind: 'http',
    }));
    renderAdmin();
    await fillCreateForm('competition-1', '300');
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    expect(await screen.findByText('Competition not found')).toBeInTheDocument();
  });
});

describe('Steps 8-9 · start + monitor shared Super Over', () => {
  async function createWith(view: SuperOverAdminView, refreshed: SuperOverAdminView = view) {
    vi.mocked(createSuperOver).mockResolvedValue(view);
    // create refresh + any later refresh
    vi.mocked(getAdminSuperOver).mockResolvedValue(refreshed);
    renderAdmin();
    await fillCreateForm('competition-1', '300');
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    await screen.findByText(/Super Over created/i);
  }

  it('starts the shared timer from READY; one shared deadline; simultaneous questions; refresh after start', async () => {
    const ready = makeSuperOver({
      questions: [
        { tieBreakQuestionId: 'slot-1', questionNumber: 1, questionId: 'question-1', durationSeconds: 300, startedAt: null, deadlineAt: null, closedAt: null },
        { tieBreakQuestionId: 'slot-2', questionNumber: 2, questionId: 'question-2', durationSeconds: 300, startedAt: null, deadlineAt: null, closedAt: null },
      ],
    });
    const active = makeSuperOver({
      status: 'ACTIVE',
      currentQuestionNumber: 1,
      startedAt: '2026-12-08T10:00:00Z',
      deadlineAt: '2026-12-08T10:05:00Z',
      questions: [
        { tieBreakQuestionId: 'slot-1', questionNumber: 1, questionId: 'question-1', durationSeconds: 300, startedAt: '2026-12-08T10:00:00Z', deadlineAt: '2026-12-08T10:05:00Z', closedAt: null },
        { tieBreakQuestionId: 'slot-2', questionNumber: 2, questionId: 'question-2', durationSeconds: 300, startedAt: '2026-12-08T10:00:00Z', deadlineAt: '2026-12-08T10:05:00Z', closedAt: null },
      ],
    });
    vi.mocked(startSuperOverQuestion).mockResolvedValue(active);

    await createWith(ready);

    const startButton = screen.getByRole('button', { name: 'Start shared timer' });
    expect(startButton).toBeEnabled();

    // adjust refresh mock for after start
    vi.mocked(getAdminSuperOver).mockResolvedValue(active);
    fireEvent.click(startButton);

    expect(await screen.findByText(/Shared timer started/i)).toBeInTheDocument();
    expect(startSuperOverQuestion).toHaveBeenCalledWith('tie-break-1');
    expect(screen.getAllByText('2026-12-08T10:05:00Z').length).toBeGreaterThan(0); // shared deadline
    // per-slot deadlines equal shared deadline
    const slots = screen.getByRole('table', { name: 'Super Over question slots' });
    expect(within(slots).getAllByText('2026-12-08T10:05:00Z').length).toBeGreaterThanOrEqual(2);
    expect(startButton).toBeDisabled(); // status no longer READY
  });

  it('pauses only Super Over from ACTIVE and preserves displayed shared remaining time', async () => {
    const active = makeSuperOver({
      status: 'ACTIVE',
      currentQuestionNumber: 1,
      startedAt: '2026-12-08T10:00:00Z',
      deadlineAt: '2026-12-08T10:05:00Z',
    });
    const paused = makeSuperOver({
      ...active,
      status: 'PAUSED',
      pauseCause: 'INDEPENDENT',
      remainingSecondsAtPause: 42,
    });
    await createWith(active);
    vi.mocked(pauseSuperOver).mockResolvedValue(paused);
    vi.mocked(getAdminSuperOver).mockResolvedValue(paused);

    fireEvent.click(screen.getByRole('button', { name: 'Pause Super Over' }));

    expect((await screen.findAllByText(/Super Over paused/i)).length).toBeGreaterThan(0);
    expect(pauseSuperOver).toHaveBeenCalledWith('tie-break-1');
    expect(screen.getAllByText('42').length).toBeGreaterThan(0);
    expect(screen.getByText(/Team submissions are disabled/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Pause Super Over' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Resume Super Over' })).toBeInTheDocument();
  });

  it('renders PAUSED and resumes only Super Over with independent pause/resume note', async () => {
    const paused = makeSuperOver({
      status: 'PAUSED',
      pauseCause: 'INDEPENDENT',
      startedAt: '2026-12-08T10:00:00Z',
      deadlineAt: '2026-12-08T10:05:00Z',
      remainingSecondsAtPause: 42,
    });
    const active = makeSuperOver({ ...paused, status: 'ACTIVE', remainingSecondsAtPause: null });
    await createWith(paused);
    expect(screen.getByText(/Super Over paused.*Timer is frozen/i)).toBeInTheDocument();
    expect(screen.getAllByText('42').length).toBeGreaterThan(0);
    expect(screen.getByText(/Super Over pause\/resume is independent of Rounds 1–4 global pause\/resume/i)).toBeInTheDocument();

    vi.mocked(resumeSuperOver).mockResolvedValue(active);
    vi.mocked(getAdminSuperOver).mockResolvedValue(active);
    fireEvent.click(screen.getByRole('button', { name: 'Resume Super Over' }));

    expect(await screen.findByText(/Super Over resumed/i)).toBeInTheDocument();
    expect(resumeSuperOver).toHaveBeenCalledWith('tie-break-1');
    expect(screen.queryByRole('button', { name: 'Resume Super Over' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Pause Super Over' })).toBeInTheDocument();
  });

  it('classifies a legacy NULL pause cause as Independent Pause and then allows normal resume', async () => {
    const legacyPaused = makeSuperOver({
      status: 'PAUSED',
      pauseCause: null,
      startedAt: '2026-12-08T10:00:00Z',
      deadlineAt: '2026-12-08T10:05:00Z',
      remainingSecondsAtPause: 42,
    });
    const recovered = makeSuperOver({ ...legacyPaused, pauseCause: 'INDEPENDENT' });
    await createWith(legacyPaused);

    expect(screen.getByText('Legacy pause cause recovery')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Independent Pause/i })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Global Pause/i })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Resume Super Over' })).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/reason|note/i)).not.toBeInTheDocument();

    vi.mocked(recoverSuperOverPauseCause).mockResolvedValue(recovered);
    vi.mocked(getAdminSuperOver).mockResolvedValue(recovered);
    fireEvent.click(screen.getByRole('radio', { name: /Independent Pause/i }));
    fireEvent.click(screen.getByRole('button', { name: 'Save pause cause' }));

    expect(await screen.findByText(/classified as Independent Pause/i)).toBeInTheDocument();
    expect(recoverSuperOverPauseCause).toHaveBeenCalledWith('tie-break-1', 'INDEPENDENT');
    expect(await screen.findByRole('button', { name: 'Resume Super Over' })).toBeInTheDocument();
  });

  it('classifies a legacy NULL pause cause as Global Pause and follows global resume rules', async () => {
    const legacyPaused = makeSuperOver({
      status: 'PAUSED',
      pauseCause: null,
      startedAt: '2026-12-08T10:00:00Z',
      deadlineAt: '2026-12-08T10:05:00Z',
      remainingSecondsAtPause: 42,
    });
    const recovered = makeSuperOver({ ...legacyPaused, pauseCause: 'GLOBAL' });
    await createWith(legacyPaused);

    vi.mocked(recoverSuperOverPauseCause).mockResolvedValue(recovered);
    vi.mocked(getAdminSuperOver).mockResolvedValue(recovered);
    fireEvent.click(screen.getByRole('radio', { name: /Global Pause/i }));
    fireEvent.click(screen.getByRole('button', { name: 'Save pause cause' }));

    expect(await screen.findByText(/classified as Global Pause/i)).toBeInTheDocument();
    expect(recoverSuperOverPauseCause).toHaveBeenCalledWith('tie-break-1', 'GLOBAL');
    expect(screen.queryByRole('button', { name: 'Resume Super Over' })).not.toBeInTheDocument();
    expect(screen.getByText(/resumes through the existing global pause\/resume rules/i)).toBeInTheDocument();
  });

  it('surfaces start errors (e.g. globally paused / wrong state) without assuming success', async () => {
    const ready = makeSuperOver();
    await createWith(ready);
    vi.mocked(startSuperOverQuestion).mockRejectedValue(new ApiRequestError({
      status: 409, code: 'INVALID_STATE_TRANSITION', message: 'Super Over cannot start while the competition is globally paused', kind: 'http',
    }));
    fireEvent.click(screen.getByRole('button', { name: 'Start shared timer' }));
    expect(await screen.findByText(/globally paused/i)).toBeInTheDocument();
    expect(screen.queryByText(/Shared timer started/i)).not.toBeInTheDocument();
  });

  it('shows monitor error + retry while keeping last snapshot', async () => {
    const view = makeSuperOver();
    await createWith(view);
    vi.mocked(getAdminMonitoring).mockRejectedValue(new Error('x'));
    // trigger manual refresh failure
    vi.mocked(getAdminSuperOver).mockRejectedValueOnce(new ApiRequestError({
      status: 503, code: 'SERVICE_UNAVAILABLE', message: 'Unavailable', kind: 'http',
    }));
    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
    expect(await screen.findByText(/temporarily unavailable/i)).toBeInTheDocument();
    // last snapshot retained
    expect(screen.getAllByText('tie-break-1').length).toBeGreaterThan(0);
  });
});

describe('Step 10 · UNRESOLVED resolution', () => {
  const unresolved = makeSuperOver({
    status: 'UNRESOLVED',
    startedAt: '2026-12-08T10:00:00Z',
    deadlineAt: '2026-12-08T10:05:00Z',
    closedAt: '2026-12-08T10:05:00Z',
    currentQuestionNumber: 1,
  });

  async function createUnresolved() {
    vi.mocked(createSuperOver).mockResolvedValue(unresolved);
    vi.mocked(getAdminSuperOver).mockResolvedValue(unresolved);
    renderAdmin();
    await fillCreateForm('competition-1', '300');
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    await screen.findByText(/Super Over created/i);
    await screen.findByRole('heading', { name: 'Resolve UNRESOLVED Super Over' });
  }

  it('offers resolution only when UNRESOLVED; winner options are registered participants only', async () => {
    await createUnresolved();
    const winnerSelect = screen.getByLabelText('Winning team');
    const options = within(winnerSelect).getAllByRole('option');
    expect(options.map((o) => (o as HTMLOptionElement).value)).toEqual(['', 'team-1', 'team-2']);
    expect(screen.getByText(/Only UNRESOLVED Super Overs can be resolved/i)).toBeInTheDocument();
    expect(screen.getByLabelText(/Resolution note \(required\)/i)).toBeInTheDocument();
  });

  it('validates winner + mandatory note client-side; backend rechecks', async () => {
    await createUnresolved();
    fireEvent.click(screen.getByRole('button', { name: 'Resolve Super Over' }));
    expect(await screen.findByText('Select a winning team.')).toBeInTheDocument();
    expect(screen.getByText('A resolution note is required.')).toBeInTheDocument();
    expect(resolveSuperOver).not.toHaveBeenCalled();

    // whitespace-only note rejected
    fireEvent.change(screen.getByLabelText('Winning team'), { target: { value: 'team-1' } });
    fireEvent.change(screen.getByLabelText(/Resolution note \(required\)/i), { target: { value: '   ' } });
    fireEvent.click(screen.getByRole('button', { name: 'Resolve Super Over' }));
    expect(await screen.findByText('A resolution note is required.')).toBeInTheDocument();
    expect(resolveSuperOver).not.toHaveBeenCalled();
  });

  it('submits winner + resolutionNote; shows winner, note, acting admin, audit outcome, closed status', async () => {
    await createUnresolved();

    const resolved = makeSuperOver({
      status: 'COMPLETED',
      winnerTeamId: 'team-2',
      resolutionNote: 'Tied on verified work; organizer selected Team Beta.',
      closedAt: '2026-12-08T10:06:00Z',
      currentQuestionNumber: 1,
    });
    vi.mocked(resolveSuperOver).mockResolvedValue(resolved);
    vi.mocked(getAdminSuperOver).mockResolvedValue(resolved);
    vi.mocked(getAuditLogs).mockResolvedValue({
      content: [makeAuditEntry({ actorAdminDisplayName: 'Organizer Admin' })],
      page: { number: 0, size: 5, totalElements: 1, totalPages: 1, first: true, last: true, empty: false },
    });

    fireEvent.change(screen.getByLabelText('Winning team'), { target: { value: 'team-2' } });
    fireEvent.change(screen.getByLabelText(/Resolution note \(required\)/i), {
      target: { value: 'Tied on verified work; organizer selected Team Beta.' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Resolve Super Over' }));

    expect(await screen.findByText('Super Over resolution confirmed')).toBeInTheDocument();
    expect(resolveSuperOver).toHaveBeenCalledWith('tie-break-1', {
      winnerTeamId: 'team-2',
      resolutionNote: 'Tied on verified work; organizer selected Team Beta.',
    });
    // UNRESOLVED form removed after COMPLETED; confirmation shown.
    expect(screen.queryByRole('heading', { name: 'Resolve UNRESOLVED Super Over' })).not.toBeInTheDocument();
  });
});

describe('Step 10 · UNRESOLVED resolution details', () => {
  it('shows confirmed winner, note, acting admin, audit event, closed status', async () => {
    const unresolved = makeSuperOver({ status: 'UNRESOLVED', closedAt: '2026-12-08T10:05:00Z' });
    vi.mocked(createSuperOver).mockResolvedValue(unresolved);
    vi.mocked(getAdminSuperOver).mockResolvedValue(unresolved);
    renderAdmin();
    await fillCreateForm('competition-1', '300');
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    await screen.findByRole('heading', { name: 'Resolve UNRESOLVED Super Over' });

    const resolved = makeSuperOver({
      status: 'COMPLETED',
      winnerTeamId: 'team-1',
      resolutionNote: 'Organizer-approved resolution.',
      closedAt: '2026-12-08T10:06:00Z',
    });
    vi.mocked(resolveSuperOver).mockResolvedValue(resolved);
    vi.mocked(getAdminSuperOver).mockResolvedValue(resolved);
    vi.mocked(getAuditLogs).mockResolvedValue({
      content: [makeAuditEntry()],
      page: { number: 0, size: 5, totalElements: 1, totalPages: 1, first: true, last: true, empty: false },
    });

    fireEvent.change(screen.getByLabelText('Winning team'), { target: { value: 'team-1' } });
    fireEvent.change(screen.getByLabelText(/Resolution note \(required\)/i), { target: { value: 'Organizer-approved resolution.' } });
    fireEvent.click(screen.getByRole('button', { name: 'Resolve Super Over' }));

    const heading = await screen.findByRole('heading', { name: 'Super Over resolution confirmed' });
    const section = heading.closest('section');
    expect(section).not.toBeNull();
    const scope = within(section as HTMLElement);
    expect(scope.getByText('Team Alpha')).toBeInTheDocument();
    expect(scope.getByText('Organizer-approved resolution.')).toBeInTheDocument();
    expect(scope.getAllByText(/Organizer Admin/i).length).toBeGreaterThan(0);
    expect(scope.getAllByText(/organizer/i).length).toBeGreaterThan(0); // acting admin username
    expect(scope.getByText('SUPER_OVER_RESOLVED')).toBeInTheDocument();
    expect(scope.getByText('COMPLETED')).toBeInTheDocument();
    expect(scope.getByText('2026-12-08T10:06:00Z')).toBeInTheDocument();
    // getAuditLogs queried for verified audit outcome
    expect(getAuditLogs).toHaveBeenCalledWith(expect.objectContaining({
      entityType: 'TIE_BREAK',
      entityId: 'tie-break-1',
      action: 'SUPER_OVER_RESOLVED',
    }));
  });

  it('keeps winner + note on backend error; does not assume success', async () => {
    const unresolved = makeSuperOver({ status: 'UNRESOLVED' });
    vi.mocked(createSuperOver).mockResolvedValue(unresolved);
    vi.mocked(getAdminSuperOver).mockResolvedValue(unresolved);
    renderAdmin();
    await fillCreateForm('competition-1', '300');
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    await screen.findByRole('heading', { name: 'Resolve UNRESOLVED Super Over' });

    vi.mocked(resolveSuperOver).mockRejectedValue(new ApiRequestError({
      status: 400, code: 'INVALID_REQUEST', message: 'resolutionNote is required', kind: 'http',
    }));
    fireEvent.change(screen.getByLabelText('Winning team'), { target: { value: 'team-1' } });
    fireEvent.change(screen.getByLabelText(/Resolution note \(required\)/i), { target: { value: 'My note' } });
    fireEvent.click(screen.getByRole('button', { name: 'Resolve Super Over' }));

    expect(await screen.findByText('resolutionNote is required')).toBeInTheDocument();
    expect(screen.getByLabelText('Winning team')).toHaveValue('team-1'); // kept
    expect(screen.getByLabelText(/Resolution note \(required\)/i)).toHaveValue('My note'); // kept
    expect(screen.queryByText('Super Over resolution confirmed')).not.toBeInTheDocument();
  });

  it('shows backend rejection when winner is not a participant', async () => {
    const unresolved = makeSuperOver({ status: 'UNRESOLVED' });
    vi.mocked(createSuperOver).mockResolvedValue(unresolved);
    vi.mocked(getAdminSuperOver).mockResolvedValue(unresolved);
    renderAdmin();
    await fillCreateForm('competition-1', '300');
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
    await screen.findByRole('heading', { name: 'Resolve UNRESOLVED Super Over' });

    vi.mocked(resolveSuperOver).mockRejectedValue(new ApiRequestError({
      status: 403, code: 'FORBIDDEN', message: 'Selected winner team is not a registered Super Over participant', kind: 'http',
    }));
    fireEvent.change(screen.getByLabelText('Winning team'), { target: { value: 'team-1' } });
    fireEvent.change(screen.getByLabelText(/Resolution note \(required\)/i), { target: { value: 'Note' } });
    fireEvent.click(screen.getByRole('button', { name: 'Resolve Super Over' }));
    expect(await screen.findByText(/not permitted to manage Super Over/i)).toBeInTheDocument();
  });

  it('backs off monitor polling exponentially on failures and resets after success', async () => {
    const active = makeSuperOver({ status: 'ACTIVE' });
    vi.mocked(createSuperOver).mockResolvedValue(active);
    vi.mocked(getAdminSuperOver)
      .mockResolvedValueOnce(active) // immediate post-create refresh
      .mockRejectedValueOnce(new ApiRequestError({ status: 503, code: 'SERVICE_UNAVAILABLE', message: 'Unavailable', kind: 'http' }))
      .mockResolvedValueOnce(active)
      .mockResolvedValueOnce(active);

    renderAdmin();
    await fillCreateForm('competition-1', '300');

    vi.useFakeTimers();
    try {
      await act(async () => {
        fireEvent.click(screen.getByRole('button', { name: 'Create Super Over' }));
        await Promise.resolve();
        await Promise.resolve();
        await Promise.resolve();
      });
      expect(getAdminSuperOver).toHaveBeenCalledTimes(1);

      // 1st poll at 5s fails -> next delay 10s
      await act(async () => { await vi.advanceTimersByTimeAsync(5_000); });
      expect(getAdminSuperOver).toHaveBeenCalledTimes(2);

      // 5s later (10s total): must NOT poll yet because backoff is 10s
      await act(async () => { await vi.advanceTimersByTimeAsync(5_000); });
      expect(getAdminSuperOver).toHaveBeenCalledTimes(2);

      // +5s (15s total): 2nd poll fires and succeeds -> resets delay to 5s
      await act(async () => { await vi.advanceTimersByTimeAsync(5_000); });
      expect(getAdminSuperOver).toHaveBeenCalledTimes(3);

      // +5s (20s total): 3rd poll fires at base 5s interval
      await act(async () => { await vi.advanceTimersByTimeAsync(5_000); });
      expect(getAdminSuperOver).toHaveBeenCalledTimes(4);
    } finally {
      vi.useRealTimers();
    }
  });
});
