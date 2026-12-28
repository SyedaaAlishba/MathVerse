import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { getTeamResults } from '../../src/api/qualificationApi';
import { getTeamState } from '../../src/api/teamApi';
import { useAuth } from '../../src/hooks/useAuth';
import { TeamResultsPage } from '../../src/pages/team/TeamResultsPage';
import type { AuthContextValue } from '../../src/context/AuthContext';
import type { TeamRoundResultView, TeamStateView } from '../../src/types/api';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));
vi.mock('../../src/api/qualificationApi', () => ({ getTeamResults: vi.fn() }));
vi.mock('../../src/api/teamApi', () => ({ getTeamState: vi.fn() }));

const identity = {
  teamId: 'team-id', loginId: 'team-login', teamName: 'Comet Team', role: 'TEAM' as const,
};
const auth: AuthContextValue = {
  status: 'authenticated', user: identity, error: null, sessionExpired: false,
  sessionNotice: null,
  isAuthenticated: true, loginAdmin: vi.fn(), loginTeam: vi.fn(), logout: vi.fn(),
  refreshSession: vi.fn(), hasRole: vi.fn(() => true),
};

function result(
  roundNumber: number,
  totalPoints: number,
  cumulativePoints: number,
  qualification: TeamRoundResultView['qualification']['status'],
  threshold: number | null = null,
): TeamRoundResultView {
  return {
    roundId: `round-${roundNumber}`, roundNumber, status: 'RESULTS_PUBLISHED', totalPoints,
    cumulativePoints, qualification: { status: qualification, threshold },
  };
}

function state(
  roundNumber = 2,
  participationStatus = 'ELIGIBLE',
  roundStatus: NonNullable<TeamStateView['round']>['status'] = 'READY',
): TeamStateView {
  return {
    serverTime: '2026-12-08T10:00:00Z',
    competitionStatus: 'ACTIVE',
    round: {
      roundId: roundStatus === 'ACTIVE' || roundStatus === 'PAUSED' ? `round-${roundNumber}` : null,
      roundNumber, name: roundNumber === 2 ? 'Algebra Arena' : `Round ${roundNumber}`,
      status: roundStatus,
      deadlineAt: roundStatus === 'ACTIVE' ? '2026-12-08T10:15:00Z' : null,
      remainingSeconds: roundStatus === 'ACTIVE' ? 900 : 0,
    },
    participation: { status: participationStatus }, paused: false,
  };
}

function renderResults() {
  return render(
    <MemoryRouter initialEntries={['/team/results']}>
      <Routes>
        <Route path="/team/results" element={<TeamResultsPage />} />
        <Route path="/team/competition" element={<p>Competition destination</p>} />
        <Route path="/team" element={<p>Awaiting Room</p>} />
        <Route path="/" element={<p>Login destination</p>} />
        <Route path="/admin" element={<p>Admin destination</p>} />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.mocked(useAuth).mockReturnValue(auth);
  vi.mocked(getTeamResults).mockResolvedValue([]);
  vi.mocked(getTeamState).mockResolvedValue(state());
});

