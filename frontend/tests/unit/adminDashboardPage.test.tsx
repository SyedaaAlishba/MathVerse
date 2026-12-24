import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { getAdminMonitoring } from '../../src/api/monitoringApi';
import { AdminDashboardPage } from '../../src/pages/admin/AdminDashboardPage';
import type { AdminMonitoringResponse } from '../../src/types/api';

vi.mock('../../src/api/monitoringApi', () => ({
  getAdminMonitoring: vi.fn(),
}));

const mockMonitoring = {
  competitionId: 'comp-1',
  competitionName: 'MathVerse Championship',
  competitionStatus: 'ACTIVE' as AdminMonitoringResponse['competitionStatus'],
  globalPaused: false,
  currentRound: {
    roundId: 'round-1',
    roundName: 'Mind Maze',
    roundNumber: 1,
    status: 'ACTIVE',
    deadlineAt: '2026-12-09T12:00:00Z',
    remainingSeconds: 600,
  },
  participatingTeamCount: 42,
  submissionCount: 128,
  pendingVerificationCount: 1,
  healthIndicators: [
    { code: 'ROUND_CLOSURE', status: 'HEALTHY' },
  ],
} satisfies AdminMonitoringResponse;

describe('AdminDashboardPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('shows loading indicator while fetching dashboard data', () => {
    vi.mocked(getAdminMonitoring).mockReturnValue(new Promise(() => {}));
    render(
      <MemoryRouter>
        <AdminDashboardPage />
      </MemoryRouter>,
    );
    expect(screen.getByText('Loading dashboard data')).toBeInTheDocument();
  });

  it('shows error state and retries on click', async () => {
    const error = new ApiRequestError({ status: 503, code: 'SERVICE_UNAVAILABLE', message: 'Unavailable', kind: 'http' });
    const success = { ...mockMonitoring };
    vi.mocked(getAdminMonitoring)
      .mockRejectedValueOnce(error)
      .mockResolvedValueOnce(success);

    render(
      <MemoryRouter>
        <AdminDashboardPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText('Dashboard unavailable')).toBeInTheDocument();
    expect(screen.getByText(/Competition services are temporarily unavailable/i)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => {
      expect(getAdminMonitoring).toHaveBeenCalledTimes(2);
    });
    expect(await screen.findByText('MathVerse Championship')).toBeInTheDocument();
  });

  it('shows No Competition Available with a create path when no competition exists', async () => {
    const error = new ApiRequestError({ status: 404, code: 'NOT_FOUND', message: 'Resource not found', kind: 'http' });
    vi.mocked(getAdminMonitoring).mockRejectedValueOnce(error);

    render(
      <MemoryRouter>
        <AdminDashboardPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    expect(screen.queryByText('Dashboard unavailable')).not.toBeInTheDocument();
    expect(screen.queryByText('Resource not found')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Create Competition' })).toHaveAttribute(
      'href',
      '/admin/competitions',
    );
  });

  it('shows no dashboard data message when response is null', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(null as unknown as Awaited<ReturnType<typeof getAdminMonitoring>>);
    render(
      <MemoryRouter>
        <AdminDashboardPage />
      </MemoryRouter>,
    );
    expect(await screen.findByText('No dashboard data')).toBeInTheDocument();
  });

  it('renders monitoring data successfully', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(mockMonitoring);
    render(
      <MemoryRouter>
        <AdminDashboardPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText('MathVerse Championship')).toBeInTheDocument();
    expect(screen.getAllByText('ACTIVE').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText('Mind Maze')).toBeInTheDocument();
    expect(screen.getByText('42')).toBeInTheDocument(); // participating teams
    expect(screen.getByText('128')).toBeInTheDocument(); // submissions
    // pending verification is the third metric card
    const pendingLabel = screen.getByText('Pending verification');
    expect(pendingLabel.parentElement?.querySelector('.admin-dashboard__metric-value')?.textContent).toBe('1');
    expect(screen.getByText('ROUND_CLOSURE')).toBeInTheDocument();
    expect(screen.getByText('HEALTHY')).toBeInTheDocument();
  });
});