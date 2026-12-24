import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { getAdminMonitoring } from '../../src/api/monitoringApi';
import {
  cancelCompetition,
  createCompetition,
  deleteCompetition,
  endCompetition,
  getAdminRound,
  getCompetitionDeletionImpact,
  listCompetitions,
  listAdminRounds,
  startRound,
  updateCompetitionStatus,
} from '../../src/api/competitionApi';
import { adjustRoundTimer, pauseRound, resumeRound } from '../../src/api/timerApi';
import { AdminCompetitionsPage } from '../../src/pages/admin/AdminCompetitionsPage';
import type { AdminMonitoringResponse, RoundStatusDto } from '../../src/types/api';

vi.mock('../../src/api/monitoringApi', () => ({ getAdminMonitoring: vi.fn() }));
vi.mock('../../src/api/competitionApi', () => ({
  createCompetition: vi.fn(),
  listAdminRounds: vi.fn(),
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
  cancelCompetition: vi.fn(),
}));
vi.mock('../../src/api/timerApi', () => ({
  pauseRound: vi.fn(),
  resumeRound: vi.fn(),
  adjustRoundTimer: vi.fn(),
}));
vi.mock('../../src/api/adminApi', () => ({
  listAdminTeams: vi.fn().mockResolvedValue({ content: [] }),
  previewTeamImport: vi.fn(),
  confirmTeamImport: vi.fn(),
}));
vi.mock('../../src/api/questionApi', () => ({
  QUESTION_IMPORT_ACCEPT: '.xlsx,.csv',
  listAdminQuestions: vi.fn().mockResolvedValue([]),
  previewStandaloneQuestionImport: vi.fn(),
  confirmStandaloneQuestionImport: vi.fn(),
}));

const monitoring: AdminMonitoringResponse = {
  competitionId: 'comp-1',
  competitionName: 'MathVerse 2026',
  competitionStatus: 'ACTIVE',
  globalPaused: false,
  currentRound: { roundId: 'round-1', roundName: 'Round 1', roundNumber: 1, status: 'ACTIVE', deadlineAt: '2026-12-09T10:00:00Z', remainingSeconds: 120 },
  participatingTeamCount: 10,
  submissionCount: 20,
  pendingVerificationCount: 0,
  healthIndicators: [],
};

const completedMonitoring: AdminMonitoringResponse = {
  ...monitoring,
  competitionStatus: 'COMPLETED',
  globalPaused: false,
  currentRound: null,
};

const notStartedMonitoring: AdminMonitoringResponse = {
  ...monitoring,
  competitionStatus: 'NOT_STARTED',
  currentRound: null,
};

const round1: RoundStatusDto = {
  roundId: 'round-1',
  roundName: 'Round 1',
  roundNumber: 1,
  status: 'READY',
  durationSeconds: 900,
  startedAt: null,
  deadlineAt: null,
  pausedAt: null,
  remainingSecondsAtPause: null,
  closedAt: null,
  resultsVerifiedAt: null,
  resultsVerifiedBy: null,
  resultsPublishedAt: null,
  resultsPublishedBy: null,
};

const round2: RoundStatusDto = {
  ...round1,
  roundId: 'round-2',
  roundName: 'Round 2',
  roundNumber: 2,
  status: 'ACTIVE',
  startedAt: '2026-12-09T09:00:00Z',
  deadlineAt: '2026-12-09T09:25:00Z',
};

const round1Started: RoundStatusDto = { ...round1, status: 'ACTIVE', startedAt: '2026-12-09T09:00:00Z', deadlineAt: '2026-12-09T09:30:00Z' };
const round2Paused: RoundStatusDto = { ...round2, status: 'PAUSED', pausedAt: '2026-12-09T09:10:00Z', remainingSecondsAtPause: 900 };

async function renderAndWaitForRounds() {
  render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);
  await screen.findAllByText('MathVerse 2026');
  await waitFor(() => expect(listAdminRounds).toHaveBeenCalledWith('comp-1'));
  await screen.findByText('Round 1');
}

