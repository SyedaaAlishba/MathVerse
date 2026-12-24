// @vitest-environment jsdom
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { getTeamSuperOver } from '../../src/api/superOverApi';
import { useAuth } from '../../src/hooks/useAuth';
import { getCurrentCompetition, getTeamState } from '../../src/api/teamApi';
import { AwaitingRoomPage } from '../../src/pages/team/AwaitingRoomPage';
import type { AuthContextValue } from '../../src/context/AuthContext';
import type { CurrentCompetitionView, SuperOverTeamView, RoundStatus, TeamStateView } from '../../src/types/api';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));
vi.mock('../../src/api/teamApi', () => ({
  getCurrentCompetition: vi.fn(),
  getTeamState: vi.fn(),
}));
vi.mock('../../src/api/superOverApi', () => ({
  getTeamSuperOver: vi.fn(),
}));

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

const competition: CurrentCompetitionView = {
  competitionId: 'competition-id',
  name: 'MathVerse Championship',
  status: 'ACTIVE',
  paused: false,
};

function superOverView(status: SuperOverTeamView['status'], participating = false): SuperOverTeamView {
  return {
    tieBreakId: 'tie-break-id',
    competitionId: 'competition-id',
    status,
    currentQuestionNumber: 0,
    deadlineAt: null,
    remainingSecondsAtPause: null,
    winnerTeamId: null,
    participating,
    questions: [],
    standings: [],
  };
}

function teamState(status: RoundStatus = 'READY'): TeamStateView {
  return {
    serverTime: '2026-12-08T10:00:00Z',
    competitionStatus: 'ACTIVE',
    round: {
      roundId: status === 'ACTIVE' || status === 'PAUSED' ? 'round-id' : null,
      roundNumber: 4,
      name: 'Regional Challenge',
      status,
      deadlineAt: null,
      remainingSeconds: 0,
    },
    participation: { status: 'ELIGIBLE' },
    paused: false,
  };
}

function renderRoom() {
  return render(
    <MemoryRouter initialEntries={['/team']}>
      <Routes>
        <Route path="/team/*" element={<AwaitingRoomPage />} />
        <Route path="/" element={<p>Login destination</p>} />
        <Route path="/admin/*" element={<p>Admin destination</p>} />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.mocked(useAuth).mockReturnValue(auth);
  vi.mocked(getTeamState).mockResolvedValue(teamState());
  vi.mocked(getCurrentCompetition).mockResolvedValue(competition);
  vi.mocked(getTeamSuperOver).mockResolvedValue(superOverView('READY', false));
});

