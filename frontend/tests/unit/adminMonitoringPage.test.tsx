import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { getAdminMonitoring } from '../../src/api/monitoringApi';
import { getAuditLogs, type AuditLogParams } from '../../src/api/auditLogApi';
import { AdminMonitoringPage } from '../../src/pages/admin/AdminMonitoringPage';
import type {
  AdminMonitoringResponse,
  AuditLogDto,
  AuditLogPageResponse,
} from '../../src/types/api';

vi.mock('../../src/api/monitoringApi', () => ({ getAdminMonitoring: vi.fn() }));
vi.mock('../../src/api/auditLogApi', () => ({ getAuditLogs: vi.fn() }));

const monitoring: AdminMonitoringResponse = {
  competitionId: 'comp-1',
  competitionName: 'MathVerse 2026',
  competitionStatus: 'ACTIVE',
  globalPaused: false,
  currentRound: {
    roundId: 'round-1',
    roundName: 'Round 1',
    roundNumber: 1,
    status: 'ACTIVE',
    deadlineAt: '2026-12-09T23:59:00Z',
    remainingSeconds: 1200,
  },
  participatingTeamCount: 12,
  submissionCount: 40,
  pendingVerificationCount: 1,
  healthIndicators: [{ code: 'ROUND_CLOSURE', status: 'HEALTHY' }],
};

const pausedMonitoring: AdminMonitoringResponse = {
  ...monitoring,
  currentRound: {
    ...monitoring.currentRound!,
    status: 'PAUSED',
    remainingSeconds: 420,
  },
};

const noRoundMonitoring: AdminMonitoringResponse = {
  ...monitoring,
  currentRound: null,
};

const timerZeroMonitoring: AdminMonitoringResponse = {
  ...monitoring,
  currentRound: {
    ...monitoring.currentRound!,
    remainingSeconds: 0,
  },
};

const auditLogAdmin: AuditLogDto = {
  id: 'log-1',
  action: 'ROUND_PAUSED',
  entityType: 'ROUND',
  entityId: 'round-1',
  actorAdminId: 'admin-9',
  actorAdminDisplayName: 'Organizer Admin',
  actorTeamId: null,
  actorTeamLoginId: null,
  details: { reason: 'Platform interruption', score: 250 },
  createdAt: '2026-12-09T09:00:00Z',
};

const auditLogTeam: AuditLogDto = {
  id: 'log-2',
  action: 'SUBMIT_ANSWER',
  entityType: 'SUBMISSION',
  entityId: 'sub-1',
  actorAdminId: null,
  actorAdminDisplayName: null,
  actorTeamId: 'team-3',
  actorTeamLoginId: 'team-login-3',
  details: null,
  createdAt: '2026-12-09T09:05:00Z',
};

const auditLogSystem: AuditLogDto = {
  id: 'log-3',
  action: 'SYSTEM_ALERT',
  entityType: 'SYSTEM',
  entityId: null,
  actorAdminId: null,
  actorAdminDisplayName: null,
  actorTeamId: null,
  actorTeamLoginId: null,
  details: { code: 'DEGRADED' },
  createdAt: '2026-12-09T08:50:00Z',
};

const auditPage: AuditLogPageResponse = {
  content: [auditLogAdmin, auditLogTeam, auditLogSystem],
  page: { number: 0, size: 50, totalElements: 3, totalPages: 1, first: true, last: true, empty: false },
};

function httpError(status: number | null, code: string | null, message: string, kind: ApiRequestError['kind'] = 'http'): ApiRequestError {
  return new ApiRequestError({ status, code, message, kind });
}

function auditParams(index: number): AuditLogParams {
  const calls = vi.mocked(getAuditLogs).mock.calls;
  return calls[index]?.[0] as AuditLogParams;
}

function lastAuditParams(): AuditLogParams {
  return auditParams(vi.mocked(getAuditLogs).mock.calls.length - 1);
}

function parseTimer(text: string): number {
  const [minutes, seconds] = text.split(':').map(Number);
  return minutes * 60 + seconds;
}

async function renderPage() {
  render(
    <MemoryRouter>
      <AdminMonitoringPage />
    </MemoryRouter>,
  );
  await screen.findByText('MathVerse 2026');
  await waitFor(() => expect(getAuditLogs).toHaveBeenCalled());
  await act(async () => {});
}

