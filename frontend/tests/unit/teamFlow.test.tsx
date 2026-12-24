import { fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { getRoundQuestions } from '../../src/api/questionApi';
import { getLeaderboard } from '../../src/api/leaderboardApi';
import { getTeamResults } from '../../src/api/qualificationApi';
import { getAcceptedSubmissions } from '../../src/api/submissionApi';
import { getCurrentCompetition, getTeamState } from '../../src/api/teamApi';
import { getTeamSuperOver } from '../../src/api/superOverApi';
import { useAuth } from '../../src/hooks/useAuth';
import type { AuthContextValue } from '../../src/context/AuthContext';
import { AwaitingRoomPage } from '../../src/pages/team/AwaitingRoomPage';
import { CompetitionPage } from '../../src/pages/team/CompetitionPage';
import { TeamLeaderboardPage } from '../../src/pages/team/TeamLeaderboardPage';
import { TeamResultsPage } from '../../src/pages/team/TeamResultsPage';
import type {
  CurrentCompetitionView,
  LeaderboardEntry,
  SuperOverTeamView,
  TeamQuestionView,
  TeamRoundResultView,
  TeamStateView,
} from '../../src/types/api';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));
vi.mock('../../src/api/questionApi', () => ({ getRoundQuestions: vi.fn() }));
vi.mock('../../src/api/leaderboardApi', () => ({ getLeaderboard: vi.fn() }));
vi.mock('../../src/api/qualificationApi', () => ({ getTeamResults: vi.fn() }));
vi.mock('../../src/api/submissionApi', () => ({
  getAcceptedSubmissions: vi.fn(), submitAnswer: vi.fn(),
}));
vi.mock('../../src/api/teamApi', () => ({
  getCurrentCompetition: vi.fn(), getTeamState: vi.fn(),
}));
vi.mock('../../src/api/superOverApi', () => ({
  getTeamSuperOver: vi.fn(),
}));
vi.mock('../../src/pages/team/CosmicPlanetScene', () => ({
  CosmicPlanetScene: () => <div data-testid="cosmic-planet-scene-mock" aria-hidden="true" />,
}));

const team = {
  teamId: 'team-1', loginId: 'comets', teamName: 'Comet Team', role: 'TEAM' as const,
};
const authenticated: AuthContextValue = {
  status: 'authenticated', user: team, error: null, sessionExpired: false,
  sessionNotice: null,
  isAuthenticated: true, loginAdmin: vi.fn(), loginTeam: vi.fn(), logout: vi.fn(),
  refreshSession: vi.fn(), hasRole: vi.fn(() => true),
};
const competition: CurrentCompetitionView = {
  competitionId: 'competition-1', name: 'MathVerse Championship', status: 'ACTIVE', paused: false,
};

function teamState(
  roundNumber: number,
  status: NonNullable<TeamStateView['round']>['status'],
  participation = 'ELIGIBLE',
): TeamStateView {
  return {
    serverTime: '2026-12-08T10:00:00Z',
    competitionStatus: 'ACTIVE',
    round: {
      roundId: status === 'ACTIVE' || status === 'PAUSED' ? `round-${roundNumber}` : null,
      roundNumber, name: `Round ${roundNumber} Name`, status,
      deadlineAt: status === 'ACTIVE' ? '2026-12-08T10:15:00Z' : null,
      remainingSeconds: status === 'ACTIVE' ? 900 : 0,
    },
    participation: { status: participation }, paused: status === 'PAUSED',
  };
}

function result(
  roundNumber: number,
  qualification: TeamRoundResultView['qualification']['status'],
  totalPoints = 900,
  cumulativePoints = totalPoints,
  threshold: number | null = qualification === 'NOT_APPLICABLE' ? null : 810,
): TeamRoundResultView {
  return {
    roundId: `round-${roundNumber}`, roundNumber, status: 'RESULTS_PUBLISHED',
    totalPoints, cumulativePoints, qualification: { status: qualification, threshold },
  };
}

const question: TeamQuestionView = {
  id: 'question-r2', questionScope: 'MAIN', questionText: 'Round 2 live question',
  contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null,
  difficulty: 'EASY', points: 100,
  options: [{
    id: 'option-r2', optionLabel: 'A', optionText: 'Option A',
    contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null,
  }],
};

const leaderboard: LeaderboardEntry[] = [
  { teamId: 'another-team', teamName: 'Other Team', cumulativePoints: 1000, rank: 1 },
  { teamId: 'team-1', teamName: 'Comet Team', cumulativePoints: 900, rank: 2 },
];