describe('AdminCompetitionsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(getAdminMonitoring).mockResolvedValue(monitoring);
    vi.mocked(listAdminRounds).mockResolvedValue([round1]);
    vi.mocked(getAdminRound).mockResolvedValue(round1);
    vi.mocked(startRound).mockResolvedValue(round1Started);
    vi.mocked(pauseRound).mockResolvedValue(round2Paused);
    vi.mocked(resumeRound).mockResolvedValue(round2);
    vi.mocked(updateCompetitionStatus).mockResolvedValue({ competitionId: 'comp-1', status: 'COMPLETED' });
    vi.mocked(endCompetition).mockResolvedValue({ competitionId: 'comp-1', status: 'COMPLETED' });
    vi.mocked(createCompetition).mockResolvedValue({
      competitionId: 'comp-2',
      name: 'MathVerse Cup 2',
      status: 'NOT_STARTED',
      roundCount: 4,
    });
    vi.mocked(adjustRoundTimer).mockResolvedValue({ roundId: 'round-1', status: 'ADJUSTED', previousDeadlineAt: '2026-12-09T09:30:00Z', newDeadlineAt: '2026-12-09T09:35:00Z', adjustmentSeconds: 300, adjustedAt: '2026-12-09T09:10:00Z' });
  });

  it('shows the minimal Competition Operations heading and current competition listing', async () => {
    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);

    expect(await screen.findByRole('heading', { name: 'Competition Operations' })).toBeInTheDocument();
    expect(screen.queryByText('Competitions & Rounds')).not.toBeInTheDocument();
    expect(screen.queryByText(/Source: admin monitoring API/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Backend enforces valid transitions/)).not.toBeInTheDocument();
    expect((await screen.findAllByText('MathVerse 2026')).length).toBeGreaterThan(0);
    expect(screen.getByText('Current competition')).toBeInTheDocument();

    await waitFor(() => expect(listAdminRounds).toHaveBeenCalledWith('comp-1'));
    expect(await screen.findByText('Round 1')).toBeInTheDocument();
  });

  it('selects a round, loads that round details, and starts it', async () => {
    await renderAndWaitForRounds();

    fireEvent.click(screen.getByRole('button', { name: 'Select' }));
    await waitFor(() => expect(getAdminRound).toHaveBeenCalledWith('round-1'));
    expect(await screen.findByText('Selected round')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Start Round' }));
    await waitFor(() => expect(startRound).toHaveBeenCalledWith('round-1'));
    expect(await screen.findByText('Round started (status: ACTIVE).')).toBeInTheDocument();
  });

  it('loads the details of the round the admin selected', async () => {
    vi.mocked(listAdminRounds).mockResolvedValue([round1, round2]);
    vi.mocked(getAdminRound).mockImplementation(async (roundId) => (roundId === 'round-2' ? round2 : round1));

    await renderAndWaitForRounds();
    const selectButtons = screen.getAllByRole('button', { name: 'Select' });
    fireEvent.click(selectButtons[1]);

    await waitFor(() => expect(getAdminRound).toHaveBeenCalledWith('round-2'));
    expect((await screen.findAllByText('Round 2')).length).toBeGreaterThan(0);
    expect(screen.getByText('900s')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Pause Round' })).toBeEnabled();
  });

  it('pauses the selected active round without Event Lead authorization fields', async () => {
    vi.mocked(listAdminRounds).mockResolvedValue([round1, round2]);
    vi.mocked(getAdminRound).mockResolvedValue(round2);

    await renderAndWaitForRounds();
    fireEvent.click(screen.getAllByRole('button', { name: 'Select' })[1]);
    await waitFor(() => expect(getAdminRound).toHaveBeenCalledWith('round-2'));

    expect(screen.queryByLabelText('Authorized by')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Authorization reference')).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/Pause reason/)).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Pause Round' }));
    await waitFor(() => expect(pauseRound).toHaveBeenCalledWith('round-2'));
    expect(await screen.findByText('Round paused (status: PAUSED).')).toBeInTheDocument();
  });

  it('resumes the selected paused round', async () => {
    const pausedRound: RoundStatusDto = { ...round1, status: 'PAUSED', pausedAt: '2026-12-09T09:10:00Z', remainingSecondsAtPause: 600 };
    vi.mocked(listAdminRounds).mockResolvedValue([pausedRound]);
    vi.mocked(getAdminRound).mockResolvedValue(pausedRound);

    await renderAndWaitForRounds();
    fireEvent.click(screen.getByRole('button', { name: 'Select' }));
    await waitFor(() => expect(getAdminRound).toHaveBeenCalledWith('round-1'));

    fireEvent.click(screen.getByRole('button', { name: 'Resume Round' }));
    await waitFor(() => expect(resumeRound).toHaveBeenCalledWith('round-1'));
    expect(await screen.findByText('Round resumed (status: ACTIVE).')).toBeInTheDocument();
  });

  it('ends the competition after confirmation and preserves no further round control', async () => {
    await renderAndWaitForRounds();

    fireEvent.click(screen.getByRole('button', { name: 'End Competition' }));
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/Teams cannot participate further/)).toBeInTheDocument();

    fireEvent.click(within(dialog).getByRole('button', { name: 'End Competition' }));
    await waitFor(() => expect(endCompetition).toHaveBeenCalledWith('comp-1'));
    expect(await screen.findByText(/Competition completed \(status: COMPLETED\)/)).toBeInTheDocument();
  });

  it('shows the backend reason when completion prerequisites are unmet', async () => {
    vi.mocked(endCompetition).mockRejectedValueOnce(new ApiRequestError({
      status: 409,
      code: 'INVALID_STATE_TRANSITION',
      message: 'Round 4 must be RESULTS_PUBLISHED before the competition can be completed; current status: ACTIVE',
      kind: 'http',
    }));

    await renderAndWaitForRounds();
    fireEvent.click(screen.getByRole('button', { name: 'End Competition' }));
    const dialog = screen.getByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: 'End Competition' }));

    expect(await within(dialog).findByText(/Round 4 must be RESULTS_PUBLISHED/)).toBeInTheDocument();
    expect(endCompetition).toHaveBeenCalledTimes(1);
  });

  it('activates a NOT_STARTED competition', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(notStartedMonitoring);
    vi.mocked(updateCompetitionStatus).mockResolvedValue({ competitionId: 'comp-1', status: 'ACTIVE' });

    await renderAndWaitForRounds();
    fireEvent.click(screen.getByRole('button', { name: 'Start competition' }));

    await waitFor(() => expect(updateCompetitionStatus).toHaveBeenCalledWith('ACTIVE'));
    expect(await screen.findByText('Competition activated (status: ACTIVE).')).toBeInTheDocument();
  });

  it('shows No Competition Available and offers the existing creation workflow when no competition exists', async () => {
    vi.mocked(getAdminMonitoring).mockRejectedValueOnce(new ApiRequestError({
      status: 404,
      code: 'NOT_FOUND',
      message: 'Resource not found',
      kind: 'http',
    }));
    vi.mocked(listCompetitions).mockResolvedValue([]);

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);

    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    expect(screen.queryByText('Competition unavailable')).not.toBeInTheDocument();
    expect(screen.queryByText('Resource not found')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Create new competition' })).toBeInTheDocument();
    expect(screen.getByLabelText('Competition name')).toBeInTheDocument();
    expect(screen.queryByText('Current competition')).not.toBeInTheDocument();
  });

  it('opens flexible new-competition creation after the current competition is completed', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(completedMonitoring);
    vi.mocked(listAdminRounds).mockResolvedValue([]);

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);
    expect(await screen.findByRole('heading', { name: 'Competition Operations' })).toBeInTheDocument();
    await waitFor(() => expect(listAdminRounds).toHaveBeenCalledWith('comp-1'));
    fireEvent.click(await screen.findByRole('button', { name: 'Create New Competition' }));

    const input = await screen.findByLabelText('Competition name');
    fireEvent.change(input, { target: { value: 'MathVerse Cup 2' } });
    expect(screen.getByRole('heading', { name: 'Create new competition' })).toBeInTheDocument();
    expect(screen.getByText(/Nothing from previous competitions is reused/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Activate|Deactivate/i })).not.toBeInTheDocument();
  });

  it('adjusts the selected round timer with an optional reason only', async () => {
    await renderAndWaitForRounds();
    fireEvent.click(screen.getByRole('button', { name: 'Select' }));
    await waitFor(() => expect(getAdminRound).toHaveBeenCalledWith('round-1'));

    fireEvent.change(screen.getByLabelText('Adjustment seconds'), { target: { value: '60' } });
    fireEvent.change(screen.getByLabelText('Reason (optional)'), { target: { value: '  Correcting clock drift  ' } });
    fireEvent.click(screen.getByRole('button', { name: 'Adjust timer' }));

    await waitFor(() => {
      expect(adjustRoundTimer).toHaveBeenCalledWith('round-1', {
        adjustmentSeconds: 60,
        reason: 'Correcting clock drift',
      });
    });
    const payload = vi.mocked(adjustRoundTimer).mock.calls[0][1];
    expect(payload).not.toHaveProperty('authorization');
    expect(await screen.findByText('Timer adjusted (+300s).')).toBeInTheDocument();
  });

  it('surfaces round loading errors', async () => {
    vi.mocked(listAdminRounds).mockRejectedValueOnce(new ApiRequestError({ status: 500, code: 'ERR', message: 'boom', kind: 'http' }));
    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);
    await screen.findAllByText('MathVerse 2026');

    expect(await screen.findByText('boom')).toBeInTheDocument();
  });

  // ---------------------------------------------------------------
  // Regression tests for competition listing, deletion, and auth handling
  // ---------------------------------------------------------------

  it('lists every competition status returned by the competition API', async () => {
    // Mock listCompetitions to return a mix of statuses
    vi.mocked(listCompetitions).mockResolvedValue([
      { competitionId: 'comp-1', name: 'Active Competition', status: 'ACTIVE' as const, globalPaused: false, createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z', historical: false },
      { competitionId: 'comp-2', name: 'Completed Competition', status: 'COMPLETED' as const, globalPaused: false, createdAt: '2025-01-01T00:00:00Z', updatedAt: '2025-01-01T00:00:00Z', historical: true },
      { competitionId: 'comp-3', name: 'Archived Competition', status: 'ARCHIVED' as const, globalPaused: false, createdAt: '2024-01-01T00:00:00Z', updatedAt: '2024-01-01T00:00:00Z', historical: true },
    ]);

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);

    expect(await screen.findByRole('heading', { name: 'All Competitions' })).toBeInTheDocument();
    expect(await screen.findByText('Active Competition')).toBeInTheDocument();
    expect(await screen.findByText('Archived Competition')).toBeInTheDocument();
    expect(await screen.findByText('Completed Competition')).toBeInTheDocument();
  });

  it('clears stale competitions when their load fails', async () => {
    vi.mocked(getAdminMonitoring).mockRejectedValue(new ApiRequestError({
      status: 404,
      code: 'NOT_FOUND',
      message: 'Resource not found',
      kind: 'http',
    }));
    vi.mocked(listCompetitions).mockResolvedValueOnce([
      { competitionId: 'comp-1', name: 'Old Competition', status: 'COMPLETED' as const, globalPaused: false, createdAt: '2025-01-01T00:00:00Z', updatedAt: '2025-01-01T00:00:00Z', historical: true },
    ]);
    vi.mocked(listCompetitions).mockRejectedValueOnce(new ApiRequestError({ status: 401, code: 'UNAUTHORIZED', message: 'Unauthorized', kind: 'http' }));

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);

    // With 404 from monitoring, no competition is available
    expect(await screen.findByText('Competition no longer exists')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
    // Competitions are cleared on failed load
    expect(screen.queryByText('Old Competition')).not.toBeInTheDocument();
  });

  it('clears stale competition rows when the backend successfully returns an empty list', async () => {
    vi.mocked(listCompetitions)
      .mockResolvedValueOnce([
        { competitionId: 'comp-1', name: 'Old Competition', status: 'COMPLETED' as const, globalPaused: false, createdAt: '2025-01-01T00:00:00Z', updatedAt: '2025-01-01T00:00:00Z', historical: true },
      ])
      .mockResolvedValueOnce([]);

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);
    // Wait for initial monitoring to load
    await screen.findByText('MathVerse 2026');
    expect(await screen.findByText('Old Competition')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));

    await screen.findByText('No competitions found.');
    expect(screen.queryByText('Old Competition')).not.toBeInTheDocument();
  });

  it('deletion impact is retrieved successfully for an archived competition', async () => {
    vi.mocked(listCompetitions).mockResolvedValue([
      { competitionId: 'comp-1', name: 'Old Competition', status: 'ARCHIVED' as const, globalPaused: false, createdAt: '2025-01-01T00:00:00Z', updatedAt: '2025-01-01T00:00:00Z', historical: true },
    ]);
    vi.mocked(getCompetitionDeletionImpact).mockResolvedValue({
      competitionId: 'comp-1',
      name: 'Old Competition',
      status: 'ARCHIVED',
      rounds: 4,
      teams: 2,
      assignedQuestions: 36,
      submissions: 10,
      scoreEvents: 5,
      roundScores: 8,
      qualifications: 3,
      roundParticipation: 15,
      superOverTieBreaks: 0,
      superOverQuestions: 0,
      superOverParticipants: 0,
      auditLogsReferencingCompetition: 1,
      sharedTeamsPreserved: true,
      sharedQuestionsPreserved: true,
      auditHistoryPreserved: true,
      permanent: false,
      blockers: [],
    });

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);

    fireEvent.click((await screen.findAllByRole('button', { name: 'Delete' }))[0]);
    expect(await screen.findByText('Rounds: 4')).toBeInTheDocument();
    expect(await screen.findByText('Competition memberships (teams remain): 2')).toBeInTheDocument();
  });

  it('deletes only the confirmed competition and refreshes the full list', async () => {
    const victim = { competitionId: 'victim-id', name: 'Victim Cup', status: 'COMPLETED' as const, globalPaused: false, createdAt: '2025-01-01T00:00:00Z', updatedAt: '2025-01-01T00:00:00Z', historical: true };
    const keep = { competitionId: 'keep-id', name: 'Keep Cup', status: 'COMPLETED' as const, globalPaused: false, createdAt: '2024-01-01T00:00:00Z', updatedAt: '2024-01-01T00:00:00Z', historical: true };
    let deleted = false;
    vi.mocked(listCompetitions).mockImplementation(async () => deleted ? [keep] : [victim, keep]);
    vi.mocked(getCompetitionDeletionImpact).mockResolvedValue({
      competitionId: victim.competitionId,
      name: victim.name,
      status: victim.status,
      rounds: 4,
      teams: 0,
      assignedQuestions: 0,
      submissions: 0,
      scoreEvents: 0,
      roundScores: 0,
      qualifications: 0,
      roundParticipation: 0,
      superOverTieBreaks: 0,
      superOverQuestions: 0,
      superOverParticipants: 0,
      auditLogsReferencingCompetition: 0,
      sharedTeamsPreserved: true,
      sharedQuestionsPreserved: true,
      auditHistoryPreserved: true,
      permanent: true,
      blockers: [],
    });
    vi.mocked(deleteCompetition).mockImplementation(async () => {
      deleted = true;
    });

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);
    // Wait for initial load
    await screen.findByText('MathVerse 2026');
    const victimRow = await screen.findByRole('row', { name: /Victim Cup/ });
    fireEvent.click(within(victimRow).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText('Rounds: 4')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText(/Type the exact competition name/), {
      target: { value: victim.name },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Permanently delete' }));

    expect(deleteCompetition).toHaveBeenCalledWith(victim.competitionId, victim.name);
    await screen.findByText(keep.name);
    expect(screen.queryByText(victim.name)).not.toBeInTheDocument();
  });

  it('blocks deletion when the impact endpoint fails with 404', async () => {
    vi.mocked(listCompetitions).mockResolvedValue([
      { competitionId: 'comp-1', name: 'Old Competition', status: 'COMPLETED' as const, globalPaused: false, createdAt: '2025-01-01T00:00:00Z', updatedAt: '2025-01-01T00:00:00Z', historical: true },
    ]);
    vi.mocked(getCompetitionDeletionImpact).mockRejectedValue(new ApiRequestError({
      status: 404,
      code: 'NOT_FOUND',
      message: 'Deletion impact endpoint not found',
      kind: 'http',
    }));

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);
    const row = await screen.findByRole('row', { name: /Old Competition/ });
    fireEvent.click(within(row).getByRole('button', { name: 'Delete' }));

    // On 404 from deletion impact, stale delete target is reset and modal closes
    expect(await screen.findByText('Deletion impact endpoint not found')).toBeInTheDocument();
    // Delete target reset, modal closed - no permanently delete button
    expect(screen.queryByRole('button', { name: 'Permanently delete' })).not.toBeInTheDocument();
    expect(deleteCompetition).not.toHaveBeenCalled();
  });

  it('shows appropriate blocked messages when deletion has blockers', async () => {
    vi.mocked(listCompetitions).mockResolvedValue([
      { competitionId: 'comp-1', name: 'Active Competition', status: 'ACTIVE' as const, globalPaused: false, createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z', historical: false },
    ]);
    vi.mocked(getCompetitionDeletionImpact).mockResolvedValue({
      competitionId: 'comp-1',
      name: 'Active Competition',
      status: 'ACTIVE',
      rounds: 1,
      teams: 0,
      assignedQuestions: 0,
      submissions: 0,
      scoreEvents: 0,
      roundScores: 0,
      qualifications: 0,
      roundParticipation: 0,
      superOverTieBreaks: 0,
      superOverQuestions: 0,
      superOverParticipants: 0,
      auditLogsReferencingCompetition: 0,
      sharedTeamsPreserved: true,
      sharedQuestionsPreserved: true,
      auditHistoryPreserved: true,
      permanent: false,
      blockers: ['competition is ACTIVE; end it first'],
    });

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);

    // The competition should be visible as ACTIVE
    expect(await screen.findByText('Active Competition')).toBeInTheDocument();

    fireEvent.click((await screen.findAllByRole('button', { name: 'Delete' }))[0]);
    expect(await screen.findByText('Deletion blocked')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Permanently delete' })).toBeDisabled();
  });

  it('creating a new competition does not hide previous competitions', async () => {
    // Current competition is COMPLETED, allowing new competition creation
    vi.mocked(getAdminMonitoring).mockResolvedValue(completedMonitoring);
    vi.mocked(listCompetitions).mockResolvedValue([
      { competitionId: 'comp-1', name: 'Previous Competition', status: 'COMPLETED' as const, globalPaused: false, createdAt: '2025-01-01T00:00:00Z', updatedAt: '2025-01-01T00:00:00Z', historical: true },
      { competitionId: 'comp-2', name: 'New Competition', status: 'NOT_STARTED' as const, globalPaused: false, createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z', historical: false },
    ]);

    render(<MemoryRouter><AdminCompetitionsPage /></MemoryRouter>);

    // Both the previous and new competitions should be visible
    expect(await screen.findByText('Previous Competition')).toBeInTheDocument();
    expect(await screen.findByText('New Competition')).toBeInTheDocument();

    expect(await screen.findByRole('heading', { name: 'All Competitions' })).toBeInTheDocument();
  });

  it('cancels a NOT_STARTED competition after strong confirmation', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(notStartedMonitoring);
    vi.mocked(cancelCompetition).mockResolvedValue({ competitionId: 'comp-1', status: 'CANCELLED' });

    await renderAndWaitForRounds();
    fireEvent.click(screen.getByRole('button', { name: 'Cancel Competition' }));

    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/cannot be resumed/)).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/Type the exact competition name/), {
      target: { value: 'MathVerse 2026' },
    });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel Competition' }));

    await waitFor(() => expect(cancelCompetition).toHaveBeenCalledWith('comp-1'));
    expect(await screen.findByText(/Competition cancelled \(status: CANCELLED\)/)).toBeInTheDocument();
  });

  it('does not offer cancellation while the competition is running', async () => {
    await renderAndWaitForRounds();
    expect(screen.queryByRole('button', { name: 'Cancel Competition' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'End Competition' })).toBeInTheDocument();
  });

  it('offers cancellation when the competition is paused', async () => {
    const pausedMonitoring = { ...monitoring, globalPaused: true };
    vi.mocked(getAdminMonitoring).mockResolvedValue(pausedMonitoring);
    vi.mocked(cancelCompetition).mockResolvedValue({ competitionId: 'comp-1', status: 'CANCELLED' });

    await renderAndWaitForRounds();
    expect(screen.getByRole('button', { name: 'Cancel Competition' })).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Cancel Competition' }));
    const dialog = screen.getByRole('dialog');
    fireEvent.change(screen.getByLabelText(/Type the exact competition name/), {
      target: { value: 'MathVerse 2026' },
    });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel Competition' }));

    await waitFor(() => expect(cancelCompetition).toHaveBeenCalledWith('comp-1'));
  });
});
