import { act, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError, apiClient } from '../../src/api/httpClient';
import {
  getCurrentSuperOverQuestion,
  getTeamSuperOver,
  submitSuperOverAnswer,
} from '../../src/api/superOverApi';
import { getTeamState } from '../../src/api/teamApi';
import { useAuth } from '../../src/hooks/useAuth';
import { TeamSuperOverPage } from '../../src/pages/team/TeamSuperOverPage';
import type { AuthContextValue } from '../../src/context/AuthContext';
import type {
  SuperOverQuestionSlotView,
  SuperOverStandingView,
  SuperOverTeamView,
  TeamQuestionView,
  TeamStateView,
} from '../../src/types/api';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));
vi.mock('../../src/api/superOverApi', () => ({
  getTeamSuperOver: vi.fn(),
  getCurrentSuperOverQuestion: vi.fn(),
  submitSuperOverAnswer: vi.fn(),
  getTeamAcceptedAnswers: vi.fn().mockResolvedValue({}),
  getTeamSelectedOptions: vi.fn().mockResolvedValue({}),
}));
vi.mock('../../src/api/teamApi', () => ({
  getTeamState: vi.fn(),
}));
vi.mock('../../src/api/httpClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../src/api/httpClient')>();
  return {
    ...actual,
    apiClient: { ...actual.apiClient, get: vi.fn() },
  };
});

const teamIdentity = {
  teamId: 'team-id',
  loginId: 'team-login',
  teamName: 'Comet Team',
  role: 'TEAM' as const,
};

const auth: AuthContextValue = {
  status: 'authenticated',
  user: teamIdentity,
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

function teamState(serverTime = '2026-12-08T10:00:00Z', paused = false): TeamStateView {
  return {
    serverTime,
    competitionStatus: 'ACTIVE',
    round: null,
    participation: { status: 'ELIGIBLE' },
    paused,
  };
}

function slot(overrides: Partial<SuperOverQuestionSlotView> = {}): SuperOverQuestionSlotView {
  return {
    tieBreakQuestionId: 'slot-1',
    questionNumber: 1,
    questionId: 'question-1',
    durationSeconds: 300,
    startedAt: '2026-12-08T10:00:00Z',
    deadlineAt: '2026-12-08T10:05:00Z',
    closedAt: null,
    ...overrides,
  };
}

function standing(overrides: Partial<SuperOverStandingView> = {}): SuperOverStandingView {
  return {
    teamId: 'team-1',
    teamName: 'Team One',
    score: 100,
    placement: 1,
    ...overrides,
  };
}

function superOver(overrides: Partial<SuperOverTeamView> = {}): SuperOverTeamView {
  return {
    tieBreakId: 'tie-break-1',
    competitionId: 'competition-1',
    status: 'ACTIVE',
    currentQuestionNumber: 1,
    deadlineAt: '2026-12-08T10:05:00Z',
    remainingSecondsAtPause: null,
    winnerTeamId: null,
    participating: true,
    questions: [slot()],
    standings: [],
    ...overrides,
  };
}

const baseQuestion: TeamQuestionView = {
  id: 'question-1',
  questionScope: 'SUPER_OVER',
  questionText: 'Hard tie-break question',
  contentFormat: 'PLAIN_TEXT',
  mediaUrl: null,
  mediaAltText: null,
  difficulty: 'HARD',
  points: 0,
  options: [
    { id: 'option-1', optionLabel: 'A', optionText: 'Correct choice', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null },
    { id: 'option-2', optionLabel: 'B', optionText: 'Other choice', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null },
  ],
};

function renderSuperOver(initialPath = '/team/super-over') {
  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <Routes>
        <Route path="/team/super-over" element={<TeamSuperOverPage />} />
        <Route path="/team" element={<p>Awaiting Room</p>} />
        <Route path="/team/results" element={<p>Results destination</p>} />
        <Route path="/team/leaderboard" element={<p>Leaderboard destination</p>} />
        <Route path="/" element={<p>Login destination</p>} />
        <Route path="/admin" element={<p>Admin destination</p>} />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
  vi.setSystemTime(new Date('2026-12-08T10:00:00Z').getTime());
  vi.mocked(useAuth).mockReturnValue(auth);
  vi.mocked(getTeamState).mockResolvedValue(teamState());
  vi.mocked(getTeamSuperOver).mockResolvedValue(superOver());
  vi.mocked(getCurrentSuperOverQuestion).mockResolvedValue([baseQuestion]);
  vi.mocked(submitSuperOverAnswer).mockResolvedValue({
    status: 'ACCEPTED',
    submissionId: 'submission-1',
    questionId: 'question-1',
    acceptedAt: '2026-12-08T10:00:01Z',
    alreadyAccepted: false,
  });
});

