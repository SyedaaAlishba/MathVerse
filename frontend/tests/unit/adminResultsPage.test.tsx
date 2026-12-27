// @vitest-environment jsdom
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { listCompetitions, listHistoricalCompetitions } from '../../src/api/competitionApi';
import {
  getAdminCompetitionResults,
  getAdminRoundResults,
  getAdminTeamRoundDetail,
} from '../../src/api/resultsApi';
import { AdminResultsPage } from '../../src/pages/admin/AdminResultsPage';
import type {
  AdminCompetitionResultsView,
  AdminRoundResultsView,
  AdminTeamRoundDetailView,
  AdminTeamRoundQuestionResult,
  CompetitionSummaryView,
} from '../../src/types/api';

vi.mock('../../src/api/competitionApi', () => ({
  listCompetitions: vi.fn(),
  listHistoricalCompetitions: vi.fn(),
}));
vi.mock('../../src/api/resultsApi', () => ({
  getAdminCompetitionResults: vi.fn(),
  getAdminRoundResults: vi.fn(),
  getAdminTeamRoundDetail: vi.fn(),
}));

const activeCompetition: CompetitionSummaryView = {
  competitionId: 'comp-1',
  name: 'MathVerse 2026',
  status: 'ACTIVE',
  globalPaused: false,
  createdAt: '2026-12-01T09:00:00Z',
  updatedAt: '2026-12-09T09:00:00Z',
  historical: false,
};

const historicalCompetition: CompetitionSummaryView = {
  competitionId: 'comp-hist',
  name: 'MathVerse 2025',
  status: 'COMPLETED',
  globalPaused: false,
  createdAt: '2025-12-01T09:00:00Z',
  updatedAt: '2025-12-10T09:00:00Z',
  historical: true,
};

const overview: AdminCompetitionResultsView = {
  competitionId: 'comp-1',
  competitionName: 'MathVerse 2026',
  status: 'ACTIVE',
  globalPaused: false,
  rounds: [
    {
      roundId: 'round-1',
      roundNumber: 1,
      roundName: 'Mind Maze',
      status: 'RESULTS_PUBLISHED',
      closedAt: '2026-12-09T09:30:00Z',
      resultsVerifiedAt: '2026-12-09T10:00:00Z',
      resultsPublishedAt: '2026-12-09T10:05:00Z',
      questionsUnlocked: true,
    },
    {
      roundId: 'round-2',
      roundNumber: 2,
      roundName: 'Algebra Arena',
      status: 'ACTIVE',
      closedAt: null,
      resultsVerifiedAt: null,
      resultsPublishedAt: null,
      questionsUnlocked: false,
    },
  ],
  standings: [
    {
      teamId: 'team-1',
      teamName: 'Team Alpha',
      cumulativePoints: 2430,
      overallRank: 1,
      qualificationStatus: 'QUALIFIED',
      qualificationThreshold: 2430,
    },
    {
      teamId: 'team-2',
      teamName: 'Team Bravo',
      cumulativePoints: 1620,
      overallRank: 2,
      qualificationStatus: 'ELIMINATED',
      qualificationThreshold: 2430,
    },
  ],
  superOver: [
    {
      tieBreakId: 'tie-break-1',
      status: 'COMPLETED',
      winnerTeamId: 'team-1',
      winnerTeamName: 'Team Alpha',
      participantCount: 2,
      questionCount: 5,
      startedAt: '2026-12-09T11:00:00Z',
      deadlineAt: '2026-12-09T11:05:00Z',
      closedAt: '2026-12-09T11:05:00Z',
      resolutionNote: 'Counted correctly answered questions',
    },
  ],
};

const round1Results: AdminRoundResultsView = {
  competitionId: 'comp-1',
  roundId: 'round-1',
  roundNumber: 1,
  roundName: 'Mind Maze',
  status: 'RESULTS_PUBLISHED',
  closedAt: '2026-12-09T09:30:00Z',
  resultsVerifiedAt: '2026-12-09T10:00:00Z',
  resultsPublishedAt: '2026-12-09T10:05:00Z',
  questionsUnlocked: true,
  teams: [
    {
      teamId: 'team-1',
      teamName: 'Team Alpha',
      roundPoints: 300,
      correctAnswers: 3,
      submittedAnswers: 4,
      roundRank: 1,
      cumulativePoints: 2430,
      overallRank: 1,
      qualificationStatus: 'QUALIFIED',
      qualificationThreshold: 2430,
    },
    {
      teamId: 'team-2',
      teamName: 'Team Bravo',
      roundPoints: 150,
      correctAnswers: 2,
      submittedAnswers: 3,
      roundRank: 2,
      cumulativePoints: 1620,
      overallRank: 2,
      qualificationStatus: 'ELIMINATED',
      qualificationThreshold: 2430,
    },
    {
      teamId: 'team-3',
      teamName: 'Team Charlie',
      roundPoints: 150,
      correctAnswers: 2,
      submittedAnswers: 2,
      roundRank: 2,
      cumulativePoints: null,
      overallRank: null,
      qualificationStatus: 'NOT_APPLICABLE',
      qualificationThreshold: null,
    },
  ],
};

