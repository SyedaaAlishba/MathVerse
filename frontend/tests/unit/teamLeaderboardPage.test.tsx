// @vitest-environment jsdom
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { getLeaderboard } from '../../src/api/leaderboardApi';
import { useAuth } from '../../src/hooks/useAuth';
import { TeamLeaderboardPage } from '../../src/pages/team/TeamLeaderboardPage';
import type { AuthContextValue } from '../../src/context/AuthContext';
import type { LeaderboardEntry } from '../../src/types/api';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));
vi.mock('../../src/api/leaderboardApi', () => ({ getLeaderboard: vi.fn() }));

const identity = {
  teamId: 'team-current', loginId: 'team-login', teamName: 'Current Meteors', role: 'TEAM' as const,
};
const auth: AuthContextValue = {
  status: 'authenticated', user: identity, error: null, sessionExpired: false,
  sessionNotice: null,
  isAuthenticated: true, loginAdmin: vi.fn(), loginTeam: vi.fn(), logout: vi.fn(),
  refreshSession: vi.fn(), hasRole: vi.fn(() => true),
};

const leaderboard: LeaderboardEntry[] = [
  { teamId: 'team-first', teamName: 'First Comets', cumulativePoints: 1200, rank: 1 },
  { teamId: 'team-second', teamName: 'Second Meteors', cumulativePoints: 1000, rank: 2 },
  { teamId: 'team-current', teamName: 'Current Meteors', cumulativePoints: 1000, rank: 2 },
  { teamId: 'team-fourth', teamName: 'Fourth Stars', cumulativePoints: 700, rank: 4 },
];

function renderLeaderboard() {
  return render(
    <MemoryRouter initialEntries={['/team/leaderboard']}>
      <Routes>
        <Route path="/team/leaderboard" element={<TeamLeaderboardPage />} />
        <Route path="/team/results" element={<p>Results destination</p>} />
        <Route path="/team" element={<p>Awaiting Room</p>} />
        <Route path="/" element={<p>Login destination</p>} />
        <Route path="/admin" element={<p>Admin destination</p>} />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.mocked(useAuth).mockReturnValue(auth);
  vi.mocked(getLeaderboard).mockResolvedValue(leaderboard);
});

afterEach(() => {
  vi.useRealTimers();
});

