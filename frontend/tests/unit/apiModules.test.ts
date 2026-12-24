import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  confirmTeamImport,
  getAdminTeam,
  listAdminTeams,
  previewTeamImport,
  resetAdminTeamPassword,
  updateAdminTeamStatus,
} from '../../src/api/adminApi';
import { getAuditLogs } from '../../src/api/auditLogApi';
import {
  apiRequest,
  clearCsrfToken,
  getApiErrorCategory,
  setCsrfToken,
  setUnauthorizedHandler,
} from '../../src/api/httpClient';
import {
  createCompetition,
  getAdminRound,
  listAdminRounds,
  startRound,
  updateCompetitionStatus,
} from '../../src/api/competitionApi';
import { getAdminMonitoring } from '../../src/api/monitoringApi';
import {
  archiveAdminQuestion,
  confirmQuestionImport,
  createAdminQuestion,
  createAdminRoundQuestion,
  getAdminRoundQuestions,
  getPreparedSuperOverQuestions,
  getRoundQuestions,
  markAdminQuestionReady,
  patchAdminQuestion,
  previewQuestionImport,
  publishSuperOverQuestions,
  updateAdminQuestion,
  validateRoundQuestions,
} from '../../src/api/questionApi';
import { getAdminLeaderboard, getLeaderboard } from '../../src/api/leaderboardApi';
import {
  getAdminCompetitionResults,
  getAdminRoundResults,
  getAdminTeamRoundDetail,
} from '../../src/api/resultsApi';
import { getTeamResults } from '../../src/api/qualificationApi';
import { getAcceptedSubmissions, submitAnswer } from '../../src/api/submissionApi';
import {
  adjustRoundTimer,
  pauseRound,
  resumeRound,
} from '../../src/api/timerApi';
import { getCurrentCompetition, getTeamDashboard, getTeamState } from '../../src/api/teamApi';
import {
  createSuperOver,
  getAdminSuperOver,
  getCurrentSuperOverQuestion,
  getSuperOverEligibility,
  getTeamSuperOver,
  pauseSuperOver,
  resolveSuperOver,
  resumeSuperOver,
  startSuperOverQuestion,
  submitSuperOverAnswer,
} from '../../src/api/superOverApi';
import type { CsrfResponse } from '../../src/types/auth';
import type { QuestionInput } from '../../src/types/api';

const API_BASE = 'http://localhost:8080/api';
const csrf: CsrfResponse = {
  token: 'csrf-session-token',
  headerName: 'X-CSRF-TOKEN',
  parameterName: '_csrf',
};
let fetchMock: ReturnType<typeof vi.fn>;

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function lastRequest(): [RequestInfo | URL, RequestInit] {
  const call = fetchMock.mock.calls[fetchMock.mock.calls.length - 1];
  return [call?.[0] as RequestInfo | URL, call?.[1] as RequestInit];
}

function requestUrl(): URL {
  return new URL(String(lastRequest()[0]));
}

beforeEach(() => {
  fetchMock = vi.fn().mockImplementation(async () => jsonResponse({}));
  vi.stubGlobal('fetch', fetchMock);
  clearCsrfToken();
  setCsrfToken(csrf);
  setUnauthorizedHandler(null);
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  clearCsrfToken();
  setUnauthorizedHandler(null);
});