describe('TeamResultsPage', () => {
  it('shows only published backend scores and qualification and uses backend next-round details', async () => {
    vi.mocked(getTeamResults).mockResolvedValue([result(1, 900, 900, 'QUALIFIED', 810)]);
    renderResults();

    expect(await screen.findByText('Qualification confirmed after Round 1.')).toBeInTheDocument();
    expect(screen.getByText('Backend qualification threshold: 810 points.')).toBeInTheDocument();
    expect(screen.getByText(/Next round: Round 2/)).toHaveTextContent('Algebra Arena');
    expect(screen.getByRole('link', { name: 'View leaderboard' })).toHaveAttribute('href', '/team/leaderboard');
    expect(screen.getAllByText('900')).toHaveLength(2);
    expect(screen.queryByText(/correct answer|answer key/i)).not.toBeInTheDocument();
    expect(getTeamResults).toHaveBeenCalledTimes(1);
    expect(getTeamState).toHaveBeenCalledTimes(1);
  });

  it('shows only Round 1 when the backend omits unplayed rounds after Round 1 elimination', async () => {
    vi.mocked(getTeamResults).mockResolvedValue([result(1, 500, 500, 'ELIMINATED', 810)]);
    vi.mocked(getTeamState).mockResolvedValue(state(3, 'ELIMINATED'));
    renderResults();

    expect(await screen.findByText('Eliminated')).toBeInTheDocument();
    expect(screen.getByText('Qualification ended after Round 1.')).toBeInTheDocument();
    expect(screen.getByText('ELIMINATED')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Round 1' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Round 2' })).not.toBeInTheDocument();
    expect(screen.queryByText(/Next round:/)).not.toBeInTheDocument();
  });

  it('shows Rounds 1 and 2 via round selection when the backend omits unplayed rounds after Round 2 elimination', async () => {
    vi.mocked(getTeamResults).mockResolvedValue([
      result(1, 900, 900, 'QUALIFIED', 810),
      result(2, 400, 1300, 'ELIMINATED', 1620),
    ]);
    vi.mocked(getTeamState).mockResolvedValue(state(3, 'ELIMINATED'));
    renderResults();

    expect(await screen.findByText('Qualification ended after Round 2.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Round 2' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Round 1' })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Round 1/i }));
    expect(screen.getByRole('heading', { name: 'Round 1' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Round 2' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Round 3/i })).toBeDisabled();
    expect(screen.queryByRole('heading', { name: 'Round 3' })).not.toBeInTheDocument();
  });

  it('keeps a played published round visible when its score is zero', async () => {
    vi.mocked(getTeamResults).mockResolvedValue([result(1, 0, 0, 'ELIMINATED', 810)]);
    vi.mocked(getTeamState).mockResolvedValue(state(2, 'ELIMINATED'));
    renderResults();

    expect(await screen.findByRole('heading', { name: 'Round 1' })).toBeInTheDocument();
    expect(screen.getByText('ELIMINATED')).toBeInTheDocument();
    expect(screen.getAllByText('0')).toHaveLength(2);
    expect(screen.queryByRole('heading', { name: 'Round 2' })).not.toBeInTheDocument();
  });

  it('keeps each backend-published round selectable as a qualified team progresses', async () => {
    vi.mocked(getTeamResults).mockResolvedValue([
      result(1, 900, 900, 'QUALIFIED', 810),
      result(2, 800, 1700, 'QUALIFIED', 1620),
      result(3, 900, 2600, 'QUALIFIED', 2430),
    ]);
    vi.mocked(getTeamState).mockResolvedValue(state(4, 'ELIGIBLE'));
    renderResults();

    expect(await screen.findByText('Qualification confirmed after Round 3.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Round 3' })).toBeInTheDocument();
    for (const roundNumber of [1, 2, 3]) {
      fireEvent.click(screen.getByRole('button', { name: new RegExp(`Round ${roundNumber}`, 'i') }));
      expect(screen.getByRole('heading', { name: `Round ${roundNumber}` })).toBeInTheDocument();
    }
    expect(screen.getByText(/Next round: Round 4/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Round 4/i })).toBeDisabled();
    expect(screen.queryByRole('heading', { name: 'Round 4' })).not.toBeInTheDocument();
  });

  it('shows final completion after the backend publishes Round 4', async () => {
    vi.mocked(getTeamResults).mockResolvedValue([
      result(1, 900, 900, 'QUALIFIED', 810),
      result(2, 800, 1700, 'QUALIFIED', 1620),
      result(3, 1000, 2700, 'QUALIFIED', 2430),
      result(4, 800, 3500, 'NOT_APPLICABLE'),
    ]);
    renderResults();

    expect(await screen.findByRole('heading', { name: 'Competition Ended' })).toBeInTheDocument();
    expect(screen.getByText('The four-round competition has finished. Your final published results are below.')).toBeInTheDocument();
    expect(screen.getByText(/latest qualification decision is qualified after Round 3/i)).toBeInTheDocument();
    expect(screen.getByText('800')).toBeInTheDocument();
    for (const roundNumber of [1, 2, 3, 4]) {
      fireEvent.click(screen.getByRole('button', { name: new RegExp(`Round ${roundNumber}`, 'i') }));
      expect(screen.getByRole('heading', { name: `Round ${roundNumber}` })).toBeInTheDocument();
    }
  });

  it('shows an unpublished waiting state without inventing scores or qualification', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state(1, 'ELIGIBLE', 'RESULTS_PENDING'));
    renderResults();
    expect(await screen.findByText('Results are not available yet.')).toBeInTheDocument();
    expect(screen.getByText(/after the backend publishes/i)).toBeInTheDocument();
    expect(screen.queryByText(/Round score|Cumulative score|QUALIFIED|ELIMINATED/)).not.toBeInTheDocument();
  });

  it('sends a direct Results URL to Competition when backend state says the eligible round is active', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state(1, 'ELIGIBLE', 'ACTIVE'));
    renderResults();
    expect(await screen.findByText('Competition destination')).toBeInTheDocument();
    expect(getTeamResults).toHaveBeenCalledTimes(1);
  });

  it('sends a direct Results URL to Awaiting Room when backend state says the round is READY', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state(1, 'ELIGIBLE', 'READY'));
    renderResults();
    expect(await screen.findByText('Awaiting Room')).toBeInTheDocument();
  });

  it('shows a retryable API error when published results cannot be loaded', async () => {
    vi.mocked(getTeamResults)
      .mockRejectedValueOnce(new ApiRequestError({ status: 503, code: 'SERVICE_UNAVAILABLE', message: 'Unavailable', kind: 'http' }))
      .mockResolvedValueOnce([result(1, 950, 950, 'QUALIFIED', 810)]);
    renderResults();
    expect(await screen.findByRole('alert')).toHaveTextContent(/temporarily unavailable/i);
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Qualification confirmed after Round 1.')).toBeInTheDocument();
  });

  it('keeps published scores visible if next-round state is unavailable', async () => {
    vi.mocked(getTeamResults).mockResolvedValue([result(1, 875, 875, 'QUALIFIED', 810)]);
    vi.mocked(getTeamState).mockRejectedValue(new TypeError('network unavailable'));
    renderResults();
    expect(await screen.findAllByText('875')).toHaveLength(2);
    expect(screen.getByText(/not provided next-round information yet/i)).toBeInTheDocument();
    expect(screen.getByText(/Showing the latest available information/i)).toBeInTheDocument();
  });

  it('redirects an expired session to login', async () => {
    vi.mocked(useAuth).mockReturnValue({
      ...auth, status: 'anonymous', user: null, isAuthenticated: false, sessionExpired: true,
  sessionNotice: null,
    });
    renderResults();
    expect(await screen.findByText('Login destination')).toBeInTheDocument();
    expect(getTeamResults).not.toHaveBeenCalled();
  });
});