describe('TeamSuperOverPage', () => {
  it('shows the no-tie-break state when the backend reports no Super Over', async () => {
    vi.mocked(getTeamSuperOver).mockRejectedValue(new ApiRequestError({
      status: 404,
      code: 'NOT_FOUND',
      message: 'No Super Over found for team',
      kind: 'http',
    }));

    renderSuperOver();

    expect(await screen.findByText(/No Super Over is currently scheduled/i)).toBeInTheDocument();
    expect(screen.getByText(/No tie-break in progress/i)).toBeInTheDocument();
  });

  it('shows the awaiting-start state when the backend reports READY', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'READY',
      currentQuestionNumber: 0,
      deadlineAt: null,
      winnerTeamId: null,
      questions: [],
    }));

    renderSuperOver();

    expect(await screen.findByText(/Waiting for the Super Over to start/i)).toBeInTheDocument();
    expect(getCurrentSuperOverQuestion).not.toHaveBeenCalled();
  });

  it('displays one Super Over question at a time with numbered navigation and preserves selected answers', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'ACTIVE',
      questions: [
        slot({ tieBreakQuestionId: 'slot-1', questionId: 'question-1', questionNumber: 1 }),
        slot({ tieBreakQuestionId: 'slot-2', questionId: 'question-2', questionNumber: 2 }),
      ],
    }));
    vi.mocked(getTeamState).mockResolvedValue(teamState('2026-12-08T10:00:00Z'));
    vi.mocked(getCurrentSuperOverQuestion).mockResolvedValue([
      baseQuestion,
      { ...baseQuestion, id: 'question-2', questionText: 'Second hard tie-break question' },
    ]);

    renderSuperOver();

    expect(await screen.findByText('Hard tie-break question')).toBeInTheDocument();
    expect(screen.queryByText('Second hard tie-break question')).not.toBeInTheDocument();
    expect(screen.getByText('Time remaining')).toBeInTheDocument();
    expect(screen.getByText('05:00')).toBeInTheDocument();
    expect(getCurrentSuperOverQuestion).toHaveBeenCalledTimes(1);

    const nav1 = screen.getByRole('button', { name: /Question 1/i });
    const nav2 = screen.getByRole('button', { name: /Question 2/i });
    expect(nav1).toHaveAttribute('aria-current', 'step');

    fireEvent.click(screen.getByRole('radio', { name: /A\s*Correct choice/ }));
    fireEvent.click(nav2);
    expect(screen.getByText('Second hard tie-break question')).toBeInTheDocument();
    expect(screen.queryByText('Hard tie-break question')).not.toBeInTheDocument();
    expect(nav2).toHaveAttribute('aria-current', 'step');

    fireEvent.click(nav1);
    expect(screen.getByText('Hard tie-break question')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /A\s*Correct choice/ })).toBeChecked();
  });

  it('typesets mathematical annotations in Super Over questions and options', async () => {
    vi.mocked(getCurrentSuperOverQuestion).mockResolvedValue([
      {
        ...baseQuestion,
        questionText: 'Solve $\\frac{x}{2} = \\sqrt{9}$.',
        options: [
          { ...baseQuestion.options[0], optionText: '$x = 6$' },
          baseQuestion.options[1],
        ],
      },
    ]);

    const { container } = renderSuperOver();

    expect(await screen.findByText('Solve')).toBeInTheDocument();
    const heading = container.querySelector('.competition-question-text');
    expect(heading?.querySelector('.katex')).toBeInTheDocument();
    expect(heading?.querySelector('mfrac')).not.toBeNull();
    expect(container.querySelector('.competition-option__text .katex')).toBeInTheDocument();
  });

  it('submits an answer for a selected Super Over question and locks it after acceptance', async () => {
    renderSuperOver();

    expect(await screen.findByText('Hard tie-break question')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('radio', { name: /Correct choice/i }));
    fireEvent.click(screen.getByRole('button', { name: 'Submit answer' }));

    await screen.findByText(/Answer accepted\. This question is now locked/i);
    expect(submitSuperOverAnswer).toHaveBeenCalledTimes(1);
    expect(submitSuperOverAnswer).toHaveBeenCalledWith('slot-1', expect.objectContaining({
      selectedOptionId: 'option-1',
    }));
    expect(screen.getByRole('radio', { name: /Correct choice/i })).toBeDisabled();
    expect(screen.getByText(/Your answer has been accepted/i)).toBeInTheDocument();
  });

  it('prevents duplicate submissions while a Super Over answer is in flight', async () => {
    let finishSubmission!: (value: { status: 'ACCEPTED'; submissionId: string; questionId: string; acceptedAt: string; alreadyAccepted: boolean }) => void;
    vi.mocked(submitSuperOverAnswer).mockReturnValue(new Promise((resolve) => { finishSubmission = resolve; }));

    renderSuperOver();

    expect(await screen.findByText('Hard tie-break question')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('radio', { name: /Correct choice/i }));
    const submit = screen.getByRole('button', { name: 'Submit answer' });
    fireEvent.click(submit);
    fireEvent.click(submit);
    expect(submitSuperOverAnswer).toHaveBeenCalledTimes(1);
    finishSubmission({
      status: 'ACCEPTED',
      submissionId: 'submission-1',
      questionId: 'question-1',
      acceptedAt: '2026-12-08T10:00:01Z',
      alreadyAccepted: false,
    });
    await screen.findByText(/Answer accepted/i);
  });

  it('locks submission while the Super Over is paused and keeps the timer frozen', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'PAUSED',
      remainingSecondsAtPause: 42,
    }));
    vi.mocked(getTeamState).mockResolvedValue(teamState('2026-12-08T10:00:00Z', true));

    renderSuperOver();

    expect(await screen.findByText(/The Super Over is paused/i)).toBeInTheDocument();
    expect(screen.getByText('Timer paused')).toBeInTheDocument();
    expect(screen.getByText('00:42')).toBeInTheDocument();
    expect(await screen.findByRole('radio', { name: /Correct choice/i })).toBeDisabled();
    expect(await screen.findByRole('button', { name: 'Submit answer' })).toBeDisabled();
    expect(submitSuperOverAnswer).not.toHaveBeenCalled();
  });

  it('disables submissions when the shared server-authoritative deadline has been reached', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({ status: 'ACTIVE', deadlineAt: '2026-12-08T09:59:00Z' }));
    vi.mocked(getTeamState).mockResolvedValue(teamState('2026-12-08T10:00:00Z'));

    renderSuperOver();

    expect(await screen.findByText(/The Super Over deadline has been reached/i)).toBeInTheDocument();
    expect(await screen.findByText('Hard tie-break question')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Submit answer' })).toBeDisabled();
  });

  it('shows the backend-resolved Super Over outcome without inventing ranks or points', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      standings: [
        { teamId: 'team-2', teamName: 'Other Team', score: 100, placement: 1 },
        { teamId: 'team-1', teamName: 'Comet Team', score: 100, placement: 2 },
      ],
      winnerTeamId: 'team-2',
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Result/i })).toBeInTheDocument();
    expect(screen.queryByText('Completed')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /The winning team is Other Team\s*!/i })).toBeInTheDocument();
    expect(screen.queryByText(/The shared server-authoritative tie-break has finished/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/No competition points were awarded/i)).not.toBeInTheDocument();
    expect(screen.queryByRole('list', { name: 'Super Over standings' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to Awaiting Room' })).toHaveAttribute('href', '/team');
    expect(screen.getByRole('link', { name: 'View Leaderboard' })).toHaveAttribute('href', '/team/leaderboard');
    expect(submitSuperOverAnswer).not.toHaveBeenCalled();
  });

  it('shows the runner-up for a completed two-team result without inventing further places', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-1',
      standings: [
        { teamId: 'team-1', teamName: 'Comet Team', score: 200, placement: 1 },
        { teamId: 'team-2', teamName: 'Other Team', score: 100, placement: 2 },
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Comet Team\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Other Team')).toBeInTheDocument();
    expect(screen.queryByText(/1st place/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/2nd place/i)).not.toBeInTheDocument();
    expect(screen.queryByText('Third place')).not.toBeInTheDocument();
    expect(screen.queryByText(/3rd place/i)).not.toBeInTheDocument();
  });

  it('does not show placements when a completed Super Over has no confirmed winner', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: null,
      standings: [
        { teamId: 'team-alpha', teamName: 'Alpha', score: 300, placement: 1 },
        { teamId: 'team-beta', teamName: 'Beta', score: 200, placement: 2 },
        { teamId: 'team-gamma', teamName: 'Gamma', score: 100, placement: 3 },
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Completed/i })).toBeInTheDocument();
    expect(screen.getByText(/winning team could not be identified/i)).toBeInTheDocument();
    expect(screen.queryByText('Runner-up')).not.toBeInTheDocument();
    expect(screen.queryByText('Third place')).not.toBeInTheDocument();
    expect(screen.queryByText('1st place')).not.toBeInTheDocument();
    expect(screen.queryByText('2nd place')).not.toBeInTheDocument();
    expect(screen.queryByText('3rd place')).not.toBeInTheDocument();
  });

  it('shows 1st, 2nd and 3rd place placements when 3 teams participate', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        { teamId: 'team-alpha', teamName: 'Alpha', score: 300, placement: 1 },
        { teamId: 'team-beta', teamName: 'Beta', score: 200, placement: 2 },
        { teamId: 'team-gamma', teamName: 'Gamma', score: 100, placement: 3 },
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Result/i })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Beta')).toBeInTheDocument();
    expect(screen.getByText('Third place')).toBeInTheDocument();
    expect(screen.getByText('Gamma')).toBeInTheDocument();
  });

  it('shows tied teams sharing 2nd place with no third place when only 3 teams', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        { teamId: 'team-alpha', teamName: 'Alpha', score: 300, placement: 1 },
        { teamId: 'team-beta', teamName: 'Beta', score: 100, placement: 2 },
        { teamId: 'team-gamma', teamName: 'Gamma', score: 100, placement: 2 },
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Beta, Gamma')).toBeInTheDocument();
    expect(screen.queryByText('Third place')).not.toBeInTheDocument();
  });

  it('shows tied teams sharing 3rd place', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        { teamId: 'team-alpha', teamName: 'Alpha', score: 300, placement: 1 },
        { teamId: 'team-beta', teamName: 'Beta', score: 200, placement: 2 },
        { teamId: 'team-gamma', teamName: 'Gamma', score: 100, placement: 3 },
        { teamId: 'team-delta', teamName: 'Delta', score: 100, placement: 3 },
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Beta')).toBeInTheDocument();
    expect(screen.getByText('Third place')).toBeInTheDocument();
    expect(screen.getByText('Gamma, Delta')).toBeInTheDocument();
  });

  it('uses consecutive ranking after ties (1, 2, 2, 3, 4) without skipping positions', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        { teamId: 'team-alpha', teamName: 'Alpha', score: 400, placement: 1 },
        { teamId: 'team-beta', teamName: 'Beta', score: 200, placement: 2 },
        { teamId: 'team-gamma', teamName: 'Gamma', score: 200, placement: 2 },
        { teamId: 'team-delta', teamName: 'Delta', score: 100, placement: 3 },
        { teamId: 'team-epsilon', teamName: 'Epsilon', score: 0, placement: 4 },
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Beta, Gamma')).toBeInTheDocument();
    expect(screen.getByText('Third place')).toBeInTheDocument();
    expect(screen.getByText('Delta')).toBeInTheDocument();
  });

  it('shows all participants as a read-only ranking list for an unresolved Super Over', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'UNRESOLVED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: null,
      standings: [
        { teamId: 'team-alpha', teamName: 'Alpha', score: 200, placement: 1 },
        { teamId: 'team-beta', teamName: 'Beta', score: 100, placement: 2 },
        { teamId: 'team-gamma', teamName: 'Gamma', score: 100, placement: 2 },
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Unresolved/i })).toBeInTheDocument();
    expect(screen.getByText(/awaiting an organizer resolution/i)).toBeInTheDocument();
    expect(screen.queryByText(/The winning team is/i)).not.toBeInTheDocument();

    expect(screen.getByText('1st place')).toBeInTheDocument();
    expect(screen.getByText('Alpha')).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Beta, Gamma')).toBeInTheDocument();
  });

  it('shows every placement after the winner when more than three placements exist', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 400, placement: 1 }),
        standing({ teamId: 'team-beta', teamName: 'Beta', score: 300, placement: 2 }),
        standing({ teamId: 'team-gamma', teamName: 'Gamma', score: 200, placement: 3 }),
        standing({ teamId: 'team-delta', teamName: 'Delta', score: 100, placement: 4 }),
        standing({ teamId: 'team-epsilon', teamName: 'Epsilon', score: 0, placement: 5 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Beta')).toBeInTheDocument();
    expect(screen.getByText('Third place')).toBeInTheDocument();
    expect(screen.getByText('Gamma')).toBeInTheDocument();
    expect(screen.getByText('4th place')).toBeInTheDocument();
    expect(screen.getByText('Delta')).toBeInTheDocument();
    expect(screen.getByText('5th place')).toBeInTheDocument();
    expect(screen.getByText('Epsilon')).toBeInTheDocument();
  });

  it('lists every participant at placement 1 for an unresolved Super Over with no distinct ranks', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'UNRESOLVED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: null,
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 200, placement: 1 }),
        standing({ teamId: 'team-beta', teamName: 'Beta', score: 200, placement: 1 }),
        standing({ teamId: 'team-gamma', teamName: 'Gamma', score: 200, placement: 1 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Unresolved/i })).toBeInTheDocument();
    expect(screen.getByText(/awaiting an organizer resolution/i)).toBeInTheDocument();
    expect(screen.queryByText(/The winning team is/i)).not.toBeInTheDocument();

    expect(screen.getByText('1st place')).toBeInTheDocument();
    expect(screen.getByText('Alpha, Beta, Gamma')).toBeInTheDocument();
  });

  it('shows the unresolved Super Over state awaiting an organizer resolution', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'UNRESOLVED',
      winnerTeamId: null,
      questions: [],
      standings: [{ teamId: 'team-1', teamName: 'Comet Team', score: 100, placement: 1 }],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Unresolved/i })).toBeInTheDocument();
    expect(screen.getByText(/awaiting an organizer resolution/i)).toBeInTheDocument();
    expect(screen.queryByText(/The winning team is/i)).not.toBeInTheDocument();
  });

  it('renders correct ordinal labels for 11th, 12th and 13th place', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 400, placement: 1 }),
        standing({ teamId: 'team-eleven', teamName: 'Eleven', score: 50, placement: 11 }),
        standing({ teamId: 'team-twelve', teamName: 'Twelve', score: 40, placement: 12 }),
        standing({ teamId: 'team-thirteen', teamName: 'Thirteen', score: 30, placement: 13 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('11th place')).toBeInTheDocument();
    expect(screen.getByText('Eleven')).toBeInTheDocument();
    expect(screen.getByText('12th place')).toBeInTheDocument();
    expect(screen.getByText('Twelve')).toBeInTheDocument();
    expect(screen.getByText('13th place')).toBeInTheDocument();
    expect(screen.getByText('Thirteen')).toBeInTheDocument();
  });

  it('renders correct ordinal labels for 21st, 22nd and 23rd place', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 400, placement: 1 }),
        standing({ teamId: 'team-21', teamName: 'TwentyOne', score: 50, placement: 21 }),
        standing({ teamId: 'team-22', teamName: 'TwentyTwo', score: 40, placement: 22 }),
        standing({ teamId: 'team-23', teamName: 'TwentyThree', score: 30, placement: 23 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('21st place')).toBeInTheDocument();
    expect(screen.getByText('TwentyOne')).toBeInTheDocument();
    expect(screen.getByText('22nd place')).toBeInTheDocument();
    expect(screen.getByText('TwentyTwo')).toBeInTheDocument();
    expect(screen.getByText('23rd place')).toBeInTheDocument();
    expect(screen.getByText('TwentyThree')).toBeInTheDocument();
  });

  it('renders correct ordinal labels for 31st, 32nd and 33rd place', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 400, placement: 1 }),
        standing({ teamId: 'team-31', teamName: 'ThirtyOne', score: 50, placement: 31 }),
        standing({ teamId: 'team-32', teamName: 'ThirtyTwo', score: 40, placement: 32 }),
        standing({ teamId: 'team-33', teamName: 'ThirtyThree', score: 30, placement: 33 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('31st place')).toBeInTheDocument();
    expect(screen.getByText('ThirtyOne')).toBeInTheDocument();
    expect(screen.getByText('32nd place')).toBeInTheDocument();
    expect(screen.getByText('ThirtyTwo')).toBeInTheDocument();
    expect(screen.getByText('33rd place')).toBeInTheDocument();
    expect(screen.getByText('ThirtyThree')).toBeInTheDocument();
  });

  it('renders correct ordinal labels for 111th, 112th and 113th place', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 400, placement: 1 }),
        standing({ teamId: 'team-111', teamName: 'OneEleven', score: 50, placement: 111 }),
        standing({ teamId: 'team-112', teamName: 'OneTwelve', score: 40, placement: 112 }),
        standing({ teamId: 'team-113', teamName: 'OneThirteen', score: 30, placement: 113 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('111th place')).toBeInTheDocument();
    expect(screen.getByText('OneEleven')).toBeInTheDocument();
    expect(screen.getByText('112th place')).toBeInTheDocument();
    expect(screen.getByText('OneTwelve')).toBeInTheDocument();
    expect(screen.getByText('113th place')).toBeInTheDocument();
    expect(screen.getByText('OneThirteen')).toBeInTheDocument();
  });

  it('does not render malformed labels for invalid placement values', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 400, placement: 1 }),
        standing({ teamId: 'team-fraction', teamName: 'Fraction', score: 50, placement: 1.5 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.queryByText(/NaNth place/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/0th place/i)).not.toBeInTheDocument();
    expect(screen.queryByText('Invalid placement')).toBeInTheDocument();
  });

  it('handles missing or null placement values without crashing', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'UNRESOLVED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: null,
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 100, placement: undefined as unknown as number }),
        standing({ teamId: 'team-beta', teamName: 'Beta', score: 100, placement: null as unknown as number }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Unresolved/i })).toBeInTheDocument();
    expect(screen.queryByText(/NaNth place/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/undefined/i)).not.toBeInTheDocument();
    expect(screen.queryByText('Invalid placement')).not.toBeInTheDocument();
  });

  it('does not render placement groups when the completed winner is missing from standings', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-missing',
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 300, placement: 1 }),
        standing({ teamId: 'team-beta', teamName: 'Beta', score: 200, placement: 2 }),
        standing({ teamId: 'team-gamma', teamName: 'Gamma', score: 100, placement: 3 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Completed/i })).toBeInTheDocument();
    expect(screen.getByText(/winning team could not be identified/i)).toBeInTheDocument();
    expect(screen.queryByText('Runner-up')).not.toBeInTheDocument();
    expect(screen.queryByText('Third place')).not.toBeInTheDocument();
    expect(screen.queryByText('1st place')).not.toBeInTheDocument();
    expect(screen.queryByText('2nd place')).not.toBeInTheDocument();
    expect(screen.queryByText('3rd place')).not.toBeInTheDocument();
  });

  it('renders every placement after the winner for a normal completed result', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'COMPLETED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: 'team-alpha',
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 400, placement: 1 }),
        standing({ teamId: 'team-beta', teamName: 'Beta', score: 300, placement: 2 }),
        standing({ teamId: 'team-gamma', teamName: 'Gamma', score: 200, placement: 3 }),
        standing({ teamId: 'team-delta', teamName: 'Delta', score: 100, placement: 4 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /The winning team is Alpha\s*!/i })).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Beta')).toBeInTheDocument();
    expect(screen.getByText('Third place')).toBeInTheDocument();
    expect(screen.getByText('Gamma')).toBeInTheDocument();
    expect(screen.getByText('4th place')).toBeInTheDocument();
    expect(screen.getByText('Delta')).toBeInTheDocument();
  });

  it('renders the unresolved Super Over state unchanged', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver({
      status: 'UNRESOLVED',
      currentQuestionNumber: 2,
      questions: [],
      winnerTeamId: null,
      standings: [
        standing({ teamId: 'team-alpha', teamName: 'Alpha', score: 200, placement: 1 }),
        standing({ teamId: 'team-beta', teamName: 'Beta', score: 100, placement: 2 }),
        standing({ teamId: 'team-gamma', teamName: 'Gamma', score: 100, placement: 2 }),
      ],
    }));

    renderSuperOver();

    expect(await screen.findByRole('heading', { name: /Super Over Unresolved/i })).toBeInTheDocument();
    expect(screen.getByText(/awaiting an organizer resolution/i)).toBeInTheDocument();
    expect(screen.queryByText(/The winning team is/i)).not.toBeInTheDocument();

    expect(screen.getByText('1st place')).toBeInTheDocument();
    expect(screen.getByText('Alpha')).toBeInTheDocument();
    expect(screen.getByText('Runner-up')).toBeInTheDocument();
    expect(screen.getByText('Beta, Gamma')).toBeInTheDocument();
  });

  it('shows a retryable error state when the Super Over state cannot be loaded', async () => {
    vi.mocked(getTeamSuperOver).mockRejectedValue(new ApiRequestError({
      status: 503,
      code: 'SERVICE_UNAVAILABLE',
      message: 'Unavailable',
      kind: 'http',
    }));

    renderSuperOver();

    expect(await screen.findByText(/temporarily unavailable/i)).toBeInTheDocument();
  });

  it('redirects an expired session to the existing login route', async () => {
    vi.mocked(useAuth).mockReturnValue({
      ...auth,
      status: 'anonymous',
      user: null,
      isAuthenticated: false,
      sessionExpired: true,
  sessionNotice: null,
    });

    renderSuperOver();

    expect(await screen.findByText('Login destination')).toBeInTheDocument();
    expect(getTeamSuperOver).not.toHaveBeenCalled();
  });

  it('renders a backend-hosted Super Over question image through the authenticated blob-fetch mechanism', async () => {
    const blob = new Blob(['png'], { type: 'image/png' });
    vi.mocked(apiClient.get).mockResolvedValueOnce({ data: blob } as never);
    const backendUrl = '/api/v1/question-images/11111111-1111-4111-8111-111111111111';
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver());
    vi.mocked(getCurrentSuperOverQuestion).mockResolvedValue([
      { ...baseQuestion, id: 'question-1', questionText: 'Backend image tie-break', mediaUrl: backendUrl, mediaAltText: 'Backend-hosted tie-break graph' },
    ]);

    renderSuperOver();

    const image = await screen.findByRole('img', { name: 'Backend-hosted tie-break graph' });
    expect(apiClient.get).toHaveBeenCalledWith(
      '/v1/question-images/11111111-1111-4111-8111-111111111111',
      expect.objectContaining({ responseType: 'blob', headers: { Accept: 'image/png,image/jpeg' } }),
    );
    expect(image).toHaveAttribute('src', expect.stringMatching(/^blob:/));
    expect(image).toHaveClass('competition-question-media');
  });

  it('renders a backend-hosted Super Over option image through the authenticated blob-fetch mechanism', async () => {
    const blob = new Blob(['png'], { type: 'image/png' });
    vi.mocked(apiClient.get).mockResolvedValueOnce({ data: blob } as never);
    const backendUrl = '/api/v1/question-images/22222222-2222-4222-8222-222222222222';
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver());
    vi.mocked(getCurrentSuperOverQuestion).mockResolvedValue([
      {
        ...baseQuestion,
        id: 'question-1',
        options: [
          { ...baseQuestion.options[0], id: 'option-1', mediaUrl: backendUrl, mediaAltText: 'Backend-hosted option graph' },
          { ...baseQuestion.options[1], id: 'option-2', mediaUrl: null, mediaAltText: null },
        ],
      },
    ]);

    renderSuperOver();

    const image = await screen.findByRole('img', { name: 'Backend-hosted option graph' });
    expect(apiClient.get).toHaveBeenCalledWith(
      '/v1/question-images/22222222-2222-4222-8222-222222222222',
      expect.objectContaining({ responseType: 'blob' }),
    );
    expect(image).toHaveAttribute('src', expect.stringMatching(/^blob:/));
    expect(image).toHaveClass('competition-option__media');
  });

  it('renders no image when a backend-hosted Super Over image fetch fails', async () => {
    vi.mocked(apiClient.get).mockRejectedValueOnce(new Error('not found'));
    const backendUrl = '/api/v1/question-images/33333333-3333-4333-8333-333333333333';
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOver());
    vi.mocked(getCurrentSuperOverQuestion).mockResolvedValue([
      { ...baseQuestion, id: 'question-1', mediaUrl: backendUrl, mediaAltText: 'Missing tie-break graph' },
    ]);

    renderSuperOver();

    await screen.findByText('Hard tie-break question');
    await act(async () => {});
    expect(apiClient.get).toHaveBeenCalledWith(
      '/v1/question-images/33333333-3333-4333-8333-333333333333',
      expect.objectContaining({ responseType: 'blob' }),
    );
    expect(screen.queryByRole('img', { name: 'Missing tie-break graph' })).not.toBeInTheDocument();
  });
});
