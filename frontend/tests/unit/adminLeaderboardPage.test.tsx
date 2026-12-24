import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { getAdminLeaderboard } from '../../src/api/leaderboardApi';
import { ApiRequestError } from '../../src/api/httpClient';
import { AdminLeaderboardPage } from '../../src/pages/admin/AdminLeaderboardPage';
import type { AdminLeaderboardEntry } from '../../src/types/api';

vi.mock('../../src/api/leaderboardApi', () => ({ getAdminLeaderboard: vi.fn() }));

const entries: AdminLeaderboardEntry[] = [
  { teamId: 'team-a', teamName: 'Team A', cumulativePoints: 2430, rank: 1, qualificationStatus: 'QUALIFIED', qualificationThreshold: 2430 },
  { teamId: 'team-b', teamName: 'Team B', cumulativePoints: 2430, rank: 1, qualificationStatus: 'QUALIFIED', qualificationThreshold: 2430 },
  { teamId: 'team-c', teamName: 'Team C', cumulativePoints: 1620, rank: 3, qualificationStatus: 'ELIMINATED', qualificationThreshold: 2430 },
  { teamId: 'team-d', teamName: 'Team D', cumulativePoints: 0, rank: 4, qualificationStatus: 'NOT_APPLICABLE', qualificationThreshold: null },
];

function renderPage() {
  return render(<MemoryRouter><AdminLeaderboardPage /></MemoryRouter>);
}

describe('AdminLeaderboardPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(getAdminLeaderboard).mockResolvedValue(entries);
  });

  it('loads and displays team ranks, cumulative scores, and qualification status with equal ranks preserved', async () => {
    renderPage();

    expect(screen.getByText('Loading admin leaderboard')).toBeInTheDocument();
    expect(await screen.findByText('Team A')).toBeInTheDocument();
    expect(getAdminLeaderboard).toHaveBeenCalledTimes(1);
    expect(getAdminLeaderboard).toHaveBeenCalledWith();

    const ranks = screen.getAllByLabelText(/Rank \d+/).map((node) => node.textContent);
    expect(ranks).toEqual(['1', '1', '3', '4']);
    expect(screen.getAllByLabelText(/\d+ points/).map((node) => node.textContent)).toEqual(['2430', '2430', '1620', '0']);
    expect(screen.getAllByText('Qualified')).toHaveLength(2);
    expect(screen.getByText('Eliminated')).toBeInTheDocument();
    expect(screen.getByText('Not applicable')).toBeInTheDocument();
    expect(screen.getAllByText('Threshold: 2430').length).toBeGreaterThan(0);
  });

  it('promotes the Super Over winner to the first row with the badge only beside the winner, preserving ranks and scores', async () => {
    const superOverEntries: AdminLeaderboardEntry[] = [
      { ...entries[1], superOverWinner: true }, // Team B: winner, kept rank 1 and 2430 points
      entries[0], // Team A
      entries[2], // Team C
      entries[3], // Team D
    ];
    vi.mocked(getAdminLeaderboard).mockResolvedValueOnce(superOverEntries);
    renderPage();

    await screen.findByText('Team B');

    const table = screen.getByRole('table');
    const rows = table.querySelectorAll('tbody tr');
    expect(rows).toHaveLength(4);

    // Winner is the first displayed row even though it ties Team A on normal score.
    expect(rows[0]).toHaveTextContent('Team B');
    expect(rows[1]).toHaveTextContent('Team A');
    expect(rows[2]).toHaveTextContent('Team C');
    expect(rows[3]).toHaveTextContent('Team D');

    // Rank and score preserved for the winner (no extra points, no re-ranking).
    expect(rows[0]).toHaveTextContent('1');
    expect(rows[0]).toHaveTextContent('2430');

    // Badge appears exactly once, only beside the winning team.
    const badges = screen.getAllByTitle('SUPER OVER WINNER');
    expect(badges).toHaveLength(1);
    expect(rows[0]).toContainElement(badges[0]);
    expect(rows[1].querySelector('[title="SUPER OVER WINNER"]')).toBeNull();
    expect(rows[2].querySelector('[title="SUPER OVER WINNER"]')).toBeNull();
    expect(rows[3].querySelector('[title="SUPER OVER WINNER"]')).toBeNull();
  });

  it('refreshes leaderboard data', async () => {
    renderPage();
    await screen.findByText('Team A');
    vi.mocked(getAdminLeaderboard).mockResolvedValueOnce([{ ...entries[0], cumulativePoints: 2500 }]);

    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
    await waitFor(() => expect(getAdminLeaderboard).toHaveBeenCalledTimes(2));
    expect(await screen.findByText('2500')).toBeInTheDocument();
  });

  it('shows No Competition Available with a create path when no competition exists', async () => {
    vi.mocked(getAdminLeaderboard).mockRejectedValueOnce(
      new ApiRequestError({ status: 404, code: 'NOT_FOUND', message: 'Resource not found', kind: 'http' }),
    );
    renderPage();

    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    expect(screen.getByText(/Create a new competition to view leaderboard standings/i)).toBeInTheDocument();
    expect(screen.queryByText('Leaderboard unavailable')).not.toBeInTheDocument();
    expect(screen.queryByText('Leaderboard data is currently unavailable.')).not.toBeInTheDocument();
    const createLink = screen.getByRole('link', { name: 'Create Competition' });
    expect(createLink).toHaveAttribute('href', '/admin/competitions');
  });

  it('loads leaderboard entries after a competition is created', async () => {
    vi.mocked(getAdminLeaderboard)
      .mockRejectedValueOnce(new ApiRequestError({ status: 404, code: 'NOT_FOUND', message: 'Resource not found', kind: 'http' }))
      .mockResolvedValueOnce(entries);
    renderPage();

    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));

    expect(await screen.findByText('Team A')).toBeInTheDocument();
    expect(screen.queryByText('No Competition Available')).not.toBeInTheDocument();
  });

  it('shows an empty state', async () => {
    vi.mocked(getAdminLeaderboard).mockResolvedValue([]);
    renderPage();
    expect(await screen.findByText('No leaderboard entries are available.')).toBeInTheDocument();
  });

  it('shows errors and retries', async () => {
    vi.mocked(getAdminLeaderboard).mockRejectedValueOnce(new ApiRequestError({ status: 500, code: 'ERR', message: 'boom', kind: 'http' }));
    renderPage();
    expect(await screen.findByText('Leaderboard unavailable')).toBeInTheDocument();
    expect(screen.getByText('boom')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Team A')).toBeInTheDocument();
  });

  it('shows permission failures', async () => {
    vi.mocked(getAdminLeaderboard).mockRejectedValueOnce(new ApiRequestError({ status: 403, code: 'FORBIDDEN', message: 'no', kind: 'http' }));
    renderPage();
    expect(await screen.findByText('You are not permitted to view the admin leaderboard.')).toBeInTheDocument();
  });
});