describe('AdminMonitoringPage', () => {
  beforeEach(() => {
    vi.useRealTimers();
    vi.clearAllMocks();
    vi.mocked(getAdminMonitoring).mockResolvedValue(monitoring);
    vi.mocked(getAuditLogs).mockResolvedValue(auditPage);
  });

  it('loads competition context, current round, participation counts and health indicators', async () => {
    await renderPage();

    expect(screen.getByText('MathVerse 2026')).toBeInTheDocument();
    expect(screen.getAllByText('ACTIVE')).toHaveLength(2);
    expect(screen.getByText('1 round(s) awaiting verification')).toBeInTheDocument();
    expect(screen.getByText('12')).toBeInTheDocument();
    expect(screen.getByText('40')).toBeInTheDocument();
    expect(screen.getByText('Not paused')).toBeInTheDocument();
    expect(screen.getByText('Round 1')).toBeInTheDocument();
    expect(screen.getByText(new Date('2026-12-09T23:59:00Z').toLocaleString())).toBeInTheDocument();
    expect(screen.getByText('ROUND_CLOSURE')).toBeInTheDocument();
    expect(screen.getByText('HEALTHY')).toBeInTheDocument();
    expect(timerCell().textContent).toMatch(/^\d{1,2}:\d{2} — live$/);
  });

  function timerCell(): HTMLElement {
    const label = screen.getByText('Time remaining');
    return label.closest('div')!.querySelector('.admin-mon__timer') as HTMLElement;
  }

  it('ticks the live countdown down each second without calling the server again', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(new Date('2026-12-09T10:10:00Z').getTime());
    try {
      render(
        <MemoryRouter>
          <AdminMonitoringPage />
        </MemoryRouter>,
      );
      await act(async () => {});

      // Clock-based recalculation anchored to deadlineAt + now;
      // initial value is derived from deadlineAt - serverTime offset, so it
      // may differ from the server-provided remainingSeconds snapshot.
      expect(timerCell().textContent).toMatch(/^\d{1,3}:\d{2} — live$/);

      act(() => {
        vi.advanceTimersByTime(1000);
      });
      // After 1 second the remaining value should decrease by 1 second.
      expect(
        parseTimer(timerCell().textContent!.match(/^\d{1,3}:\d{2}/)![0]),
      ).toBe(829 * 60 - 1); // 1 second tick from 829:00 → 828:59 (49739 seconds)
      expect(timerCell().textContent).toContain(' — live');
      expect(getAdminMonitoring).toHaveBeenCalledTimes(1);
    } finally {
      vi.useRealTimers();
    }
  });

  it('shows a paused round with frozen remaining time', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(pausedMonitoring);
    await renderPage();

    expect(screen.getByText('PAUSED')).toBeInTheDocument();
    expect(screen.getByText('7:00 — frozen')).toBeInTheDocument();
    expect(
      screen.getByText(/The round is paused; the remaining time is frozen/),
    ).toBeInTheDocument();
  });

  it('clamps the timer at 0:00 when no time remains', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(timerZeroMonitoring);
    await renderPage();

    expect(screen.getByText('0:00 — live')).toBeInTheDocument();
  });

  it('shows no countdown when there is no active or paused round', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(noRoundMonitoring);
    await renderPage();

    expect(screen.getByText('No active or paused round.')).toBeInTheDocument();
    expect(screen.queryByText(/^\d{1,2}:\d{2}$/)).not.toBeInTheDocument();
  });

  it('shows No Competition Available with a create path when no competition exists', async () => {
    vi.mocked(getAdminMonitoring).mockRejectedValue(httpError(404, 'NOT_FOUND', 'Resource not found'));
    render(
      <MemoryRouter>
        <AdminMonitoringPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    expect(screen.getByText(/Create a new competition to start monitoring/i)).toBeInTheDocument();
    expect(screen.queryByText('Monitoring unavailable')).not.toBeInTheDocument();
    expect(screen.queryByText('Resource not found')).not.toBeInTheDocument();
    const createLink = screen.getByRole('link', { name: 'Create Competition' });
    expect(createLink).toHaveAttribute('href', '/admin/competitions');
  });

  it('loads monitoring after a competition is created', async () => {
    vi.mocked(getAdminMonitoring)
      .mockRejectedValueOnce(httpError(404, 'NOT_FOUND', 'Resource not found'))
      .mockResolvedValueOnce(monitoring);
    render(
      <MemoryRouter>
        <AdminMonitoringPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));

    expect(await screen.findByText('MathVerse 2026')).toBeInTheDocument();
    expect(screen.queryByText('No Competition Available')).not.toBeInTheDocument();
    expect(screen.getAllByText('ACTIVE').length).toBeGreaterThan(0);
  });

  it('surfaces monitoring failures with a retry', async () => {
    vi.mocked(getAdminMonitoring).mockRejectedValue(
      new ApiRequestError({ status: null, code: null, message: 'Network down', kind: 'network' }),
    );
    render(
      <MemoryRouter>
        <AdminMonitoringPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText('Monitoring unavailable')).toBeInTheDocument();
    expect(screen.getByText('Unable to connect to the server. Check your connection and retry.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(getAdminMonitoring).toHaveBeenCalledTimes(2);
  });

  it('shows the session-expired message when monitoring is unauthorized', async () => {
    vi.mocked(getAdminMonitoring).mockRejectedValue(httpError(401, 'AUTHENTICATION_REQUIRED', 'Authentication required'));
    render(
      <MemoryRouter>
        <AdminMonitoringPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText('Monitoring unavailable')).toBeInTheDocument();
    expect(screen.getByText('Your session has expired. Sign in again to continue.')).toBeInTheDocument();
  });

  it('shows the not-permitted message when monitoring is forbidden', async () => {
    vi.mocked(getAdminMonitoring).mockRejectedValue(httpError(403, 'FORBIDDEN', 'Access denied'));
    render(
      <MemoryRouter>
        <AdminMonitoringPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText('Monitoring unavailable')).toBeInTheDocument();
    expect(screen.getByText('You are not permitted to view this admin data.')).toBeInTheDocument();
  });

  it('renders audit records with actor, action, timestamp and event details', async () => {
    await renderPage();

    expect(await screen.findByText(new Date('2026-12-09T09:00:00Z').toLocaleString())).toBeInTheDocument();
    expect(screen.getByText('Organizer Admin')).toBeInTheDocument();
    expect(screen.getByText('(admin)')).toBeInTheDocument();
    expect(screen.getByText('ROUND_PAUSED')).toBeInTheDocument();
    expect(screen.getByText('ROUND')).toBeInTheDocument();
    expect(screen.getByText('round-1')).toBeInTheDocument();
    expect(screen.getByText('reason:')).toBeInTheDocument();
    expect(screen.getByText('Platform interruption')).toBeInTheDocument();
    expect(screen.getByText('score:')).toBeInTheDocument();
    expect(screen.getByText('250')).toBeInTheDocument();
  });

  it('renders team actors, system actors and missing details', async () => {
    await renderPage();

    expect(screen.getByText('team-login-3')).toBeInTheDocument();
    expect(screen.getByText('(team)')).toBeInTheDocument();
    expect(screen.getByText('System')).toBeInTheDocument();
    expect(screen.getByText('(system)')).toBeInTheDocument();
    expect(screen.getByText('SUBMIT_ANSWER')).toBeInTheDocument();
    expect(screen.getAllByText('—')).toHaveLength(2);
  });

  it('stringifies nested event detail values', async () => {
    await renderPage();

    expect(screen.getByText('code:')).toBeInTheDocument();
    expect(screen.getByText('DEGRADED')).toBeInTheDocument();
  });

  it('shows an empty state when there are no audit records', async () => {
    vi.mocked(getAuditLogs).mockResolvedValue({
      ...auditPage,
      content: [],
      page: { ...auditPage.page, totalElements: 0, empty: true },
    });
    await renderPage();

    expect(await screen.findByText('No audit records have been recorded yet.')).toBeInTheDocument();
    expect(screen.queryByText('Organizer Admin')).not.toBeInTheDocument();
  });

  it('applies filters and sends them to the audit endpoint', async () => {
    await renderPage();

    const firstCall = auditParams(0);
    expect(firstCall).toMatchObject({ page: 0, size: 50 });
    expect(firstCall.actorId).toBeUndefined();

    fireEvent.change(screen.getByLabelText('Actor ID'), { target: { value: 'admin-9' } });
    fireEvent.click(screen.getByRole('button', { name: 'Apply filters' }));

    await waitFor(() => {
      const last = lastAuditParams();
      expect(last).toMatchObject({ page: 0, size: 50, actorId: 'admin-9' });
    });
  });

  it('clears filters and re-requests the first page without filters', async () => {
    vi.mocked(getAuditLogs).mockResolvedValueOnce(auditPage);
    await renderPage();

    fireEvent.change(screen.getByLabelText('Actor ID'), { target: { value: 'admin-9' } });
    fireEvent.click(screen.getByRole('button', { name: 'Apply filters' }));
    await waitFor(() => {
      const last = lastAuditParams();
      expect(last.actorId).toBe('admin-9');
    });

    expect(screen.getByRole('button', { name: 'Clear filters' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }));

    await waitFor(() => {
      const last = lastAuditParams();
      expect(last).toMatchObject({ page: 0, size: 50 });
      expect(last.actorId).toBeUndefined();
    });
  });

  it('disables Clear filters when no filters are set', async () => {
    await renderPage();
    expect(screen.getByRole('button', { name: 'Clear filters' })).toBeDisabled();
  });

  it('renders pagination only once; previous/next page requests and page state are correct', async () => {
    const TOTAL_PAGES = 3;
    const TOTAL_ELEMENTS = 120;
    vi.mocked(getAuditLogs).mockImplementation(async (params?: AuditLogParams) => {
      const number = params?.page ?? 0;
      return {
        ...auditPage,
        content: auditPage.content.slice(0, 1),
        page: {
          ...auditPage.page,
          number,
          size: params?.size ?? 50,
          totalElements: TOTAL_ELEMENTS,
          totalPages: TOTAL_PAGES,
          first: number === 0,
          last: number >= TOTAL_PAGES - 1,
          empty: false,
        },
      };
    });
    await renderPage();

    // Exactly one pagination component, one set of controls.
    expect(screen.queryAllByLabelText('Audit log pagination')).toHaveLength(1);
    expect(screen.getAllByText('Page 1 of 3 (120 record(s) total)')).toHaveLength(1);
    expect(screen.getAllByRole('button', { name: 'Previous' })).toHaveLength(1);
    expect(screen.getAllByRole('button', { name: 'Next' })).toHaveLength(1);

    // Page 1: Previous disabled, Next enabled.
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Next' })).toBeEnabled();

    // Next -> page 2.
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('Page 2 of 3 (120 record(s) total)')).toBeInTheDocument();
    expect(lastAuditParams()).toMatchObject({ page: 1, size: 50 });
    expect(screen.getByRole('button', { name: 'Previous' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Next' })).toBeEnabled();

    // Next -> page 3 (last).
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('Page 3 of 3 (120 record(s) total)')).toBeInTheDocument();
    expect(lastAuditParams()).toMatchObject({ page: 2, size: 50 });
    expect(screen.getByRole('button', { name: 'Previous' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();

    // Previous -> page 2.
    fireEvent.click(screen.getByRole('button', { name: 'Previous' }));
    expect(await screen.findByText('Page 2 of 3 (120 record(s) total)')).toBeInTheDocument();
    expect(lastAuditParams()).toMatchObject({ page: 1, size: 50 });
    expect(screen.getByRole('button', { name: 'Previous' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Next' })).toBeEnabled();

    // Previous -> page 1 (first); still exactly one pagination component.
    fireEvent.click(screen.getByRole('button', { name: 'Previous' }));
    expect(await screen.findByText('Page 1 of 3 (120 record(s) total)')).toBeInTheDocument();
    expect(lastAuditParams()).toMatchObject({ page: 0, size: 50 });
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Next' })).toBeEnabled();
    expect(screen.queryAllByLabelText('Audit log pagination')).toHaveLength(1);
    expect(screen.getAllByRole('button', { name: 'Previous' })).toHaveLength(1);
    expect(screen.getAllByRole('button', { name: 'Next' })).toHaveLength(1);
  });

  it('surfaces audit log failures with a retry', async () => {
    vi.mocked(getAuditLogs).mockRejectedValue(
      new ApiRequestError({ status: null, code: null, message: 'Network down', kind: 'network' }),
    );
    await renderPage();

    expect(await screen.findByText('Audit records unavailable')).toBeInTheDocument();
    expect(screen.getByText('Unable to connect to the server. Check your connection and retry.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(getAuditLogs).toHaveBeenCalledTimes(2);
  });

  it('shows the session-expired message when audit logs are unauthorized', async () => {
    vi.mocked(getAuditLogs).mockRejectedValue(httpError(401, 'AUTHENTICATION_REQUIRED', 'Authentication required'));
    await renderPage();

    expect(await screen.findByText('Audit records unavailable')).toBeInTheDocument();
    expect(screen.getByText('Your session has expired. Sign in again to continue.')).toBeInTheDocument();
  });

  it('shows the not-permitted message when audit logs are forbidden', async () => {
    vi.mocked(getAuditLogs).mockRejectedValue(httpError(403, 'FORBIDDEN', 'Access denied'));
    await renderPage();

    expect(await screen.findByText('Audit records unavailable')).toBeInTheDocument();
    expect(screen.getByText('You are not permitted to view this admin data.')).toBeInTheDocument();
  });

  it('refreshes both monitoring and audit logs from the Refresh button', async () => {
    await renderPage();

    expect(getAdminMonitoring).toHaveBeenCalledTimes(1);
    expect(getAuditLogs).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));

    await waitFor(() => expect(getAdminMonitoring).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(getAuditLogs).toHaveBeenCalledTimes(2));
  });
});