const round2Results: AdminRoundResultsView = {
  ...round1Results,
  roundId: 'round-2',
  roundNumber: 2,
  roundName: 'Algebra Arena',
  status: 'ACTIVE',
  closedAt: null,
  resultsVerifiedAt: null,
  resultsPublishedAt: null,
  questionsUnlocked: false,
  teams: [
    {
      teamId: 'team-1',
      teamName: 'Team Alpha',
      roundPoints: 100,
      correctAnswers: 1,
      submittedAnswers: 1,
      roundRank: 1,
      cumulativePoints: 2430,
      overallRank: 1,
      qualificationStatus: 'QUALIFIED',
      qualificationThreshold: 2430,
    },
  ],
};

const historyOverview: AdminCompetitionResultsView = {
  competitionId: 'comp-hist',
  competitionName: 'MathVerse 2025',
  status: 'COMPLETED',
  globalPaused: false,
  rounds: [
    {
      roundId: 'history-round-1',
      roundNumber: 1,
      roundName: 'Historical Mind Maze',
      status: 'RESULTS_PUBLISHED',
      closedAt: '2025-12-09T09:30:00Z',
      resultsVerifiedAt: '2025-12-09T10:00:00Z',
      resultsPublishedAt: '2025-12-09T10:05:00Z',
      questionsUnlocked: true,
    },
  ],
  standings: [
    {
      teamId: 'history-team-1',
      teamName: 'History Champions',
      cumulativePoints: 4000,
      overallRank: 1,
      qualificationStatus: 'QUALIFIED',
      qualificationThreshold: 3000,
    },
  ],
  superOver: [],
};

const historyRoundResults: AdminRoundResultsView = {
  competitionId: 'comp-hist',
  roundId: 'history-round-1',
  roundNumber: 1,
  roundName: 'Historical Mind Maze',
  status: 'RESULTS_PUBLISHED',
  closedAt: '2025-12-09T09:30:00Z',
  resultsVerifiedAt: '2025-12-09T10:00:00Z',
  resultsPublishedAt: '2025-12-09T10:05:00Z',
  questionsUnlocked: true,
  teams: [
    {
      teamId: 'history-team-1',
      teamName: 'History Champions',
      roundPoints: 1000,
      correctAnswers: 9,
      submittedAnswers: 9,
      roundRank: 1,
      cumulativePoints: 4000,
      overallRank: 1,
      qualificationStatus: 'QUALIFIED',
      qualificationThreshold: 3000,
    },
  ],
};

function option(label: string, text: string) {
  return {
    optionId: `option-${label}`,
    optionLabel: label,
    optionText: text,
    contentFormat: 'PLAIN_TEXT',
    mediaUrl: null,
    mediaAltText: null,
  };
}

const detailBase = new Date('2026-12-09T09:00:00Z').getTime();

function buildQuestions(): AdminTeamRoundQuestionResult[] {
  const difficulties = ['EASY', 'EASY', 'MEDIUM', 'MEDIUM', 'HARD', 'HARD', 'EASY', 'MEDIUM', 'HARD'];
  const points = [100, 100, 150, 150, 200, 200, 100, 150, 200];
  return Array.from({ length: 9 }, (_, index) => {
    const correct = option(index % 2 === 0 ? 'A' : 'B', index % 2 === 0 ? 'Option A' : 'Option B');
    const selected = index === 0
      ? option('A', 'Option A')
      : index === 1
        ? option('A', 'Option A')
        : null;
    const status = index === 0 ? 'CORRECT' : index === 1 ? 'INCORRECT' : 'UNANSWERED';
    return {
      questionId: `question-${index + 1}`,
      questionText: `Question ${index + 1}`,
      difficulty: difficulties[index],
      contentFormat: 'PLAIN_TEXT',
      mediaUrl: null,
      mediaAltText: null,
      points: points[index],
      selectedOption: selected,
      correctOption: correct,
      status,
      pointsEarned: index === 0 ? 100 : 0,
      submittedAt: index === 0
        ? new Date(detailBase + 60_000).toISOString()
        : index === 1
          ? new Date(detailBase + 120_000).toISOString()
          : null,
    };
  });
}