describe('contract-backed API modules', () => {
  it('uses team dashboard, state, competition, results and leaderboard endpoints', async () => {
    await getTeamDashboard();
    expect(requestUrl().pathname).toBe('/api/v1/team/dashboard');
    await getTeamState();
    expect(requestUrl().pathname).toBe('/api/v1/team/state');
    await getCurrentCompetition();
    expect(requestUrl().pathname).toBe('/api/v1/team/competition');
    await getTeamResults();
    expect(requestUrl().pathname).toBe('/api/v1/team/results');
    await getLeaderboard('competition-1');
    expect(requestUrl().pathname).toBe('/api/v1/team/leaderboard');
    expect(requestUrl().searchParams.get('competitionId')).toBe('competition-1');
    await getLeaderboard();
    expect(requestUrl().pathname).toBe('/api/v1/team/leaderboard');
    expect(requestUrl().searchParams.has('competitionId')).toBe(false);
  });

  it('uses the authorized admin leaderboard endpoint without changing team leaderboard', async () => {
    await getAdminLeaderboard();
    expect(requestUrl().pathname).toBe('/api/v1/admin/leaderboard');
    expect(requestUrl().searchParams.has('competitionId')).toBe(false);
    await getAdminLeaderboard('competition-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/leaderboard');
    expect(requestUrl().searchParams.get('competitionId')).toBe('competition-1');
  });

  it('uses scoped admin results endpoints for overview, round results and team breakdown', async () => {
    await getAdminCompetitionResults('competition-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/results/competitions/competition-1/overview');
    expect(lastRequest()[1].method ?? 'GET').toBe('GET');

    await getAdminRoundResults('competition-1', 'round-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/results/competitions/competition-1/rounds/round-1');
    expect(lastRequest()[1].method ?? 'GET').toBe('GET');

    await getAdminTeamRoundDetail('competition-1', 'round-1', 'team-1');
    expect(requestUrl().pathname).toBe(
      '/api/v1/admin/results/competitions/competition-1/rounds/round-1/teams/team-1',
    );
    expect(lastRequest()[1].method ?? 'GET').toBe('GET');
  });

  it('matches admin team query, status, reset, and multipart import contracts', async () => {
    await listAdminTeams({ page: 2, size: 25, q: 'blue', status: 'ACTIVE', sortDir: 'DESC' });
    expect(requestUrl().pathname).toBe('/api/v1/admin/teams');
    expect(requestUrl().searchParams.get('page')).toBe('2');
    expect(requestUrl().searchParams.get('q')).toBe('blue');

    await getAdminTeam('team-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/teams/team-1');
    await updateAdminTeamStatus('team-1', 'INACTIVE');
    expect(lastRequest()[1].method).toBe('PATCH');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({ status: 'INACTIVE' });

    const reset = { newTemporaryPassword: 'One-time-pass', reason: 'Credential recovery' };
    await resetAdminTeamPassword('team-1', reset);
    expect(requestUrl().pathname).toBe('/api/v1/admin/teams/team-1/password-reset');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual(reset);

    const file = new File(['loginId,teamName'], 'teams.csv', { type: 'text/csv' });
    await previewTeamImport(file);
    expect(requestUrl().pathname).toBe('/api/v1/admin/teams/import/preview');
    expect((lastRequest()[1].body as FormData).get('file')).toBe(file);
    await confirmTeamImport(file, 'preview-token');
    expect(requestUrl().pathname).toBe('/api/v1/admin/teams/import/confirm');
    expect((lastRequest()[1].body as FormData).get('token')).toBe('preview-token');
  });

  it('sends question import token only once in multipart form data and binds competition via query', async () => {
    const file = new File(['round,question_text'], 'questions.csv', { type: 'text/csv' });
    const token = 'signed.preview.token-value';

    await previewQuestionImport('competition-1', file);
    expect(requestUrl().pathname).toBe('/api/v1/admin/questions/import/preview');
    expect(requestUrl().searchParams.get('competitionId')).toBe('competition-1');
    expect(requestUrl().searchParams.has('token')).toBe(false);
    const previewBody = lastRequest()[1].body as FormData;
    expect(previewBody.get('file')).toBe(file);
    expect(previewBody.has('token')).toBe(false);

    await confirmQuestionImport('competition-1', file, token);
    expect(requestUrl().pathname).toBe('/api/v1/admin/questions/import/confirm');
    expect(requestUrl().searchParams.get('competitionId')).toBe('competition-1');
    expect(requestUrl().searchParams.has('token')).toBe(false);
    const confirmBody = lastRequest()[1].body as FormData;
    expect(confirmBody.get('file')).toBe(file);
    expect(confirmBody.getAll('token')).toEqual([token]);
  });

  it('uses competition and round lifecycle routes with their actual methods', async () => {
    await updateCompetitionStatus('ACTIVE');
    expect(requestUrl().pathname).toBe('/api/v1/admin/competitions/status');
    expect(lastRequest()[1].method).toBe('PUT');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({ status: 'ACTIVE' });

    await createCompetition({ name: 'MathVerse Cup 2' });
    expect(requestUrl().pathname).toBe('/api/v1/admin/competitions');
    expect(lastRequest()[1].method).toBe('POST');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({ name: 'MathVerse Cup 2' });

    await listAdminRounds('competition-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds');
    expect(requestUrl().searchParams.get('competitionId')).toBe('competition-1');
    await getAdminRound('round-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds/round-1');
    await startRound('round-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds/round-1/start');
    expect(lastRequest()[1].method).toBe('POST');
    await('round-1');
    await('round-1');
  });

  it('sends pause and resume without body and signed adjustments without altering the DTO', async () => {
    await pauseRound('round-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds/round-1/pause');
    expect(lastRequest()[1].method).toBe('POST');
    expect(lastRequest()[1].body).toBeUndefined();
    await resumeRound('round-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds/round-1/resume');
    expect(lastRequest()[1].method).toBe('POST');
    expect(lastRequest()[1].body).toBeUndefined();
    await adjustRoundTimer('round-1', {
      adjustmentSeconds: -30,
      reason: 'Correcting clock drift',
    });
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds/round-1/timer-adjustment');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({ adjustmentSeconds: -30, reason: 'Correcting clock drift' });
  });

  it('uses team-safe and admin question routes and typed answer submissions', async () => {
    await getRoundQuestions('round-1');
    expect(requestUrl().pathname).toBe('/api/v1/team/rounds/round-1/questions');
    await getAcceptedSubmissions('round-1');
    expect(requestUrl().pathname).toBe('/api/v1/team/rounds/round-1/submissions');
    await getAdminRoundQuestions('round-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds/round-1/questions');

    const question: QuestionInput = {
      roundId: 'round-1', questionScope: 'MAIN', questionText: 'Q', contentFormat: 'PLAIN_TEXT',
      difficulty: 'EASY', points: 100, options: [
        { optionLabel: 'A', optionText: 'A', contentFormat: 'PLAIN_TEXT', isCorrect: true },
        { optionLabel: 'B', optionText: 'B', contentFormat: 'PLAIN_TEXT', isCorrect: false },
        { optionLabel: 'C', optionText: 'C', contentFormat: 'PLAIN_TEXT', isCorrect: false },
        { optionLabel: 'D', optionText: 'D', contentFormat: 'PLAIN_TEXT', isCorrect: false },
      ],
    };
    await createAdminQuestion(question);
    expect(requestUrl().pathname).toBe('/api/v1/admin/questions');
    await createAdminRoundQuestion('round-1', question);
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds/round-1/questions');
    await updateAdminQuestion('question-1', question);
    expect(lastRequest()[1].method).toBe('PUT');
    await patchAdminQuestion('question-1', question);
    expect(lastRequest()[1].method).toBe('PATCH');
    await markAdminQuestionReady('question-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/questions/question-1/ready');
    await publishSuperOverQuestions(['question-1', 'question-2']);
    expect(requestUrl().pathname).toBe('/api/v1/admin/questions/publish-super-over');
    expect(lastRequest()[1].method).toBe('POST');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({ questionIds: ['question-1', 'question-2'] });
    await publishSuperOverQuestions(['question-1']);
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({ questionIds: ['question-1'] });
    await archiveAdminQuestion('question-1');
    expect(lastRequest()[1].method).toBe('DELETE');
    await validateRoundQuestions('round-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/rounds/round-1/validate-questions');

    await submitAnswer('round-1', 'question-1', { selectedOptionId: 'option-1' });
    expect(requestUrl().pathname).toBe('/api/v1/team/rounds/round-1/questions/question-1/submissions');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({ selectedOptionId: 'option-1' });
  });

  it('uses only the implemented Super Over endpoints and request fields', async () => {
    await getSuperOverEligibility('competition-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/super-over/eligibility');
    expect(requestUrl().searchParams.get('competitionId')).toBe('competition-1');
    expect(lastRequest()[1].method ?? 'GET').toBe('GET');
    await getPreparedSuperOverQuestions();
    expect(requestUrl().pathname).toBe('/api/v1/admin/questions/super-over/prepared');
    await createSuperOver({
      competitionId: 'competition-1',
      participantTeamIds: ['team-1', 'team-2'],
      durationSeconds: 120,
    });
    expect(requestUrl().pathname).toBe('/api/v1/admin/super-over');
    expect(lastRequest()[1].method).toBe('POST');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({
      competitionId: 'competition-1',
      participantTeamIds: ['team-1', 'team-2'],
      durationSeconds: 120,
    });
    await getAdminSuperOver('tie-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/super-over/tie-1');
    await startSuperOverQuestion('tie-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/super-over/tie-1/start-question');
    await pauseSuperOver('tie-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/super-over/tie-1/pause');
    expect(lastRequest()[1].method).toBe('POST');
    await resumeSuperOver('tie-1');
    expect(requestUrl().pathname).toBe('/api/v1/admin/super-over/tie-1/resume');
    expect(lastRequest()[1].method).toBe('POST');
    await resolveSuperOver('tie-1', { resolutionNote: 'Organizer decision', winnerTeamId: 'team-1' });
    expect(requestUrl().pathname).toBe('/api/v1/admin/super-over/tie-1/resolve');
    await getTeamSuperOver();
    expect(requestUrl().pathname).toBe('/api/v1/team/super-over');
    await getCurrentSuperOverQuestion();
    expect(requestUrl().pathname).toBe('/api/v1/team/super-over/questions/current');
    await submitSuperOverAnswer('slot-1', { selectedOptionId: 'option-1' });
    expect(requestUrl().pathname).toBe('/api/v1/team/super-over/questions/slot-1/submissions');
    expect(JSON.parse(String(lastRequest()[1].body))).toEqual({ selectedOptionId: 'option-1' });
  });

  it('uses implemented audit and monitoring filters and endpoints', async () => {
    await getAuditLogs({
      page: 1, size: 20, actorId: 'admin-1', action: 'ROUND_PAUSED',
      entityType: 'ROUND', entityId: 'round-1', from: '2026-01-01T00:00:00Z', to: '2026-01-02T00:00:00Z',
    });
    expect(requestUrl().pathname).toBe('/api/v1/admin/audit-logs');
    expect(requestUrl().searchParams.get('actorId')).toBe('admin-1');
    expect(requestUrl().searchParams.get('entityId')).toBe('round-1');
    await getAdminMonitoring();
    expect(requestUrl().pathname).toBe('/api/v1/admin/monitoring');
  });

  it('initializes the backend CSRF flow and attaches the returned header to mutations', async () => {
    clearCsrfToken();
    fetchMock.mockResolvedValueOnce(jsonResponse(csrf)).mockResolvedValueOnce(jsonResponse({ ok: true }));
    await apiRequest('/v1/admin/rounds/round-1/start', { method: 'POST' });

    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(String(fetchMock.mock.calls[0][0])).toBe(`${API_BASE}/v1/auth/csrf`);
    expect(new Headers(fetchMock.mock.calls[1][1].headers).get(csrf.headerName)).toBe(csrf.token);
    expect(fetchMock.mock.calls.every(([, init]) => init.credentials === 'include')).toBe(true);
  });

  it.each([
    [401, 'unauthorized'],
    [403, 'forbidden'],
    [404, 'not-found'],
    [409, 'conflict'],
    [503, 'service-unavailable'],
  ] as const)('normalizes %i API errors as %s', async (status, category) => {
    fetchMock.mockResolvedValueOnce(jsonResponse({
      timestamp: '2026-12-01T00:00:00Z',
      status,
      code: `HTTP_${status}`,
      message: 'Contract error',
      path: '/api/v1/test',
      details: [{ field: 'value', message: 'invalid' }],
    }, status));

    const error = await apiRequest('/v1/test').catch((value: unknown) => value);
    expect(error).toMatchObject({
      status,
      code: `HTTP_${status}`,
      message: 'Contract error',
      path: '/api/v1/test',
      details: [{ field: 'value', message: 'invalid' }],
    });
    expect(getApiErrorCategory(error)).toBe(category);
  });
});