function superOverView(participating = false): SuperOverTeamView {
  return {
    tieBreakId: 'tie-break-id',
    competitionId: 'competition-id',
    status: 'READY',
    currentQuestionNumber: 0,
    deadlineAt: null,
    remainingSecondsAtPause: null,
    winnerTeamId: null,
    participating,
    questions: [],
    standings: [],
  };
}

function renderFlow(initialPath = '/team') {
  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <Routes>
        <Route path="/" element={<p>Login destination</p>} />
        <Route path="/admin/*" element={<p>Admin destination</p>} />
        <Route path="/team/competition" element={<CompetitionPage />} />
        <Route path="/team/results" element={<TeamResultsPage />} />
        <Route path="/team/leaderboard" element={<TeamLeaderboardPage />} />
        <Route path="/team/*" element={<AwaitingRoomPage />} />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.mocked(useAuth).mockReturnValue(authenticated);
  vi.mocked(getTeamState).mockResolvedValue(teamState(1, 'READY'));
  vi.mocked(getCurrentCompetition).mockResolvedValue(competition);
  vi.mocked(getTeamResults).mockResolvedValue([]);
  vi.mocked(getLeaderboard).mockResolvedValue(leaderboard);
  vi.mocked(getRoundQuestions).mockResolvedValue([question]);
  vi.mocked(getAcceptedSubmissions).mockResolvedValue([]);
  vi.mocked(getTeamSuperOver).mockResolvedValue(superOverView(false));
});

describe('Team flow integration', () => {
  it('moves an eligible team from Awaiting Room through published results into the same next-round Competition screen', async () => {
    const roundTwoReady = teamState(2, 'READY');
    const roundTwoActive = teamState(2, 'ACTIVE');
    vi.mocked(getTeamState)
      .mockResolvedValueOnce(roundTwoReady)
      .mockResolvedValueOnce(roundTwoReady)
      .mockResolvedValueOnce(roundTwoActive)
      .mockResolvedValue(roundTwoActive);
    vi.mocked(getTeamResults).mockResolvedValue([result(1, 'QUALIFIED', 900, 900, 810)]);

    renderFlow();
    fireEvent.click(await screen.findByRole('link', { name: 'View published results' }));
    expect(await screen.findByText('Qualification confirmed after Round 1.')).toBeInTheDocument();
    expect(screen.getByText(/Next round: Round 2/)).toHaveTextContent('Round 2 Name');

    fireEvent.click(screen.getByRole('link', { name: 'Back to Awaiting Room' }));
    fireEvent.click(await screen.findByRole('link', { name: 'Open live competition' }));
    expect(await screen.findByText('Round 2 live question')).toBeInTheDocument();
    expect(getRoundQuestions).toHaveBeenCalledWith('round-2');
  });

  it('lets an eliminated team reach the leaderboard from its published result', async () => {
    vi.mocked(getTeamState).mockResolvedValue(teamState(2, 'READY', 'ELIMINATED'));
    vi.mocked(getTeamResults).mockResolvedValue([result(1, 'ELIMINATED', 500, 500, 810)]);

    renderFlow();
    fireEvent.click(await screen.findByRole('link', { name: 'View published results' }));
    expect(await screen.findByText('Qualification ended after Round 1.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('link', { name: 'View leaderboard' }));
    const standings = await screen.findByRole('region', { name: 'Team leaderboard standings' });
    expect(within(standings).getByText('Comet Team')).toBeInTheDocument();
  });

  it('shows final Round 4 results followed by the leaderboard without creating a Round 5', async () => {
    vi.mocked(getTeamResults).mockResolvedValue([
      result(1, 'QUALIFIED', 900, 900, 810),
      result(2, 'QUALIFIED', 900, 1800, 1620),
      result(3, 'QUALIFIED', 900, 2700, 2430),
      result(4, 'NOT_APPLICABLE', 900, 3600, null),
    ]);
    vi.mocked(getTeamState).mockResolvedValue(teamState(4, 'RESULTS_PUBLISHED'));

    renderFlow('/team/results');
    expect(await screen.findByRole('heading', { name: 'Competition Ended' })).toBeInTheDocument();
    expect(screen.getByText(/Latest published result: Round 4/)).toBeInTheDocument();
    expect(screen.queryByText(/Round 5|Super Over.*Round/i)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('link', { name: 'View leaderboard' }));
    expect(await screen.findByText('Other Team')).toBeInTheDocument();
  });

  it('uses the authenticated session guard on a direct team deep link', async () => {
    vi.mocked(useAuth).mockReturnValue({
      ...authenticated, status: 'anonymous', user: null, isAuthenticated: false, sessionExpired: true,
  sessionNotice: null,
    });
    renderFlow('/team/leaderboard');
    expect(await screen.findByText('Login destination')).toBeInTheDocument();
    expect(getLeaderboard).not.toHaveBeenCalled();
  });
});