const teamDetail: AdminTeamRoundDetailView = {
  competitionId: 'comp-1',
  roundId: 'round-1',
  roundNumber: 1,
  roundName: 'Mind Maze',
  roundStatus: 'RESULTS_PUBLISHED',
  teamId: 'team-1',
  teamName: 'Team Alpha',
  roundPoints: 300,
  correctAnswers: 3,
  submittedAnswers: 4,
  roundRank: 1,
  questions: buildQuestions(),
};

function httpError(status: number, code: string, message: string): ApiRequestError {
  return new ApiRequestError({ status, code, message, kind: 'http' });
}

async function renderPage() {
  render(<MemoryRouter><AdminResultsPage /></MemoryRouter>);
}

async function renderLoaded() {
  await renderPage();
  // Wait for each stage of the sequential async loading chain:
  // competitions → overview → round results → table.
  await screen.findByLabelText('Competition');
  await screen.findByRole('heading', { name: 'MathVerse 2026' });
  await screen.findByRole('table', { name: 'Round team results' });
}

beforeEach(() => {
  vi.mocked(listCompetitions).mockResolvedValue([activeCompetition]);
  vi.mocked(listHistoricalCompetitions).mockResolvedValue([historicalCompetition]);
  vi.mocked(getAdminCompetitionResults).mockImplementation(async (competitionId) =>
    competitionId === 'comp-hist' ? historyOverview : overview);
  vi.mocked(getAdminRoundResults).mockImplementation(async (_competitionId, roundId) => {
    if (roundId === 'history-round-1') return historyRoundResults;
    if (roundId === 'round-2') return round2Results;
    return round1Results;
  });
  vi.mocked(getAdminTeamRoundDetail).mockResolvedValue(teamDetail);
});

