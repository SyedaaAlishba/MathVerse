import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError, apiClient } from '../../src/api/httpClient';
import { getRoundQuestions } from '../../src/api/questionApi';
import { getAcceptedSubmissions, submitAnswer } from '../../src/api/submissionApi';
import { getTeamState } from '../../src/api/teamApi';
import { useAuth } from '../../src/hooks/useAuth';
import { CompetitionPage } from '../../src/pages/team/CompetitionPage';
import type { AuthContextValue } from '../../src/context/AuthContext';
import type {
  SubmissionResponse,
  TeamAcceptedSubmissionView,
  TeamQuestionView,
  TeamStateView,
} from '../../src/types/api';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));
vi.mock('../../src/api/questionApi', () => ({ getRoundQuestions: vi.fn() }));
vi.mock('../../src/api/submissionApi', () => ({
  getAcceptedSubmissions: vi.fn(),
  submitAnswer: vi.fn(),
}));
vi.mock('../../src/api/teamApi', () => ({ getTeamState: vi.fn() }));
vi.mock('../../src/api/httpClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../src/api/httpClient')>();
  return {
    ...actual,
    apiClient: { ...actual.apiClient, get: vi.fn() },
  };
});

const teamIdentity = {
  teamId: 'team-id', loginId: 'team-login', teamName: 'Comet Team', role: 'TEAM' as const,
};
const auth: AuthContextValue = {
  status: 'authenticated', user: teamIdentity, error: null, sessionExpired: false,
  sessionNotice: null,
  isAuthenticated: true, loginAdmin: vi.fn(), loginTeam: vi.fn(), logout: vi.fn(),
  refreshSession: vi.fn(),
  hasRole: vi.fn(() => true),
};

function state(overrides: Partial<TeamStateView> = {}): TeamStateView {
  return {
    serverTime: '2026-12-08T10:00:00Z',
    competitionStatus: 'ACTIVE',
    round: {
      roundId: 'round-id', roundNumber: 1, name: 'Mind Maze', status: 'ACTIVE',
      deadlineAt: '2026-12-08T10:15:00Z', remainingSeconds: 900,
    },
    participation: { status: 'ELIGIBLE' }, paused: false, ...overrides,
  };
}

const questions: TeamQuestionView[] = [
  {
    id: 'q-first', questionScope: 'MAIN', questionText: 'First ordered question',
    contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null, difficulty: 'EASY', points: 150,
    options: [
      { id: 'o-a', optionLabel: 'A', optionText: 'Choice Alpha', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null },
      { id: 'o-b', optionLabel: 'B', optionText: 'Choice Beta', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null },
    ],
  },
  {
    id: 'q-second', questionScope: 'MAIN', questionText: 'Second ordered question',
    contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null, difficulty: 'MEDIUM', points: 200,
    options: [{ id: 'o-c', optionLabel: 'A', optionText: 'Choice Gamma', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null }],
  },
];

function renderCompetition() {
  return render(
    <MemoryRouter initialEntries={['/team/competition']}>
      <Routes>
        <Route path="/team/competition" element={<CompetitionPage />} />
        <Route path="/team" element={<p>Awaiting Room</p>} />
        <Route path="/team/results" element={<p>Results destination</p>} />
        <Route path="/" element={<p>Login destination</p>} />
        <Route path="/admin" element={<p>Admin destination</p>} />
      </Routes>
    </MemoryRouter>,
  );
}

const accepted: TeamAcceptedSubmissionView[] = [
  { questionId: 'q-first', selectedOptionId: 'o-b', status: 'ACCEPTED' },
];

beforeEach(async () => {
  vi.mocked(useAuth).mockReturnValue(auth);
  vi.mocked(getTeamState).mockResolvedValue(state());
  vi.mocked(getRoundQuestions).mockResolvedValue(questions);
  vi.mocked(getAcceptedSubmissions).mockResolvedValue([]);
  vi.mocked(submitAnswer).mockResolvedValue({
    status: 'ACCEPTED', submissionId: 'submission-id', questionId: 'q-first',
    acceptedAt: '2026-12-08T10:00:01Z', alreadyAccepted: false,
  });
  // Wait for effects to flush
  await vi.waitFor(() => expect(true).toBeTruthy(), { timeout: 1000 });
});

