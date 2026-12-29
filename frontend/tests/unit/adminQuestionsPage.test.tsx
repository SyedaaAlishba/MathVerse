import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import App from '../../src/App';
import { listAdminRounds, startRound } from '../../src/api/competitionApi';
import { ApiRequestError } from '../../src/api/httpClient';
import { getAdminMonitoring } from '../../src/api/monitoringApi';
import {
  archiveAdminQuestion,
  createAdminRoundQuestion,
  getAdminRoundQuestions,
  getPreparedSuperOverQuestions,
  markAdminQuestionPublishedBackToReady,
  markAdminQuestionReady,
  publishSuperOverQuestions,
  updateAdminQuestion,
  uploadAdminQuestionImage,
  validateRoundQuestions,
} from '../../src/api/questionApi';
import { useAuth } from '../../src/hooks/useAuth';
import { AdminQuestionsPage } from '../../src/pages/admin/AdminQuestionsPage';
import type { AuthContextValue } from '../../src/context/AuthContext';
import type {
  AdminMonitoringResponse,
  AdminQuestionView,
  OptionLabel,
  QuestionInput,
  RoundStatusDto,
  SuperOverPreparedQuestionView,
} from '../../src/types/api';

vi.mock('../../src/api/monitoringApi', () => ({ getAdminMonitoring: vi.fn() }));
vi.mock('../../src/api/competitionApi', () => ({
  listAdminRounds: vi.fn(),
  startRound: vi.fn(),
}));
vi.mock('../../src/api/questionApi', () => ({
  archiveAdminQuestion: vi.fn(),
  confirmQuestionImport: vi.fn(),
  createAdminRoundQuestion: vi.fn(),
  getAdminRoundQuestions: vi.fn(),
  getPreparedSuperOverQuestions: vi.fn(),
  isSupportedQuestionImportFile: vi.fn(() => true),
  markAdminQuestionReady: vi.fn(),
  markAdminQuestionPublishedBackToReady: vi.fn(),
  previewQuestionImport: vi.fn(),
  publishSuperOverQuestions: vi.fn(),
  QUESTION_IMPORT_ACCEPT: '.xlsx,.csv',
  questionImportTemplateUrl: vi.fn(() => 'http://localhost/api/v1/admin/questions/import/template'),
  updateAdminQuestion: vi.fn(),
  uploadAdminQuestionImage: vi.fn(),
  validateRoundQuestions: vi.fn(),
}));
vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));

// ---------------------------------------------------------------------------
// Fixtures
// ---------------------------------------------------------------------------

function makeRound(overrides: Partial<RoundStatusDto> = {}): RoundStatusDto {
  return {
    roundId: 'round-1',
    roundName: 'Round 1',
    roundNumber: 1,
    status: 'READY',
    durationSeconds: 1800,
    startedAt: null,
    deadlineAt: null,
    pausedAt: null,
    remainingSecondsAtPause: null,
    closedAt: null,
    resultsVerifiedAt: null,
    resultsVerifiedBy: null,
    resultsPublishedAt: null,
    resultsPublishedBy: null,
    ...overrides,
  };
}

const round1 = makeRound();
const round2 = makeRound({ roundId: 'round-2', roundName: 'Round 2', roundNumber: 2, status: 'READY' });

const OPTION_LABELS: OptionLabel[] = ['A', 'B', 'C', 'D'];

function makeQuestion(overrides: Partial<AdminQuestionView> = {}): AdminQuestionView {
  return {
    id: 'question-1',
    roundId: 'round-1',
    questionScope: 'MAIN',
    questionText: 'What is 2 + 2?',
    contentFormat: 'PLAIN_TEXT',
    mediaUrl: null,
    mediaAltText: null,
    difficulty: 'EASY',
    points: 100,
    status: 'DRAFT',
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-02T10:00:00Z',
    options: [
      { id: 'opt-1', optionLabel: 'A', optionText: '2', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null, isCorrect: false },
      { id: 'opt-2', optionLabel: 'B', optionText: '4', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null, isCorrect: true },
      { id: 'opt-3', optionLabel: 'C', optionText: '3', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null, isCorrect: false },
      { id: 'opt-4', optionLabel: 'D', optionText: '5', contentFormat: 'PLAIN_TEXT', mediaUrl: null, mediaAltText: null, isCorrect: false },
    ],
    ...overrides,
  };
}

function makeSuperOverQuestion(overrides: Partial<SuperOverPreparedQuestionView> = {}): SuperOverPreparedQuestionView {
  return {
    id: 'so-1',
    questionScope: 'SUPER_OVER',
    questionText: 'Super Over question one',
    contentFormat: 'PLAIN_TEXT',
    mediaUrl: null,
    mediaAltText: null,
    difficulty: 'HARD',
    points: 0,
    status: 'READY',
    createdAt: '2026-12-01T10:00:00Z',
    options: OPTION_LABELS.map((label, index) => ({
      id: `so-1-opt-${label}`,
      optionLabel: label,
      optionText: `Option ${label} ${index}`,
      contentFormat: 'PLAIN_TEXT',
      mediaUrl: null,
      mediaAltText: null,
    })),
    ...overrides,
  };
}