describe('AdminResultsPage', () => {
  it('loads active and historical competitions, overview and first round results', async () => {
    await renderLoaded();

    expect(listCompetitions).toHaveBeenCalledTimes(1);
    expect(listHistoricalCompetitions).toHaveBeenCalledTimes(1);
    expect(screen.getByLabelText('Competition')).toHaveValue('comp-1');
    expect(screen.getByRole('option', { name: /MathVerse 2026 — ACTIVE/ })).toBeInTheDocument();
    expect(screen.getByRole('option', { name: /MathVerse 2025 — COMPLETED \(Historical\)/ })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'MathVerse 2026' })).toBeInTheDocument();
    expect(getAdminCompetitionResults).toHaveBeenCalledWith('comp-1');
    await waitFor(() => expect(getAdminRoundResults).toHaveBeenCalledWith('comp-1', 'round-1'));
    expect(getAdminTeamRoundDetail).not.toHaveBeenCalled();
  });

  it('renders round-wise team scores, correct/submitted counts, ranks and cumulative standing', async () => {
    await renderLoaded();
    const table = screen.getByRole('table', { name: 'Round team results' });
    const alphaRow = within(table).getByText('Team Alpha').closest('tr') as HTMLElement;
    expect(within(alphaRow).getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
      '1',
      'Team Alpha',
      '300',
      '3',
      '4',
      '2430',
      '1',
      'QUALIFIEDThreshold: 2430',
    ]);

    const charlieRow = within(table).getByText('Team Charlie').closest('tr') as HTMLElement;
    expect(within(charlieRow).getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
      '2',
      'Team Charlie',
      '150',
      '2',
      '2',
      '—',
      '—',
      'NOT_APPLICABLE',
    ]);
    // Equal round points (Bravo and Charlie) share rank 2.
    const bravoRow = within(table).getByText('Team Bravo').closest('tr') as HTMLElement;
    expect(within(bravoRow).getAllByRole('cell')[0]).toHaveTextContent('2');
  });

  it('shows cumulative standings and Super Over results in separate sections', async () => {
    await renderLoaded();
    const standings = screen.getByRole('table', { name: 'Cumulative standings' });
    const alphaStanding = within(standings).getByText('Team Alpha').closest('tr') as HTMLElement;
    expect(within(alphaStanding).getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
      '1', 'Team Alpha', '2430', 'QUALIFIED', '2430',
    ]);

    expect(screen.getByRole('heading', { name: 'Super Over results' })).toBeInTheDocument();
    expect(screen.getByText(/never mixed into round scores or cumulative standings/i)).toBeInTheDocument();
    const superOver = screen.getByRole('table', { name: 'Super Over results' });
    const superOverRow = within(superOver).getByText('tie-break-1').closest('tr') as HTMLElement;
    expect(within(superOverRow).getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
      'tie-break-1',
      'COMPLETED',
      'Team Alpha',
      '2',
      '5',
      new Date('2026-12-09T11:05:00Z').toLocaleString(),
      'Counted correctly answered questions',
    ]);
  });

  it('switches to a historical competition and loads its scoped overview and round results', async () => {
    await renderLoaded();
    fireEvent.change(screen.getByLabelText('Competition'), { target: { value: 'comp-hist' } });

    expect(await screen.findByRole('heading', { name: 'MathVerse 2025' })).toBeInTheDocument();
    expect(getAdminCompetitionResults).toHaveBeenCalledWith('comp-hist');
    await waitFor(() =>
      expect(getAdminRoundResults).toHaveBeenCalledWith('comp-hist', 'history-round-1'));
    expect((await screen.findAllByText('History Champions')).length).toBeGreaterThan(0);
    expect(screen.getByRole('option', { name: /Historical Mind Maze/ })).toBeInTheDocument();
    expect(screen.getByText('No Super Over has been recorded for this competition.')).toBeInTheDocument();
  });

  it('also shows historical competitions returned only by the historical endpoint', async () => {
    vi.mocked(listCompetitions).mockResolvedValue([]);
    vi.mocked(listHistoricalCompetitions).mockResolvedValue([historicalCompetition]);
    await renderPage();

    expect(await screen.findByRole('heading', { name: 'MathVerse 2025' })).toBeInTheDocument();
    expect(screen.getByRole('option', { name: /MathVerse 2025 — COMPLETED \(Historical\)/ })).toBeInTheDocument();
  });

  it('locks question-wise breakdown for an open round and never requests team detail', async () => {
    await renderLoaded();
    fireEvent.change(screen.getByLabelText('Round'), { target: { value: 'round-2' } });

    await waitFor(() => expect(getAdminRoundResults).toHaveBeenCalledWith('comp-1', 'round-2'));
    expect(await screen.findByText('Question-wise breakdown locked')).toBeInTheDocument();
    expect(screen.getByText(/unavailable until the round is closed/i)).toBeInTheDocument();
    const alphaButton = screen.getByRole('button', { name: 'Team Alpha' });
    expect(alphaButton).toBeDisabled();
    fireEvent.click(alphaButton);
    expect(getAdminTeamRoundDetail).not.toHaveBeenCalled();
    expect(screen.getByText('Question-wise breakdown is locked for this round.')).toBeInTheDocument();
  });

  it('loads and renders all 9 questions when a closed-round team is clicked', async () => {
    await renderLoaded();
    fireEvent.click(screen.getByRole('button', { name: 'Team Alpha' }));

    await waitFor(() =>
      expect(getAdminTeamRoundDetail).toHaveBeenCalledWith('comp-1', 'round-1', 'team-1'));
    const table = await screen.findByRole('table', { name: 'Team Alpha question breakdown' });
    const rows = within(table).getAllByRole('row');
    expect(rows).toHaveLength(10);

    const firstRowCells = within(rows[1]).getAllByRole('cell');
    expect(firstRowCells[0]).toHaveTextContent('1');
    expect(firstRowCells[1]).toHaveTextContent('Question 1');
    expect(firstRowCells[1]).toHaveTextContent('Points: 100');
    expect(firstRowCells[2]).toHaveTextContent('EASY');
    expect(firstRowCells[3]).toHaveTextContent('A. Option A');
    expect(firstRowCells[4]).toHaveTextContent('A. Option A');
    expect(firstRowCells[5]).toHaveTextContent('CORRECT');
    expect(firstRowCells[6]).toHaveTextContent('100');
    expect(firstRowCells[7]).toHaveTextContent(new Date(detailBase + 60_000).toLocaleString());

    const secondRowCells = within(rows[2]).getAllByRole('cell');
    expect(secondRowCells[1]).toHaveTextContent('Question 2');
    expect(secondRowCells[3]).toHaveTextContent('A. Option A');
    expect(secondRowCells[4]).toHaveTextContent('B. Option B');
    expect(secondRowCells[5]).toHaveTextContent('INCORRECT');
    expect(secondRowCells[6]).toHaveTextContent('0');
    expect(secondRowCells[7]).toHaveTextContent(new Date(detailBase + 120_000).toLocaleString());

    const unansweredCells = within(rows[3]).getAllByRole('cell');
    expect(unansweredCells[3]).toHaveTextContent('—');
    expect(unansweredCells[4]).toHaveTextContent('A. Option A');
    expect(unansweredCells[5]).toHaveTextContent('UNANSWERED');
    expect(unansweredCells[7]).toHaveTextContent('—');

    expect(within(table).getByText('Question 9')).toBeInTheDocument();
    expect(within(table).getByText('Question 9').closest('tr')?.textContent).toContain('HARD');
  });

  it('surfaces a backend 409 lock rejection from the team breakdown endpoint', async () => {
    vi.mocked(getAdminTeamRoundDetail).mockRejectedValueOnce(httpError(
      409,
      'INVALID_STATE_TRANSITION',
      'The requested state transition is not allowed',
    ));
    await renderLoaded();
    fireEvent.click(screen.getByRole('button', { name: 'Team Alpha' }));

    expect(await screen.findByText('Team breakdown unavailable')).toBeInTheDocument();
    expect(screen.getByText(
      'INVALID_STATE_TRANSITION: The requested state transition is not allowed',
    )).toBeInTheDocument();
    expect(screen.queryByRole('table', { name: 'Team Alpha question breakdown' })).not.toBeInTheDocument();
  });

  it('shows the empty state when no competitions exist', async () => {
    vi.mocked(listCompetitions).mockResolvedValue([]);
    vi.mocked(listHistoricalCompetitions).mockResolvedValue([]);
    await renderPage();
    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Create Competition' })).toHaveAttribute('href', '/admin/competitions');
    expect(getAdminCompetitionResults).not.toHaveBeenCalled();
  });

  it('surfaces competition list failures with retry', async () => {
    vi.mocked(listCompetitions).mockRejectedValueOnce(httpError(500, 'INTERNAL_ERROR', 'competition boom'));
    vi.mocked(listHistoricalCompetitions).mockRejectedValueOnce(httpError(500, 'INTERNAL_ERROR', 'competition boom'));
    await renderPage();
    expect(await screen.findByText('Competitions unavailable')).toBeInTheDocument();
    expect(screen.getByText('competition boom')).toBeInTheDocument();

    vi.mocked(listCompetitions).mockResolvedValueOnce([activeCompetition]);
    vi.mocked(listHistoricalCompetitions).mockResolvedValueOnce([historicalCompetition]);
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('heading', { name: 'MathVerse 2026' })).toBeInTheDocument();
  });

  it('surfaces overview failures with retry', async () => {
    vi.mocked(getAdminCompetitionResults).mockRejectedValueOnce(httpError(500, 'INTERNAL_ERROR', 'overview boom'));
    await renderPage();
    expect(await screen.findByText('Competition results unavailable')).toBeInTheDocument();
    expect(screen.getByText('overview boom')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('heading', { name: 'MathVerse 2026' })).toBeInTheDocument();
  });

  it('surfaces round result failures with retry', async () => {
    vi.mocked(getAdminRoundResults).mockRejectedValueOnce(httpError(500, 'INTERNAL_ERROR', 'round boom'));
    await renderPage();
    expect(await screen.findByText('Round results unavailable')).toBeInTheDocument();
    expect(screen.getByText('round boom')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('table', { name: 'Round team results' })).toBeInTheDocument();
  });

  it('shows an empty rounds message when the competition has no rounds', async () => {
    vi.mocked(getAdminCompetitionResults).mockResolvedValueOnce({ ...overview, rounds: [] });
    await renderPage();
    expect(await screen.findByText('No rounds have been scheduled for this competition.')).toBeInTheDocument();
    expect(getAdminRoundResults).not.toHaveBeenCalled();
  });

  it('refreshes competitions, overview and the selected round from the page refresh button', async () => {
    await renderLoaded();
    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
    await waitFor(() => expect(listCompetitions).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(getAdminCompetitionResults).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(getAdminRoundResults).toHaveBeenCalledTimes(2));
  });
});