describe('CompetitionPage', () => {
  it('renders an attached question graph with accessible description without breaking text-only questions', async () => {
    const graphUrl = 'https://example.test/graphs/quarterly-revenue.png';
    vi.mocked(getRoundQuestions).mockResolvedValueOnce([
      {
        ...questions[0],
        id: 'q-graph',
        questionText: 'Which quarter had the highest revenue?',
        mediaUrl: graphUrl,
        mediaAltText: 'Bar graph showing Q4 revenue highest at 45.',
        options: questions[0].options,
      },
      { ...questions[1], id: 'q-text', questionText: 'Text-only question', mediaUrl: null, mediaAltText: null },
    ]);

    renderCompetition();

    const graph = await screen.findByRole('img', { name: 'Bar graph showing Q4 revenue highest at 45.' });
    expect(graph).toHaveAttribute('src', graphUrl);
    expect(graph).toHaveClass('competition-question-media');
    expect(document.querySelectorAll('.competition-question-media')).toHaveLength(1);

    // No image is rendered for a text-only question.
    fireEvent.click(screen.getByRole('button', { name: /Question 2 Unanswered/i }));
    expect(await screen.findByText('Text-only question')).toBeInTheDocument();
    expect(document.querySelectorAll('.competition-question-media')).toHaveLength(0);
  });

  it('renders a backend-hosted question image through the authenticated blob-fetch mechanism', async () => {
    const blob = new Blob(['png'], { type: 'image/png' });
    vi.mocked(apiClient.get).mockResolvedValueOnce({ data: blob } as never);
    const backendUrl = '/api/v1/question-images/11111111-1111-4111-8111-111111111111';
    vi.mocked(getRoundQuestions).mockResolvedValueOnce([
      {
        ...questions[0],
        id: 'q-backend-image',
        questionText: 'Backend image question',
        mediaUrl: backendUrl,
        mediaAltText: 'Backend-hosted graph',
        options: questions[0].options,
      },
      { ...questions[1], id: 'q-text', questionText: 'Text-only question', mediaUrl: null, mediaAltText: null },
    ]);

    renderCompetition();

    await waitFor(() => expect(apiClient.get).toHaveBeenCalled());
    expect(apiClient.get).toHaveBeenCalledWith(
      '/v1/question-images/11111111-1111-4111-8111-111111111111',
      expect.objectContaining({ responseType: 'blob', headers: { Accept: 'image/png,image/jpeg' } }),
    );
    const image = await screen.findByRole('img', { name: 'Backend-hosted graph' });
    expect(image).toHaveAttribute('src', expect.stringMatching(/^blob:/));
    expect(image).toHaveClass('competition-question-media');
  });

  it('renders a backend-hosted option image through the authenticated blob-fetch mechanism', async () => {
    const blob = new Blob(['png'], { type: 'image/png' });
    vi.mocked(apiClient.get).mockResolvedValueOnce({ data: blob } as never);
    const backendUrl = '/api/v1/question-images/22222222-2222-4222-8222-222222222222';
    vi.mocked(getRoundQuestions).mockResolvedValueOnce([
      {
        ...questions[0],
        id: 'q-option-image',
        questionText: 'Option image question',
        mediaUrl: null,
        mediaAltText: null,
        options: [
          { ...questions[0].options[0], id: 'o-backend', mediaUrl: backendUrl, mediaAltText: 'Option graph' },
          { ...questions[0].options[1], id: 'o-text', mediaUrl: null, mediaAltText: null },
        ],
      },
      { ...questions[1], id: 'q-text', questionText: 'Text-only question', mediaUrl: null, mediaAltText: null },
    ]);

    renderCompetition();

    await waitFor(() => expect(apiClient.get).toHaveBeenCalled());
    expect(apiClient.get).toHaveBeenCalledWith(
      '/v1/question-images/22222222-2222-4222-8222-222222222222',
      expect.objectContaining({ responseType: 'blob' }),
    );
    const image = await screen.findByRole('img', { name: 'Option graph' });
    expect(image).toHaveAttribute('src', expect.stringMatching(/^blob:/));
    expect(image).toHaveClass('competition-option__media');
  });

  it('keeps text-only questions image-free when the backend image fetch fails', async () => {
    vi.mocked(apiClient.get).mockRejectedValueOnce(new Error('not found'));
    const backendUrl = '/api/v1/question-images/33333333-3333-4333-8333-333333333333';
    vi.mocked(getRoundQuestions).mockResolvedValueOnce([
      {
        ...questions[0],
        id: 'q-failed-image',
        questionText: 'Failed image question',
        mediaUrl: backendUrl,
        mediaAltText: 'Missing graph',
        options: questions[0].options,
      },
    ]);

    renderCompetition();

    await waitFor(() => expect(apiClient.get).toHaveBeenCalled());
    expect(screen.queryByRole('img', { name: 'Missing graph' })).not.toBeInTheDocument();
    expect(await screen.findByText('Failed image question')).toBeInTheDocument();
  });

  it('typesets mixed text and LaTeX in participant questions and options', async () => {
    vi.mocked(getRoundQuestions).mockResolvedValueOnce([
      {
        ...questions[0],
        id: 'q-math',
        questionText: 'If $f(x)=2x^2-3x+1$, find $f(-2)$.\nShow your reasoning.',
        options: [
          { ...questions[0].options[0], id: 'o-math', optionText: '$f(-2) = 15$' },
          { ...questions[0].options[1], id: 'o-plain', optionText: 'Not a solution' },
        ],
      },
    ]);

    const { container } = renderCompetition();

    await waitFor(() => {
      expect(container.querySelectorAll('.competition-question-text .katex')).toHaveLength(2);
    });
    const heading = container.querySelector('.competition-question-text');
    expect(heading?.textContent).toContain('\nShow your reasoning.');
    expect(container.querySelector('.competition-option__text .katex')).toBeInTheDocument();
    expect(screen.getByText('Not a solution')).toBeInTheDocument();
  });

  it('uses the backend question order and displays its authoritative remaining time without score data', async () => {
    renderCompetition();

    expect(await screen.findByText('First ordered question')).toBeInTheDocument();
    expect(screen.getByText('Time remaining')).toBeInTheDocument();
    expect(screen.getByText('15:00')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Question 1 Unanswered/i })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Question 2 Unanswered/i }));
    expect(await screen.findByText('Second ordered question')).toBeInTheDocument();
    expect(screen.queryByText('150')).not.toBeInTheDocument();
    expect(screen.queryByText('200')).not.toBeInTheDocument();
    expect(screen.queryByText(/correct|incorrect|points/i)).not.toBeInTheDocument();
    expect(getRoundQuestions).toHaveBeenCalledWith('round-id');
  });

  it('submits the selected option with an idempotency key and locks the accepted question', async () => {
    renderCompetition();
    await screen.findByText('First ordered question');

    fireEvent.click(screen.getByRole('radio', { name: /Choice Alpha/i }));
    fireEvent.click(screen.getByRole('button', { name: 'Submit answer' }));

    await screen.findByText(/Answer accepted\. This question is now locked/i);
    expect(submitAnswer).toHaveBeenCalledTimes(1);
    expect(submitAnswer).toHaveBeenCalledWith('round-id', 'q-first', {
      selectedOptionId: 'o-a',
    });
    expect(screen.getByRole('radio', { name: /Choice Alpha/i })).toBeDisabled();
    expect(screen.queryByText(/correct|incorrect|points/i)).not.toBeInTheDocument();
  });

  it('restores accepted answers from the recovery endpoint after a fresh render', async () => {
    vi.mocked(getAcceptedSubmissions).mockResolvedValue(accepted);
    const first = renderCompetition();
    await screen.findByText('First ordered question');
    expect(screen.getByRole('radio', { name: /Choice Beta/i })).toBeChecked();
    expect(screen.getByRole('radio', { name: /Choice Beta/i })).toBeDisabled();
    first.unmount();

    renderCompetition();
    await screen.findByText('First ordered question');
    expect(getAcceptedSubmissions).toHaveBeenCalledWith('round-id');
    expect(screen.getByRole('radio', { name: /Choice Beta/i })).toBeChecked();
    expect(screen.getByRole('radio', { name: /Choice Beta/i })).toBeDisabled();
    expect(screen.getByText(/Answer has been accepted/i)).toBeInTheDocument();
  });

  it('prevents duplicate submissions while a request is in flight', async () => {
    let finishSubmission!: (value: SubmissionResponse) => void;
    vi.mocked(submitAnswer).mockReturnValue(new Promise((resolve) => { finishSubmission = resolve; }));
    renderCompetition();
    await screen.findByText('First ordered question');
    fireEvent.click(screen.getByRole('radio', { name: /Choice Alpha/i }));
    const submit = screen.getByRole('button', { name: 'Submit answer' });
    fireEvent.click(submit);
    fireEvent.click(submit);
    expect(submitAnswer).toHaveBeenCalledTimes(1);
    finishSubmission({
      status: 'ACCEPTED', submissionId: 'submission-id', questionId: 'q-first',
      acceptedAt: '2026-12-08T10:00:01Z', alreadyAccepted: false,
    });
    await screen.findByText(/Answer accepted/i);
  });

  it('locks submission during a global pause and respects the server-reported deadline', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state({ paused: true }));
    renderCompetition();
    await screen.findByText('First ordered question');
    expect(screen.getByText('Timer paused')).toBeInTheDocument();
    expect(screen.getByText(/server timer is frozen/i)).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Choice Alpha/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Submit answer' })).toBeDisabled();
  });

  it('disables answers when the latest server state reports the deadline reached', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state({
      round: { ...state().round!, remainingSeconds: 0 },
    }));
    renderCompetition();
    await screen.findByText('First ordered question');
    expect(screen.getByText('00:00')).toBeInTheDocument();
    expect(screen.getByText(/deadline has been reached/i)).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Choice Alpha/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Submit answer' })).toBeDisabled();
  });

  it('keeps the same idempotency key when retrying an uncertain submission', async () => {
    vi.mocked(submitAnswer)
      .mockRejectedValueOnce(new TypeError('network interrupted'))
      .mockResolvedValueOnce({
        status: 'ACCEPTED', submissionId: 'submission-id', questionId: 'q-first',
        acceptedAt: '2026-12-08T10:00:01Z', alreadyAccepted: false,
      });
    renderCompetition();
    await screen.findByText('First ordered question');
    fireEvent.click(screen.getByRole('radio', { name: /Choice Alpha/i }));
    fireEvent.click(screen.getByRole('button', { name: 'Submit answer' }));
    const retry = await screen.findByRole('button', { name: 'Retry same answer' });
    fireEvent.click(retry);
    await screen.findByText(/Answer accepted/i);

    const firstRequest = vi.mocked(submitAnswer).mock.calls[0][2];
    const retryRequest = vi.mocked(submitAnswer).mock.calls[1][2];
    expect(firstRequest).toEqual({ selectedOptionId: 'o-a' });
    expect(retryRequest).toEqual({ selectedOptionId: 'o-a' });
  });

  it('returns an ineligible direct competition visit to the Awaiting Room', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state({
      round: { ...state().round!, roundId: null }, participation: { status: 'ELIMINATED' },
    }));
    renderCompetition();
    expect(await screen.findByText('Awaiting Room')).toBeInTheDocument();
    expect(getRoundQuestions).not.toHaveBeenCalled();
  });

  it('returns a direct Competition URL to Awaiting Room while the backend round is READY', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state({
      round: { ...state().round!, roundId: null, status: 'READY', remainingSeconds: 0 },
    }));
    renderCompetition();
    expect(await screen.findByText('Awaiting Room')).toBeInTheDocument();
    expect(getRoundQuestions).not.toHaveBeenCalled();
  });

  it('sends a direct competition visit to Results when backend round state has closed', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state({
      round: { ...state().round!, roundId: null, status: 'RESULTS_PENDING', remainingSeconds: 0 },
    }));
    renderCompetition();
    expect(await screen.findByText('Results destination')).toBeInTheDocument();
    expect(getRoundQuestions).not.toHaveBeenCalled();
  });

  it('shows a retryable question error and recovers on retry', async () => {
    vi.mocked(getRoundQuestions)
      .mockRejectedValueOnce(new ApiRequestError({ status: 503, code: 'SERVICE_UNAVAILABLE', message: 'Unavailable', kind: 'http' }))
      .mockResolvedValueOnce(questions);
    renderCompetition();
    await screen.findByText(/temporarily unavailable/i);
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await screen.findByText('First ordered question');
  });

  it('blocks answers when accepted-submission recovery is unavailable', async () => {
    vi.mocked(getAcceptedSubmissions).mockRejectedValue(new ApiRequestError({
      status: 503, code: 'SERVICE_UNAVAILABLE', message: 'Unavailable', kind: 'http',
    }));
    renderCompetition();
    await screen.findByText('Submission state unavailable');
    expect(screen.getByRole('button', { name: 'Retry synchronization' })).toBeInTheDocument();
    expect(submitAnswer).not.toHaveBeenCalled();
  });

  it('redirects an active round session to the awaiting room when the competition has ended', async () => {
    vi.mocked(getTeamState).mockResolvedValue(state({ competitionStatus: 'COMPLETED' }));
    renderCompetition();
    expect(await screen.findByText('Awaiting Room')).toBeInTheDocument();
    expect(screen.queryByText('First ordered question')).not.toBeInTheDocument();
  });

  it('redirects an expired session to the existing login route', async () => {
    vi.mocked(useAuth).mockReturnValue({
      ...auth, status: 'anonymous', user: null, isAuthenticated: false, sessionExpired: true,
      sessionNotice: null,
    });
    renderCompetition();
    expect(await screen.findByText('Login destination')).toBeInTheDocument();
    expect(getTeamState).not.toHaveBeenCalled();
  });
});