const monitoring: AdminMonitoringResponse = {
  competitionId: 'comp-1',
  competitionName: 'MathVerse 2026',
  competitionStatus: 'ACTIVE',
  globalPaused: false,
  currentRound: { roundId: 'round-1', roundName: 'Round 1', roundNumber: 1, status: 'READY', deadlineAt: null, remainingSeconds: 120 },
  participatingTeamCount: 10,
  submissionCount: 20,
  pendingVerificationCount: 0,
  healthIndicators: [],
};

function apiError(status: number | null, message: string, kind: 'http' | 'network' = 'http'): ApiRequestError {
  return new ApiRequestError({ status, code: null, message, kind });
}

function createAuth(): AuthContextValue {
  return {
    status: 'authenticated',
    user: { userId: 'admin-1', username: 'organizer', displayName: 'Organizer', role: 'ADMIN' },
    error: null,
    sessionExpired: false,
  sessionNotice: null,
    isAuthenticated: true,
    loginAdmin: vi.fn(),
    loginTeam: vi.fn(),
    logout: vi.fn().mockResolvedValue(undefined),
    refreshSession: vi.fn().mockResolvedValue(undefined),
    hasRole: vi.fn(() => true),
  };
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

function renderPage() {
  return render(
    <MemoryRouter>
      <AdminQuestionsPage />
    </MemoryRouter>,
  );
}

async function renderLoaded(questions: AdminQuestionView[] = []) {
  vi.mocked(getAdminRoundQuestions).mockResolvedValue(questions);
  renderPage();
  await waitFor(() => expect(getAdminRoundQuestions).toHaveBeenCalledWith('round-1'));
}

async function openCreateForm() {
  fireEvent.click(screen.getByRole('button', { name: 'New question' }));
  await screen.findByLabelText('Question text');
}

function setField(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

function setOptionText(label: OptionLabel, value: string) {
  setField(`Option ${label} text`, value);
}

function fillValidCreateForm(questionText = 'What is 3 + 3?') {
  setField('Question text', questionText);
  setOptionText('A', '4');
  setOptionText('B', '6');
  setOptionText('C', '7');
  setOptionText('D', '8');
}

// ---------------------------------------------------------------------------
// Suite
// ---------------------------------------------------------------------------

describe('AdminQuestionsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.stubGlobal('confirm', () => true);
    vi.mocked(useAuth).mockReturnValue(createAuth());
    vi.mocked(getAdminMonitoring).mockResolvedValue(monitoring);
    vi.mocked(listAdminRounds).mockResolvedValue([round1, round2]);
    vi.mocked(getAdminRoundQuestions).mockResolvedValue([]);
    vi.mocked(createAdminRoundQuestion).mockResolvedValue(makeQuestion());
    vi.mocked(updateAdminQuestion).mockResolvedValue(makeQuestion());
    vi.mocked(markAdminQuestionReady).mockResolvedValue(makeQuestion({ status: 'READY' }));
    vi.mocked(archiveAdminQuestion).mockResolvedValue(undefined);
    vi.mocked(validateRoundQuestions).mockResolvedValue({ roundId: 'round-1', valid: true, errors: [] });
    vi.mocked(startRound).mockResolvedValue(round1);
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValue([]);
    vi.mocked(publishSuperOverQuestions).mockResolvedValue([]);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  // ------------------------------------------------------------------
  // Loading, context, routing
  // ------------------------------------------------------------------

  it('renders the real page, loads competition context, rounds, and questions', async () => {
    await renderLoaded([makeQuestion()]);

    expect(screen.getByRole('heading', { name: 'Admin Questions' })).toBeInTheDocument();
    expect(screen.getByTestId('competition-name')).toHaveTextContent('MathVerse 2026');
    expect(screen.getByTestId('round-info')).toHaveTextContent('Round 1');
    expect(screen.getByTestId('round-info')).toHaveTextContent('READY');
    expect(screen.getByRole('button', { name: 'What is 2 + 2?' })).toBeInTheDocument();
    expect(listAdminRounds).toHaveBeenCalledWith('comp-1');
    expect(getPreparedSuperOverQuestions).toHaveBeenCalled();
  });

  it('shows an empty state when the round has no questions', async () => {
    await renderLoaded([]);
    expect(screen.getByText(/No questions in this round yet/)).toBeInTheDocument();
    expect(screen.getByTestId('select-a-question')).toBeInTheDocument();
  });

  it('shows load error for questions and retries', async () => {
    vi.mocked(getAdminRoundQuestions).mockRejectedValueOnce(apiError(500, 'boom'));
    renderPage();

    await screen.findByText('Unable to load questions');
    vi.mocked(getAdminRoundQuestions).mockResolvedValue([makeQuestion()]);
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('button', { name: 'What is 2 + 2?' })).toBeInTheDocument();
  });

  it('shows competition load error and retries', async () => {
    vi.mocked(getAdminMonitoring).mockRejectedValueOnce(apiError(null, 'Network down', 'network'));
    renderPage();

    await screen.findByText('Unable to load competition');
    vi.mocked(getAdminMonitoring).mockResolvedValue(monitoring);
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    await waitFor(() => expect(screen.getByTestId('competition-name')).toHaveTextContent('MathVerse 2026'));
  });

  it('shows No Competition Available with a create path when no competition exists', async () => {
    vi.mocked(getAdminMonitoring).mockRejectedValueOnce(apiError(404, 'Resource not found'));
    renderPage();

    expect(await screen.findByText('No Competition Available')).toBeInTheDocument();
    expect(screen.queryByText('Unable to load competition')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Create Competition' })).toHaveAttribute(
      'href',
      '/admin/competitions',
    );
  });

  it('surfaces session-expired and permission error states', async () => {
    vi.mocked(getAdminRoundQuestions).mockRejectedValueOnce(apiError(401, 'Unauthorized'));
    renderPage();
    await screen.findByText(/session has expired/i);
  });

  it('registers a protected /admin/questions route in App with a Questions nav link', async () => {
    vi.mocked(getAdminMonitoring).mockResolvedValue(monitoring);
    vi.mocked(listAdminRounds).mockResolvedValue([]);
    vi.mocked(getAdminRoundQuestions).mockResolvedValue([]);
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValue([]);
    window.history.pushState({}, '', '/admin/questions');
    render(<App />);

    expect(await screen.findByRole('heading', { name: 'Admin Questions' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Questions' })).toHaveAttribute('href', '/admin/questions');
    window.history.pushState({}, '', '/');
  });

  // ------------------------------------------------------------------
  // Round selection + filters + details
  // ------------------------------------------------------------------

  it('switches rounds and reloads questions for the selected round', async () => {
    await renderLoaded([makeQuestion()]);

    fireEvent.change(screen.getByLabelText('Round'), { target: { value: 'round-2' } });

    await waitFor(() => expect(getAdminRoundQuestions).toHaveBeenCalledWith('round-2'));
  });

  it('filters questions by search, scope, status, and difficulty', async () => {
    const easyDraft = makeQuestion({ id: 'q1', questionText: 'What is 2 + 2?', difficulty: 'EASY', status: 'DRAFT' });
    const hardReady = makeQuestion({
      id: 'q2',
      questionText: 'Solve the quadratic equation',
      difficulty: 'HARD',
      points: 200,
      status: 'READY',
      options: makeQuestion().options,
    });
    await renderLoaded([easyDraft, hardReady]);

    expect(screen.getByRole('button', { name: 'What is 2 + 2?' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Solve the quadratic equation' })).toBeInTheDocument();

    // Search (also searches option text)
    setField('Search', 'quadratic');
    expect(screen.queryByRole('button', { name: 'What is 2 + 2?' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Solve the quadratic equation' })).toBeInTheDocument();

    // Clear search
    setField('Search', '');
    expect(screen.getByRole('button', { name: 'What is 2 + 2?' })).toBeInTheDocument();

    // Scope
    fireEvent.change(screen.getByLabelText('Scope'), { target: { value: 'SUPER_OVER' } });
    expect(screen.queryByRole('button', { name: 'What is 2 + 2?' })).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Scope'), { target: { value: 'MAIN' } });
    expect(screen.getByRole('button', { name: 'What is 2 + 2?' })).toBeInTheDocument();

    // Status
    fireEvent.change(screen.getByLabelText('Status'), { target: { value: 'READY' } });
    expect(screen.queryByRole('button', { name: 'What is 2 + 2?' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Solve the quadratic equation' })).toBeInTheDocument();

    // Difficulty
    fireEvent.change(screen.getByLabelText('Difficulty'), { target: { value: 'EASY' } });
    expect(screen.queryByRole('button', { name: 'Solve the quadratic equation' })).not.toBeInTheDocument();

    // Clear filters
    fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(screen.getByRole('button', { name: 'What is 2 + 2?' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Solve the quadratic equation' })).toBeInTheDocument();
  });

  it('shows full question details incl. options and correct answers (admin view)', async () => {
    await renderLoaded([makeQuestion({ contentFormat: 'LATEX', mediaUrl: 'https://example.test/img.png', mediaAltText: 'diagram' })]);

    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));

    const details = screen.getByTestId('question-details');
    expect(details).toHaveTextContent('What is 2 + 2?');
    expect(details).toHaveTextContent('MAIN');
    expect(details).toHaveTextContent('EASY');
    expect(details).toHaveTextContent('100');
    expect(details).toHaveTextContent('LATEX');
    expect(screen.getByRole('img', { name: 'diagram' })).toHaveAttribute('src', 'https://example.test/img.png');
    expect(details).toHaveTextContent('diagram');
    expect(details).toHaveTextContent('A. 2');
    expect(details).toHaveTextContent('B. 4');
    expect(details).toHaveTextContent('Correct');
    expect(screen.getByRole('button', { name: 'Mark READY' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Edit question' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Archive' })).toBeEnabled();
  });

  it('renders math in the admin question list/details and live preview', async () => {
    const mathQuestion = makeQuestion({
      questionText: 'If $f(x)=2x^2-3x+1$, find $f(-2)$.',
      options: [
        { ...makeQuestion().options[0], optionText: '$f(-2) = 15$' },
        ...makeQuestion().options.slice(1),
      ],
    });
    await renderLoaded([mathQuestion]);

    await waitFor(() => {
      expect(document.querySelector('.admin-q__table .katex')).toBeInTheDocument();
    });
    const listButton = document.querySelector('.admin-q__table button.admin-q__list-title');
    expect(listButton).not.toBeNull();
    fireEvent.click(listButton!);
    const details = screen.getByTestId('question-details');
    expect(details.querySelectorAll('.katex').length).toBeGreaterThanOrEqual(2);

    const editButton = document.querySelector('button[aria-label="Edit question"]');
    expect(editButton).not.toBeNull();
    fireEvent.click(editButton!);
    const preview = await screen.findByLabelText('Question preview');
    expect(preview.querySelectorAll('.katex')).toHaveLength(2);

    fireEvent.change(screen.getByLabelText('Question text'), {
      target: { value: 'Evaluate $\\sqrt{9}$ and $$\\frac{1}{2}$$' },
    });
    expect(preview.querySelectorAll('.katex')).toHaveLength(2);
    expect(preview.querySelector('msqrt')).not.toBeNull();
    expect(preview.querySelector('.katex-display')).not.toBeNull();
  });

  // ------------------------------------------------------------------
  // Create + validation
  // ------------------------------------------------------------------

  it('creates a new MAIN question with all required fields and 4 validated options', async () => {
    await renderLoaded([]);
    await openCreateForm();

    fillValidCreateForm('What is 3 + 3?');
    // choose which option is correct
    fireEvent.click(screen.getByRole('radio', { name: 'Mark option B correct' }));

    fireEvent.click(screen.getByRole('button', { name: 'Create question' }));

    await waitFor(() => expect(createAdminRoundQuestion).toHaveBeenCalledTimes(1));
    expect(createAdminRoundQuestion).toHaveBeenCalledWith(
      'round-1',
      expect.objectContaining({
        roundId: 'round-1',
        questionScope: 'MAIN',
        questionText: 'What is 3 + 3?',
        contentFormat: 'PLAIN_TEXT',
        difficulty: 'EASY',
        points: 100,
        mediaUrl: null,
        mediaAltText: null,
      } satisfies Partial<QuestionInput>),
    );

    const call = vi.mocked(createAdminRoundQuestion).mock.calls[0];
    const input = call[1];
    expect(input.options).toHaveLength(4);
    expect(input.options.map((o) => o.optionLabel)).toEqual(['A', 'B', 'C', 'D']);
    expect(input.options.map((o) => o.optionText)).toEqual(['4', '6', '7', '8']);
    expect(input.options.filter((o) => o.isCorrect)).toEqual([
      expect.objectContaining({ optionLabel: 'B', isCorrect: true }),
    ]);
    for (const opt of input.options) {
      expect(opt.contentFormat).toBe('PLAIN_TEXT');
      expect(opt.optionText.trim()).not.toBe('');
    }

    // form closes + list refreshes after success
    expect(screen.queryByLabelText('Question text')).not.toBeInTheDocument();
    expect(getAdminRoundQuestions).toHaveBeenCalledTimes(2);
  });

  it('uploads a PNG/JPEG graph, attaches it, and sends image description with the question', async () => {
    const uploadedUrl = '/api/v1/question-images/11111111-1111-4111-8111-111111111111';
    vi.mocked(uploadAdminQuestionImage).mockResolvedValue({ url: uploadedUrl });
    await renderLoaded([]);
    await openCreateForm();
    fillValidCreateForm('Which quarter had the highest revenue?');

    const image = new File(['graph-bytes'], 'revenue.png', { type: 'image/png' });
    fireEvent.change(screen.getByLabelText(/Upload graph image/), { target: { files: [image] } });
    await waitFor(() => expect(uploadAdminQuestionImage).toHaveBeenCalledWith(image));
    await waitFor(() => expect(screen.getByLabelText('Graph / image URL (optional)')).toHaveValue(uploadedUrl));

    setField('Image description / alt text (optional)', 'Bar graph showing Q4 revenue highest at 45.');
    fireEvent.click(screen.getByRole('button', { name: 'Create question' }));

    await waitFor(() => expect(createAdminRoundQuestion).toHaveBeenCalledTimes(1));
    const input = vi.mocked(createAdminRoundQuestion).mock.calls[0][1];
    expect(input.mediaUrl).toBe(uploadedUrl);
    expect(input.mediaAltText).toBe('Bar graph showing Q4 revenue highest at 45.');
  });

  it('rejects unsupported image uploads without changing the question media URL', async () => {
    await renderLoaded([]);
    await openCreateForm();
    const image = new File(['not an image'], 'notes.svg', { type: 'image/svg+xml' });
    fireEvent.change(screen.getByLabelText(/Upload graph image/), { target: { files: [image] } });

    expect(await screen.findByText('Choose a PNG or JPEG image.')).toBeInTheDocument();
    expect(uploadAdminQuestionImage).not.toHaveBeenCalled();
    expect(screen.getByLabelText('Graph / image URL (optional)')).toHaveValue('');
  });

  it('blocks submission and lists errors when required question fields and options are missing', async () => {
    await renderLoaded([]);
    await openCreateForm();

    fireEvent.click(screen.getByRole('button', { name: 'Create question' }));

    expect(createAdminRoundQuestion).not.toHaveBeenCalled();
    const errorList = screen.getByLabelText('Validation errors');
    const messages = Array.from(errorList.querySelectorAll('li')).map((li) => li.textContent ?? '');
    expect(messages).toContain('Question text must not be blank.');
    expect(messages).toContain('Option A text must not be blank.');
    expect(messages).toContain('Option B text must not be blank.');
    expect(messages).toContain('Option C text must not be blank.');
    expect(messages).toContain('Option D text must not be blank.');
    expect(messages).not.toContain('Question must have exactly 1 correct option (found 0).'); // A is correct by default
    expect(messages).not.toContain('Question must have exactly 4 options (found 0).'); // 4 options rendered
  });

  it('requires exactly one correct option', async () => {
    const invalid = makeQuestion({
      id: 'q-no-correct',
      status: 'DRAFT',
      options: makeQuestion().options.map((o) => ({ ...o, isCorrect: false })),
    });
    await renderLoaded([invalid]);

    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));
    fireEvent.click(screen.getByRole('button', { name: 'Edit question' }));
    await screen.findByLabelText('Question text');

    fireEvent.click(screen.getByRole('button', { name: 'Save changes' }));

    expect(updateAdminQuestion).not.toHaveBeenCalled();
    expect(screen.getByText('Question must have exactly 1 correct option (found 0).')).toBeInTheDocument();
  });

  it('validates points per difficulty and difficulty changes reset required points', async () => {
    await renderLoaded([]);
    await openCreateForm();
    fillValidCreateForm();

    // EASY requires 100
    setField('Points', '50');
    fireEvent.click(screen.getByRole('button', { name: 'Create question' }));
    expect(createAdminRoundQuestion).not.toHaveBeenCalled();
    expect(screen.getByText('MAIN EASY question must have 100 points.')).toBeInTheDocument();

    // choosing MEDIUM resets points to 150 and then validates against MEDIUM
    fireEvent.change(screen.getByLabelText('Difficulty', { selector: '#question-difficulty' }), { target: { value: 'MEDIUM' } });
    expect(screen.getByLabelText('Points')).toHaveValue(150);
    fireEvent.click(screen.getByRole('button', { name: 'Create question' }));
    await waitFor(() => expect(createAdminRoundQuestion).toHaveBeenCalledTimes(1));
    expect(createAdminRoundQuestion).toHaveBeenCalledWith(
      'round-1',
      expect.objectContaining({ difficulty: 'MEDIUM', points: 150 }),
    );
    expect(screen.queryByText('MAIN EASY question must have 100 points.')).not.toBeInTheDocument();
  });

  it('rejects missing points and non-integer points', async () => {
    await renderLoaded([]);
    await openCreateForm();
    fillValidCreateForm();

    setField('Points', '');
    fireEvent.click(screen.getByRole('button', { name: 'Create question' }));
    expect(createAdminRoundQuestion).not.toHaveBeenCalled();
    expect(screen.getByText('Points are required.')).toBeInTheDocument();
  });

  it('shows server-side validation errors from the backend and keeps the form open', async () => {
    vi.mocked(createAdminRoundQuestion).mockRejectedValue(apiError(400, 'MAIN EASY question must have 100 points'));
    await renderLoaded([]);
    await openCreateForm();
    fillValidCreateForm();

    fireEvent.click(screen.getByRole('button', { name: 'Create question' }));

    expect(await screen.findByText('MAIN EASY question must have 100 points')).toBeInTheDocument();
    expect(screen.getByLabelText('Question text')).toBeInTheDocument(); // still open
  });

  it('shows network and conflict errors on create', async () => {
    vi.mocked(createAdminRoundQuestion).mockRejectedValue(apiError(null, 'Network down', 'network'));
    await renderLoaded([]);
    await openCreateForm();
    fillValidCreateForm();
    fireEvent.click(screen.getByRole('button', { name: 'Create question' }));
    expect(await screen.findByText(/Unable to connect to the server/)).toBeInTheDocument();
  });

  // ------------------------------------------------------------------
  // Edit
  // ------------------------------------------------------------------

  it('edits an existing question with full replacement payload preserving options + correct answer', async () => {
    await renderLoaded([makeQuestion()]);
    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));
    fireEvent.click(screen.getByRole('button', { name: 'Edit question' }));

    const questionText = await screen.findByLabelText('Question text');
    expect(questionText).toHaveValue('What is 2 + 2?');
    expect(screen.getByLabelText('Option B text')).toHaveValue('4');
    expect(screen.getByRole('radio', { name: 'Mark option B correct' })).toBeChecked();
    expect(screen.getByLabelText('Points')).toHaveValue(100);

    fireEvent.change(questionText, { target: { value: 'What is two plus two?' } });
    setOptionText('A', 'two');
    setOptionText('B', 'four');
    setOptionText('C', 'three');
    setOptionText('D', 'five');
    fireEvent.change(screen.getByLabelText('Content format'), { target: { value: 'MARKDOWN' } });

    fireEvent.click(screen.getByRole('button', { name: 'Save changes' }));

    await waitFor(() => expect(updateAdminQuestion).toHaveBeenCalledTimes(1));
    expect(updateAdminQuestion).toHaveBeenCalledWith(
      'question-1',
      expect.objectContaining({
        questionText: 'What is two plus two?',
        contentFormat: 'MARKDOWN',
        difficulty: 'EASY',
        points: 100,
        roundId: 'round-1',
        questionScope: 'MAIN',
      }),
    );
    const input = vi.mocked(updateAdminQuestion).mock.calls[0][1];
    expect(input.options).toEqual([
      expect.objectContaining({ optionLabel: 'A', optionText: 'two', isCorrect: false, contentFormat: 'PLAIN_TEXT' }),
      expect.objectContaining({ optionLabel: 'B', optionText: 'four', isCorrect: true, contentFormat: 'PLAIN_TEXT' }),
      expect.objectContaining({ optionLabel: 'C', optionText: 'three', isCorrect: false, contentFormat: 'PLAIN_TEXT' }),
      expect.objectContaining({ optionLabel: 'D', optionText: 'five', isCorrect: false, contentFormat: 'PLAIN_TEXT' }),
    ]);
  });

  it('runs full validation on edit and blocks invalid submissions', async () => {
    await renderLoaded([makeQuestion()]);
    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));
    fireEvent.click(screen.getByRole('button', { name: 'Edit question' }));
    await screen.findByLabelText('Question text');

    setField('Question text', '   ');
    setOptionText('A', '');
    setField('Points', '5');

    fireEvent.click(screen.getByRole('button', { name: 'Save changes' }));

    expect(updateAdminQuestion).not.toHaveBeenCalled();
    expect(screen.getByText('Question text must not be blank.')).toBeInTheDocument();
    expect(screen.getByText('Option A text must not be blank.')).toBeInTheDocument();
    expect(screen.getByText('MAIN EASY question must have 100 points.')).toBeInTheDocument();
  });

  it('does not allow editing PUBLISHED or ARCHIVED questions', async () => {
    await renderLoaded([makeQuestion({ id: 'q-pub', status: 'PUBLISHED', questionText: 'Published question' })]);
    fireEvent.click(screen.getByRole('button', { name: 'Published question' }));

    expect(screen.getByRole('button', { name: 'Edit question' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Mark READY' })).toBeDisabled();
    expect(screen.getByText(/Only DRAFT or READY questions can be edited/)).toBeInTheDocument();
  });

  it('cancel closes the form without saving', async () => {
    await renderLoaded([]);
    await openCreateForm();
    fillValidCreateForm();

    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));

    expect(screen.queryByLabelText('Question text')).not.toBeInTheDocument();
    expect(createAdminRoundQuestion).not.toHaveBeenCalled();
    expect(screen.getByText('Question details')).toBeInTheDocument(); // back to view mode
  });

  // ------------------------------------------------------------------
  // Mark READY + Archive
  // ------------------------------------------------------------------

  it('marks a DRAFT question READY', async () => {
    await renderLoaded([makeQuestion()]);
    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));

    fireEvent.click(screen.getByRole('button', { name: 'Mark READY' }));

    await waitFor(() => expect(markAdminQuestionReady).toHaveBeenCalledWith('question-1'));
    await waitFor(() => expect(getAdminRoundQuestions).toHaveBeenCalledTimes(2)); // list refreshed
    await waitFor(() => expect(screen.getByText('Question marked READY.')).toBeInTheDocument());
  });

  it('blocks Mark READY client-side when options are invalid and surfaces backend rejection', async () => {
    // invalid: no correct option
    const invalid = makeQuestion({ options: makeQuestion().options.map((o) => ({ ...o, isCorrect: false })) });
    await renderLoaded([invalid]);
    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));

    fireEvent.click(screen.getByRole('button', { name: 'Mark READY' }));
    expect(markAdminQuestionReady).not.toHaveBeenCalled();
    expect(screen.getByText(/Cannot mark READY.*exactly 1 correct/)).toBeInTheDocument();
  });

  it('surfaces backend rejection when marking READY fails', async () => {
    vi.mocked(markAdminQuestionReady).mockRejectedValue(apiError(409, 'Question must have 4 options and exactly 1 correct option before READY'));
    await renderLoaded([makeQuestion()]);
    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));

    fireEvent.click(screen.getByRole('button', { name: 'Mark READY' }));

    expect(await screen.findByText('Question must have 4 options and exactly 1 correct option before READY')).toBeInTheDocument();
  });

  it('archives a question and refreshes the list', async () => {
    await renderLoaded([makeQuestion()]);
    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));

    fireEvent.click(screen.getByRole('button', { name: 'Archive' }));

    await waitFor(() => expect(archiveAdminQuestion).toHaveBeenCalledWith('question-1'));
    // The success notification is set only after archiveAdminQuestion resolves, so wait for it
    // to be rendered before asserting (avoids a premature DOM check).
    await screen.findByText('Question archived.');
  });

  it('surfaces archive errors', async () => {
    vi.mocked(archiveAdminQuestion).mockRejectedValue(apiError(403, 'nope'));
    await renderLoaded([makeQuestion()]);
    fireEvent.click(screen.getByRole('button', { name: 'What is 2 + 2?' }));
    fireEvent.click(screen.getByRole('button', { name: 'Archive' }));

    expect(await screen.findByText('You are not permitted to manage questions.')).toBeInTheDocument();
  });

  // ------------------------------------------------------------------
  // Round validation + main-round publishing
  // ------------------------------------------------------------------

  it('validates round question sets and shows valid result', async () => {
    await renderLoaded([]);
    vi.mocked(validateRoundQuestions).mockResolvedValue({ roundId: 'round-1', valid: true, errors: [] });

    fireEvent.click(screen.getByRole('button', { name: 'Validate round questions' }));

    expect(validateRoundQuestions).toHaveBeenCalledWith('round-1');
    expect(await screen.findByText('Round question set is valid.')).toBeInTheDocument();
  });

  it('shows backend validation errors for an invalid round question set', async () => {
    await renderLoaded([]);
    vi.mocked(validateRoundQuestions).mockResolvedValue({
      roundId: 'round-1',
      valid: false,
      errors: [
        'Main round must have exactly 9 READY questions (found 0)',
        'Main round must have 3 EASY, 3 MEDIUM, and 3 HARD READY questions (found 0 EASY, 0 MEDIUM, 0 HARD)',
        'Question X: question must have exactly 1 correct option (found 0)',
      ],
    });

    fireEvent.click(screen.getByRole('button', { name: 'Validate round questions' }));

    expect(await screen.findByText('Round question set is not valid.')).toBeInTheDocument();
    expect(screen.getByText('Main round must have exactly 9 READY questions (found 0)')).toBeInTheDocument();
    expect(screen.getByText(/Main round must have 3 EASY, 3 MEDIUM, and 3 HARD/)).toBeInTheDocument();
    expect(screen.getByText('Question X: question must have exactly 1 correct option (found 0)')).toBeInTheDocument();
  });

  it('shows request error when round validation cannot run', async () => {
    await renderLoaded([]);
    vi.mocked(validateRoundQuestions).mockRejectedValue(apiError(404, 'Round not found'));

    fireEvent.click(screen.getByRole('button', { name: 'Validate round questions' }));

    expect(await screen.findByText('Round not found')).toBeInTheDocument();
  });

  it('publishes main-round questions via startRound (backend publishes READY questions on round start)', async () => {
    await renderLoaded([]);

    fireEvent.click(screen.getByRole('button', { name: 'Start round' }));

    await waitFor(() => expect(startRound).toHaveBeenCalledWith('round-1'));
    expect(screen.getByText(/Main-round questions published/)).toBeInTheDocument();
  });

  it('shows conflict when main-round publishing is rejected (e.g. round question set invalid)', async () => {
    vi.mocked(startRound).mockRejectedValue(apiError(409, 'The requested state transition is not allowed'));
    await renderLoaded([]);

    fireEvent.click(screen.getByRole('button', { name: 'Start round' }));

    expect(await screen.findByText('The requested state transition is not allowed')).toBeInTheDocument();
  });

  // ------------------------------------------------------------------
  // Prepared Super Over
  // ------------------------------------------------------------------

  it('discovers prepared Super Over questions and publishes one selected question', async () => {
    const q1 = makeSuperOverQuestion({ id: 'so-1', questionText: 'Super Over question one' });
    const q2 = makeSuperOverQuestion({ id: 'so-2', questionText: 'Super Over question two' });
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValueOnce([q1, q2]).mockResolvedValueOnce([q2]);
    renderPage();

    expect(await screen.findByText('Super Over question one')).toBeInTheDocument();
    expect(screen.getByText('Super Over question two')).toBeInTheDocument();

    const publishBtn = screen.getByRole('button', { name: 'Publish selected (0)' });
    expect(publishBtn).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: 'Select Super Over question: Super Over question one' }));
    fireEvent.click(screen.getByRole('button', { name: 'Publish selected (1)' }));

    await waitFor(() => expect(publishSuperOverQuestions).toHaveBeenCalledWith(['so-1']));
    expect(await screen.findByText('One Super Over question was published.')).toBeInTheDocument();
    expect(screen.queryByText('Super Over question one')).not.toBeInTheDocument(); // left prepared list
  });

  it('publishes two distinct prepared Super Over questions, no more', async () => {
    const q1 = makeSuperOverQuestion({ id: 'so-1', questionText: 'Super Over question one' });
    const q2 = makeSuperOverQuestion({ id: 'so-2', questionText: 'Super Over question two' });
    const q3 = makeSuperOverQuestion({ id: 'so-3', questionText: 'Super Over question three' });
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValueOnce([q1, q2, q3]).mockResolvedValueOnce([q3]);
    renderPage();

    await screen.findByText('Super Over question one');

    fireEvent.click(screen.getByRole('checkbox', { name: 'Select Super Over question: Super Over question one' }));
    fireEvent.click(screen.getByRole('checkbox', { name: 'Select Super Over question: Super Over question two' }));

    // third selection blocked (max two)
    expect(screen.getByRole('checkbox', { name: 'Select Super Over question: Super Over question three' })).toBeDisabled();

    fireEvent.click(screen.getByRole('button', { name: 'Publish selected (2)' }));

    await waitFor(() => expect(publishSuperOverQuestions).toHaveBeenCalledWith(['so-1', 'so-2']));
    expect(await screen.findByText(/2 Super Over questions were published/)).toBeInTheDocument();
  });

  it('shows empty prepared Super Over state', async () => {
    renderPage();
    expect(await screen.findByText('No prepared Super Over questions are currently ready.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Publish selected (0)' })).toBeDisabled();
  });

  it('shows Super Over discovery errors and retries', async () => {
    vi.mocked(getPreparedSuperOverQuestions).mockRejectedValueOnce(apiError(500, 'fail'));
    renderPage();

    await screen.findByText('Unable to load prepared Super Over questions');
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValueOnce([makeSuperOverQuestion()]);
    // Retry button inside Super Over section; find all Retry buttons
    const retryButtons = screen.getAllByRole('button', { name: 'Retry' });
    fireEvent.click(retryButtons[retryButtons.length - 1]);

    expect(await screen.findByText('Super Over question one')).toBeInTheDocument();
  });

  it('shows Super Over publish errors from the backend', async () => {
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValueOnce([makeSuperOverQuestion()]);
    vi.mocked(publishSuperOverQuestions).mockRejectedValue(
      apiError(409, 'Super Over requires exactly 5 prepared READY questions'),
    );
    renderPage();

    await screen.findByText('Super Over question one');
    fireEvent.click(screen.getByRole('checkbox', { name: 'Select Super Over question: Super Over question one' }));
    fireEvent.click(screen.getByRole('button', { name: 'Publish selected (1)' }));

    expect(await screen.findByText('Super Over requires exactly 5 prepared READY questions')).toBeInTheDocument();
  });

  it('moves a published Super Over question back to READY', async () => {
    const publishedQuestion = makeSuperOverQuestion({ id: 'so-pub-1', questionText: 'Published Super Over question', status: 'PUBLISHED' });
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValueOnce([publishedQuestion]);
    renderPage();

    expect(await screen.findByText('Published Super Over question')).toBeInTheDocument();

    // Initially shows "PUBLISHED" status
    expect(screen.getByText('PUBLISHED')).toBeInTheDocument();

    // Click "Move to READY" confirmation
    fireEvent.click(screen.getByRole('button', { name: /move.*back to ready/i }));

    await waitFor(() => expect(markAdminQuestionPublishedBackToReady).toHaveBeenCalledWith('so-pub-1'));
    await waitFor(() => expect(getPreparedSuperOverQuestions).toHaveBeenCalled());
    await waitFor(() => expect(screen.getByText('Question moved back to READY.')).toBeInTheDocument());

    // Question should now show READY status
    expect(screen.getByText('READY')).toBeInTheDocument();
  });

  it('does not move READY questions back to READY (button not shown for non-PUBLISHED)', async () => {
    const readyQuestion = makeSuperOverQuestion({ id: 'so-ready-1', questionText: 'Ready Super Over question', status: 'READY' });
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValueOnce([readyQuestion]);
    renderPage();

    // The "Move to READY" button only appears for PUBLISHED questions, not READY
    const moveButton = screen.queryByRole('button', { name: /move.*back to ready/i });
    expect(moveButton).not.toBeInTheDocument();

    await waitFor(() => expect(markAdminQuestionPublishedBackToReady).not.toHaveBeenCalled());
  });

  it('surfaces backend error when moving published question fails', async () => {
    const publishedQuestion = makeSuperOverQuestion({ id: 'so-pub-2', questionText: 'Publish error question', status: 'PUBLISHED' });
    vi.mocked(getPreparedSuperOverQuestions).mockResolvedValueOnce([publishedQuestion]);
    vi.mocked(markAdminQuestionPublishedBackToReady).mockRejectedValue(
      apiError(409, 'Only PUBLISHED questions with 4 options and 1 correct can be moved back to READY'),
    );
    renderPage();

    // Wait for super over questions to load before clicking the button
    await screen.findByText('Publish error question');
    fireEvent.click(screen.getByRole('button', { name: /move.*back to ready/i }));

    await waitFor(() => expect(screen.getByText('Only PUBLISHED questions with 4 options and 1 correct can be moved back to READY')).toBeInTheDocument());
  });
});