describe('AwaitingRoomPage', () => {
  it('shows the backend round as not started while the team waits', async () => {
    renderRoom();

    expect((await screen.findAllByText('Please wait. The Admin will start your round shortly.')).length).toBeGreaterThan(0);
    expect(screen.getByText('Round not started')).toBeInTheDocument();
    expect(screen.getByText((_, element) => (
      element?.tagName === 'DD' && element.textContent === 'Round 4: Regional Challenge'
    ))).toBeInTheDocument();
    expect(screen.getByText('Upcoming round')).toBeInTheDocument();
    expect(screen.getByText('MathVerse Championship')).toBeInTheDocument();
    expect(screen.getAllByText('Comet Team').length).toBeGreaterThan(0);
    expect(screen.queryByRole('button', { name: /start round/i })).not.toBeInTheDocument();
    expect(getTeamState).toHaveBeenCalledTimes(1);
    expect(getCurrentCompetition).toHaveBeenCalledTimes(1);
  });

  it('reflects backend enabled ACTIVE state without exposing an unsupported team start action', async () => {
    vi.mocked(getTeamState).mockResolvedValue(teamState('ACTIVE'));
    renderRoom();

    expect((await screen.findAllByText(/The round is live/i)).length).toBeGreaterThan(0);
    expect(screen.getByText('Round in progress')).toBeInTheDocument();
    expect(screen.getByText('Stage')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open live competition' })).toHaveAttribute('href', '/team/competition');
    expect(screen.queryByRole('button', { name: /start round/i })).not.toBeInTheDocument();
  });

  it('links to published results when backend state advances beyond the first round', async () => {
    vi.mocked(getTeamState).mockResolvedValue({
      ...teamState('READY'),
      round: { ...teamState('READY').round!, roundNumber: 2, name: 'Algebra Arena' },
    });
    renderRoom();

    expect(await screen.findByRole('link', { name: 'View published results' })).toHaveAttribute('href', '/team/results');
  });

  it('communicates disabled and unavailable eligibility states', async () => {
    vi.mocked(getTeamState).mockResolvedValue({
      ...teamState('READY'),
      participation: { status: 'NOT_PARTICIPATING' },
      paused: true,
    });
    renderRoom();

    expect((await screen.findAllByText(/round is paused/i)).length).toBeGreaterThan(0);
    expect(screen.getByText('Round paused')).toBeInTheDocument();
    expect(screen.queryByText('ELIMINATED')).not.toBeInTheDocument();
    expect(screen.queryByText('Not paused')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /start round/i })).not.toBeInTheDocument();
  });

  it('explains an elimination without exposing the raw participation status', async () => {
    vi.mocked(getTeamState).mockResolvedValue({
      ...teamState('READY'),
      participation: { status: 'ELIMINATED' },
    });
    renderRoom();

    expect((await screen.findAllByText(/did not qualify/i)).length).toBeGreaterThan(0);
    expect(screen.queryByText('ELIMINATED')).not.toBeInTheDocument();
  });

  it('shows an eliminated-in-R3 team their elimination and accessible results, not next-round waiting', async () => {
    // Regression: backend participation for the currently shown round (R4)
    // would be NOT_PARTICIPATING; elimination comes from backend Qualification
    // records for R3, surfaced in state.participation by the server.
    vi.mocked(getTeamState).mockResolvedValue({
      ...teamState('READY'),
      participation: {
        status: 'ELIMINATED',
        eliminatedAtRoundNumber: 3,
        eliminatedAtRoundName: 'Number Quest',
        cumulativePoints: 2400,
        requiredPoints: 2430,
      },
      round: { ...teamState('READY').round!, roundNumber: 4, name: 'Data Detectives' },
    });
    renderRoom();

    expect((await screen.findAllByText(/eliminated in Round 3 \(Number Quest\)/i)).length).toBeGreaterThan(0);
    expect(screen.getByText('Eliminated')).toBeInTheDocument();
    expect(screen.queryByText(/Admin will start your round shortly/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/not taking part in this round/i)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View published results' })).toHaveAttribute('href', '/team/results');
    expect(screen.getByRole('link', { name: 'View leaderboard' })).toHaveAttribute('href', '/team/leaderboard');
    expect(screen.queryByRole('link', { name: 'Open live competition' })).not.toBeInTheDocument();
  });

  it('shows qualified teams the correct next-round waiting state', async () => {
    vi.mocked(getTeamState).mockResolvedValue({
      ...teamState('READY'),
      participation: { status: 'ELIGIBLE' },
      round: { ...teamState('READY').round!, roundNumber: 4, name: 'Data Detectives' },
    });
    renderRoom();

    expect((await screen.findAllByText(/Admin will start your round shortly/i)).length).toBeGreaterThan(0);
    expect(screen.queryByText(/eliminated/i)).not.toBeInTheDocument();
  });

  it('shows completed eliminated teams ended/final results, not Awaiting Room', async () => {
    vi.mocked(getTeamState).mockResolvedValue({
      ...teamState('RESULTS_PUBLISHED'),
      competitionStatus: 'COMPLETED',
      participation: { status: 'ELIMINATED', eliminatedAtRoundNumber: 3, eliminatedAtRoundName: 'Number Quest' },
    });
    vi.mocked(getCurrentCompetition).mockResolvedValue({ ...competition, status: 'COMPLETED' });
    renderRoom();

    expect((await screen.findAllByText(/The competition has ended/i)).length).toBeGreaterThan(0);
    expect(await screen.findByRole('heading', { name: 'Competition Ended' })).toBeInTheDocument();
    expect(screen.queryByText(/eliminated in Round 3/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Admin will start your round shortly/i)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View leaderboard' })).toBeInTheDocument();
  });

  it('shows a retryable service error and retries the existing state endpoints', async () => {
    vi.mocked(getTeamState).mockRejectedValueOnce(new ApiRequestError({
      status: 503,
      code: 'SERVICE_UNAVAILABLE',
      message: 'Service unavailable',
      kind: 'http',
    }));
    renderRoom();

    expect(await screen.findByRole('alert')).toHaveTextContent(/temporarily unavailable/i);
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(getTeamState).toHaveBeenCalledTimes(2));
    expect((await screen.findAllByText('Please wait. The Admin will start your round shortly.')).length).toBeGreaterThan(0);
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
    renderRoom();

    expect(await screen.findByText('Login destination')).toBeInTheDocument();
    expect(getTeamState).not.toHaveBeenCalled();
  });

  it('offers the Super Over entry when the backend confirms the team is a selected participant', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOverView('ACTIVE', true));

    renderRoom();

    const entry = await screen.findByRole('link', { name: 'Open Super Over' });
    expect(entry).toHaveAttribute('href', '/team/super-over');
    expect(screen.getAllByText(/Super Over tie-break is live/i).length).toBeGreaterThan(0);
  });

  it('keeps the Super Over entry hidden for teams that are not selected participants', async () => {
    vi.mocked(getTeamSuperOver).mockResolvedValue(superOverView('READY', false));

    renderRoom();

    expect((await screen.findAllByText('Please wait. The Admin will start your round shortly.')).length).toBeGreaterThan(0);
    expect(screen.queryByRole('link', { name: /Super Over/i })).not.toBeInTheDocument();
  });
});