describe('TeamLeaderboardPage', () => {
  it('preserves backend ordering and equal-score competition ranks, and shows the team position', async () => {
    renderLeaderboard();

    expect(await screen.findByText('First Comets')).toBeInTheDocument();
    const list = screen.getByRole('region', { name: 'Team leaderboard standings' });
    const items = within(list).getAllByRole('listitem');
    expect(items.map((item) => item.textContent)).toEqual([
      '1First Comets1200Not applicable',
      '2Second Meteors1000Not applicable',
      '2Current MeteorsYour team1000Not applicable',
      '4Fourth Stars700Not applicable',
    ]);

    const position = screen.getByRole('region', { name: 'Your team position' });
    expect(position).toHaveTextContent('Current Meteors');
    expect(position).toHaveTextContent('Rank2');
    expect(position).toHaveTextContent('Cumulative score1000');
    expect(getLeaderboard).toHaveBeenCalledWith();
  });

  it('promotes the Super Over winner to the first row with the badge only beside the winner, preserving scores and ranks', async () => {
    const superOverLeaderboard: LeaderboardEntry[] = [
      { teamId: 'team-second', teamName: 'Second Meteors', cumulativePoints: 1000, rank: 2, superOverWinner: true },
      { teamId: 'team-first', teamName: 'First Comets', cumulativePoints: 1200, rank: 1 },
      { teamId: 'team-current', teamName: 'Current Meteors', cumulativePoints: 1000, rank: 2 },
      { teamId: 'team-fourth', teamName: 'Fourth Stars', cumulativePoints: 700, rank: 4 },
    ];
    vi.mocked(getLeaderboard).mockResolvedValueOnce(superOverLeaderboard);
    renderLeaderboard();

    await screen.findByText('Second Meteors');

    const list = screen.getByRole('region', { name: 'Team leaderboard standings' });
    const items = within(list).getAllByRole('listitem');

    // Winner is the first displayed row even though it is not top by normal score.
    expect(items.map((item) => item.textContent)).toEqual([
      '2Second Meteors1000Not applicable',
      '1First Comets1200Not applicable',
      '2Current MeteorsYour team1000Not applicable',
      '4Fourth Stars700Not applicable',
    ]);

    // Scores and competition ranks are unchanged (winner kept rank 2, score 1000).
    expect(items[0]).toHaveTextContent('2');
    expect(items[0]).toHaveTextContent('1000');

    // Badge appears exactly once, only beside the winning team.
    const badges = screen.getAllByTitle('SUPER OVER WINNER');
    expect(badges).toHaveLength(1);
    expect(within(items[0]).getByTitle('SUPER OVER WINNER')).toBeInTheDocument();
    expect(within(items[1]).queryByTitle('SUPER OVER WINNER')).toBeNull();
    expect(within(items[2]).queryByTitle('SUPER OVER WINNER')).toBeNull();
    expect(within(items[3]).queryByTitle('SUPER OVER WINNER')).toBeNull();
  });

  it('refreshes from the existing endpoint on the live refresh interval', async () => {
    vi.useFakeTimers();
    renderLeaderboard();
    await act(async () => { await Promise.resolve(); await Promise.resolve(); });
    expect(getLeaderboard).toHaveBeenCalledTimes(1);

    vi.mocked(getLeaderboard).mockResolvedValueOnce([
      ...leaderboard,
      { teamId: 'team-new', teamName: 'New Pulsars', cumulativePoints: 500, rank: 5 },
    ]);
    await act(async () => { await vi.advanceTimersByTimeAsync(5_000); });

    expect(getLeaderboard).toHaveBeenCalledTimes(2);
    expect(screen.getByText('New Pulsars')).toBeInTheDocument();
  });

  it('backs off exponentially on polling failures and resets to base interval after a success', async () => {
    vi.useFakeTimers();
    const error503 = new ApiRequestError({
      status: 503,
      code: 'SERVICE_UNAVAILABLE',
      message: 'Unavailable',
      kind: 'http',
    });

    vi.mocked(getLeaderboard)
      .mockRejectedValueOnce(error503) // t=0 (fail #1 -> next at 10s)
      .mockRejectedValueOnce(error503) // t=10s (fail #2 -> next at 20s)
      .mockResolvedValueOnce(leaderboard) // t=30s (success -> resets to 5s)
      .mockResolvedValueOnce([
        ...leaderboard,
        { teamId: 'team-fifth', teamName: 'Fifth Comets', cumulativePoints: 400, rank: 5 },
      ]);

    renderLeaderboard();
    await act(async () => { await Promise.resolve(); await Promise.resolve(); });
    expect(getLeaderboard).toHaveBeenCalledTimes(1);

    // At 5s (base interval), must NOT have retried because backoff is 10s
    await act(async () => { await vi.advanceTimersByTimeAsync(5_000); });
    expect(getLeaderboard).toHaveBeenCalledTimes(1);

    // At 10s total, 2nd attempt fires (and fails -> next backoff 20s)
    await act(async () => { await vi.advanceTimersByTimeAsync(5_000); });
    expect(getLeaderboard).toHaveBeenCalledTimes(2);

    // At 10s after fail #2 (20s total), must NOT have retried yet
    await act(async () => { await vi.advanceTimersByTimeAsync(10_000); });
    expect(getLeaderboard).toHaveBeenCalledTimes(2);

    // At 20s after fail #2 (30s total), 3rd attempt fires and succeeds (resets backoff to 5s)
    await act(async () => { await vi.advanceTimersByTimeAsync(10_000); });
    expect(getLeaderboard).toHaveBeenCalledTimes(3);
    expect(screen.getByText('First Comets')).toBeInTheDocument();

    // At 5s after success (35s total), 4th attempt fires at the base interval
    await act(async () => { await vi.advanceTimersByTimeAsync(5_000); });
    expect(getLeaderboard).toHaveBeenCalledTimes(4);
    expect(screen.getByText('Fifth Comets')).toBeInTheDocument();
  });

  it('shows the initial loading state', () => {
    vi.mocked(getLeaderboard).mockReturnValue(new Promise(() => undefined));
    renderLeaderboard();
    expect(screen.getByText('Loading live leaderboard')).toBeInTheDocument();
  });

  it('shows a retryable API error and recovers', async () => {
    vi.mocked(getLeaderboard)
      .mockRejectedValueOnce(new ApiRequestError({ status: 503, code: 'SERVICE_UNAVAILABLE', message: 'Unavailable', kind: 'http' }))
      .mockResolvedValueOnce(leaderboard);
    renderLeaderboard();

    expect(await screen.findByRole('alert')).toHaveTextContent(/temporarily unavailable/i);
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('First Comets')).toBeInTheDocument();
  });

  it('handles an empty leaderboard response without synthesizing ranks', async () => {
    vi.mocked(getLeaderboard).mockResolvedValue([]);
    renderLeaderboard();
    expect(await screen.findByText('No leaderboard entries are available.')).toBeInTheDocument();
    expect(screen.getByText(/not included in the leaderboard response/i)).toBeInTheDocument();
  });

  it('redirects an expired session to the existing login route', async () => {
    vi.mocked(useAuth).mockReturnValue({
      ...auth, status: 'anonymous', user: null, isAuthenticated: false, sessionExpired: true,
  sessionNotice: null,
    });
    renderLeaderboard();
    expect(await screen.findByText('Login destination')).toBeInTheDocument();
    expect(getLeaderboard).not.toHaveBeenCalled();
  });
});
