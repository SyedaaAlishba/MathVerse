import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { getAdminMonitoring } from '../../src/api/monitoringApi';
import {
  listAdminRounds,
  listCompetitions,
} from '../../src/api/competitionApi';
import { AdminCompetitionsPage } from '../../src/pages/admin/AdminCompetitionsPage';
import type { AdminMonitoringResponse } from '../../src/types/api';

vi.mock('../../src/api/monitoringApi', () => ({ getAdminMonitoring: vi.fn() }));

vi.mock('../../src/api/competitionApi', () => ({
  createCompetition: vi.fn(),
  listAdminRounds: vi.fn().mockResolvedValue([]),
  getAdminRound: vi.fn(),
  startRound: vi.fn(),
  updateCompetitionStatus: vi.fn(),
  listCompetitions: vi.fn().mockResolvedValue([]),
  listHistoricalCompetitions: vi.fn().mockResolvedValue([]),
  getCompetitionDetails: vi.fn(),
  endCompetition: vi.fn(),
  archiveCompetition: vi.fn(),
  getCompetitionDeletionImpact: vi.fn(),
  deleteCompetition: vi.fn(),
}));

vi.mock('../../src/api/timerApi', () => ({
  pauseRound: vi.fn(),
  resumeRound: vi.fn(),
  adjustRoundTimer: vi.fn(),
}));

vi.mock('../../src/components/admin/CompetitionCreationWizard', () => ({
  CompetitionCreationWizard: ({ onCreated }: { onCreated: (name: string, roundCount: number) => void }) => (
    <button type="button" onClick={() => onCreated('Created Cup', 4)}>
      Complete creation
    </button>
  ),
}));

const createdMonitoring: AdminMonitoringResponse = {
  competitionId: 'created-competition',
  competitionName: 'Created Cup',
  competitionStatus: 'NOT_STARTED',
  globalPaused: false,
  currentRound: null,
  participatingTeamCount: 1,
  submissionCount: 0,
  pendingVerificationCount: 0,
  healthIndicators: [{ code: 'ROUND_CLOSURE', status: 'HEALTHY' }],
};

describe('Admin no-competition creation flow', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(listAdminRounds).mockResolvedValue([]);
    vi.mocked(listCompetitions).mockResolvedValue([]);
  });

  it('recovers from No Competition Available through creation and reloads competition data', async () => {
    vi.mocked(getAdminMonitoring)
      .mockRejectedValueOnce(new ApiRequestError({ status: 404, code: 'NOT_FOUND', message: 'Resource not found', kind: 'http' }))
      .mockResolvedValue(createdMonitoring);

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);

    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    expect(screen.queryByText('Competition unavailable')).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Complete creation' }));

    expect(await screen.findByText('Competition "Created Cup" created with 4 rounds.')).toBeInTheDocument();
    expect(await screen.findByText('Created Cup')).toBeInTheDocument();
    await waitFor(() => expect(listAdminRounds).toHaveBeenCalledWith('created-competition'));
    await waitFor(() => expect(listCompetitions).toHaveBeenCalled());
    expect(screen.queryByText('No Competition Available')).not.toBeInTheDocument();
    expect(screen.queryByText('Resource not found')).not.toBeInTheDocument();
  });
});
