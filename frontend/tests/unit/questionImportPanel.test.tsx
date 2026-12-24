import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { QuestionImportPanel } from '../../src/components/admin/QuestionImportPanel';
import { confirmQuestionImport, previewQuestionImport } from '../../src/api/questionApi';
import { ApiRequestError } from '../../src/api/httpClient';
import type { QuestionImportPreviewResponse, QuestionImportRowView } from '../../src/types/api';

vi.mock('../../src/api/questionApi', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../src/api/questionApi')>();
  return {
    ...actual,
    previewQuestionImport: vi.fn(),
    confirmQuestionImport: vi.fn(),
    questionImportTemplateUrl: vi.fn(() => 'http://localhost/api/v1/admin/questions/import/template'),
  };
});

function makeRow(overrides: Partial<QuestionImportRowView> = {}): QuestionImportRowView {
  return {
    rowNumber: 2,
    roundNumber: 1,
    round: 'ROUND_1',
    questionText: 'What is 2 + 2?',
    options: ['1', '4', '3', '5'],
    correctAnswer: 'B',
    difficulty: 'EASY',
    contentFormat: 'PLAIN_TEXT',
    explanation: '',
    imageUrl: '',
    imageAltText: '',
    optionImageUrls: ['', '', '', ''],
    points: 100,
    status: 'DRAFT',
    valid: true,
    errors: [],
    ...overrides,
  };
}

function emptyRoundGroup(roundNumber: number, round: string): QuestionImportPreviewResponse['roundGroups'][number] {
  return {
    roundNumber,
    round,
    rowCount: 0,
    validRowCount: 0,
    invalidRowCount: 0,
    easy: 0,
    medium: 0,
    hard: 0,
    rows: [],
  };
}

function makePreview(overrides: Partial<QuestionImportPreviewResponse> = {}): QuestionImportPreviewResponse {
  const row = makeRow();
  return {
    fileHash: 'hash',
    token: 'token-123',
    expiresAt: '2026-12-12T00:00:00Z',
    rowCount: 1,
    validRowCount: 1,
    invalidRowCount: 0,
    valid: true,
    difficultyCounts: { EASY: 1, MEDIUM: 0, HARD: 0 },
    roundGroups: [
      { ...emptyRoundGroup(1, 'ROUND_1'), rowCount: 1, validRowCount: 1, easy: 1, rows: [row] },
      emptyRoundGroup(2, 'ROUND_2'),
      emptyRoundGroup(3, 'ROUND_3'),
      emptyRoundGroup(4, 'ROUND_4'),
    ],
    rows: [row],
    errors: [],
    ...overrides,
  };
}

function selectFile(name = 'questions.csv') {
  const file = new File(['round,question_text'], name, { type: 'text/csv' });
  fireEvent.change(screen.getByLabelText('Question file (.xlsx or csv) - all 36 questions'), { target: { files: [file] } });
  return file;
}

function bodyContains(text: string) {
  return expect(document.body.textContent).toContain(text);
}

describe('QuestionImportPanel', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('renders competition context, file selection, accepted types, format docs, sample template link', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview());
    render(<QuestionImportPanel competitionId="c1" />);
    expect(screen.getByText('Excel / CSV Import')).toBeInTheDocument();
    expect(screen.getByText('Upload one Excel or CSV file containing all 36 questions.')).toBeInTheDocument();
    expect(screen.getByText('Competition: c1')).toBeInTheDocument();
    expect(screen.getByLabelText('Question file (.xlsx or csv) - all 36 questions')).toHaveAttribute(
      'accept',
      expect.stringContaining('.xlsx'),
    );
    expect(screen.getByLabelText('Question file (.xlsx or csv) - all 36 questions')).toHaveAttribute(
      'accept',
      expect.stringContaining('.csv'),
    );
    expect(screen.getByRole('link', { name: 'Download sample Excel template' })).toBeInTheDocument();
    bodyContains('round, question_text, option_a, option_b, option_c, option_d, correct_answer, difficulty, content_format');
    bodyContains('explanation, image_url, image_alt_text');
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await screen.findByLabelText('Import preview result');
    expect(screen.queryByText(/Round:/)).not.toBeInTheDocument();
  });

  it('disables the import when no competition is available', () => {
    render(<QuestionImportPanel competitionId={null} />);
    expect(screen.getByLabelText('Question file (.xlsx or csv) - all 36 questions')).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Preview import' })).toBeDisabled();
    expect(screen.getByText('No competition available yet.')).toBeInTheDocument();
  });

  it('rejects unsupported file types without calling the API', () => {
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile('questions.txt');
    expect(screen.getByText('Choose a .xlsx (Excel) or .csv file.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    expect(previewQuestionImport).not.toHaveBeenCalled();
  });

  it('accepts .xlsx and .csv files', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview());
    render(<QuestionImportPanel competitionId="c1" />);

    const xlsx = new File(['x'], 'questions.xlsx', { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
    fireEvent.change(screen.getByLabelText('Question file (.xlsx or csv) - all 36 questions'), { target: { files: [xlsx] } });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(previewQuestionImport).toHaveBeenCalledWith('c1', xlsx));
  });

  it('requires a file before previewing', () => {
    render(<QuestionImportPanel competitionId={null} />);
    expect(screen.getByRole('button', { name: 'Preview import' })).toBeDisabled();
    expect(screen.getByText('No file selected.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    expect(previewQuestionImport).not.toHaveBeenCalled();
  });

  it('previews ALL rows incl invalid ones with per-row reasons, grouped by round; confirm disabled when invalid', async () => {
    const invalidRow = makeRow({
      rowNumber: 3,
      roundNumber: 1,
      round: 'ROUND_1',
      questionText: 'Broken row',
      valid: false,
      points: null,
      errors: [
        { rowNumber: 3, field: 'option_d', message: 'option_d is required' },
        { rowNumber: 3, field: 'difficulty', message: "Invalid difficulty 'EXTREME'; expected EASY, MEDIUM, or HARD" },
      ],
    });
    const invalidPreview = makePreview({
      valid: false,
      token: null,
      rowCount: 2,
      validRowCount: 1,
      invalidRowCount: 1,
      difficultyCounts: { EASY: 1, MEDIUM: 0, HARD: 0 },
      rows: [makeRow({ rowNumber: 2 }), invalidRow],
      roundGroups: [
        {
          ...emptyRoundGroup(1, 'ROUND_1'),
          rowCount: 2,
          validRowCount: 1,
          invalidRowCount: 1,
          easy: 1,
          rows: [makeRow({ rowNumber: 2 }), invalidRow],
        },
        emptyRoundGroup(2, 'ROUND_2'),
        emptyRoundGroup(3, 'ROUND_3'),
        emptyRoundGroup(4, 'ROUND_4'),
      ],
      errors: [
        { rowNumber: 3, field: 'option_d', message: 'option_d is required' },
        { rowNumber: 3, field: 'difficulty', message: "Invalid difficulty 'EXTREME'; expected EASY, MEDIUM, or HARD" },
      ],
    });
    vi.mocked(previewQuestionImport).mockResolvedValue(invalidPreview);
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));

    // group for ROUND_1 is rendered with both rows
    const roundSection = await screen.findByLabelText('ROUND_1');
    expect(roundSection).toBeInTheDocument();
    expect(screen.getByTestId('import-row-ROUND_1-2')).toBeInTheDocument();
    expect(screen.getByTestId('import-row-ROUND_1-3')).toBeInTheDocument();
    expect(screen.getByTestId('import-row-ROUND_1-3')).toHaveAttribute('data-valid', 'false');
    // per-row reasons
    bodyContains("option_d is required");
    bodyContains("Invalid difficulty 'EXTREME'");
    // invalid summary
    expect(screen.getByText('INVALID')).toBeInTheDocument();
    expect(screen.getByText('Valid: 1')).toBeInTheDocument();
    bodyContains('invalid rows are not silently skipped');
    // empty rounds still shown (each renders its own "no questions" paragraph)
    expect(screen.getByText('ROUND_2')).toBeInTheDocument();
    expect(screen.getAllByText('No questions target this round.')).toHaveLength(3);
    // confirm disabled
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
  });

  it('typesets math in import preview questions and options without altering row content', async () => {
    const mathRow = makeRow({
      questionText: 'If $f(x)=x^2$, find $f(3)$.',
      options: ['$3$', '$6$', '$9$', '$12$'],
    });
    vi.mocked(previewQuestionImport).mockResolvedValueOnce(makePreview({
      roundGroups: [
        { ...emptyRoundGroup(1, 'ROUND_1'), rowCount: 1, validRowCount: 1, easy: 1, rows: [mathRow] },
        emptyRoundGroup(2, 'ROUND_2'),
        emptyRoundGroup(3, 'ROUND_3'),
        emptyRoundGroup(4, 'ROUND_4'),
      ],
      rows: [mathRow],
    }));
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    const row = await screen.findByTestId('import-row-ROUND_1-2');
    expect(row.querySelectorAll('.katex')).toHaveLength(6);
  });

  it('confirmation only enabled for fully valid preview; confirms + refreshes + DRAFT note with round summary', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview());
    vi.mocked(confirmQuestionImport).mockResolvedValue({
      imported: true,
      importedCount: 36,
      totalRowCount: 36,
      createdQuestionIds: ['q-1', 'q-2'],
      importedByRound: { 1: 9, 2: 9, 3: 9, 4: 9 },
    });
    const onImported = vi.fn();
    render(<QuestionImportPanel competitionId="c1" onImported={onImported} />);
    const file = selectFile();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    // valid preview
    expect(screen.getByText('VALID')).toBeInTheDocument();
    const confirmButton = screen.getByRole('button', { name: 'Confirm import' });
    expect(confirmButton).toBeEnabled();

    fireEvent.click(confirmButton);

    await waitFor(() => expect(confirmQuestionImport).toHaveBeenCalledWith('c1', file, 'token-123'));
    bodyContains('Imported 36 questions as DRAFT');
    bodyContains('ROUND_1: 9 questions');
    bodyContains('ROUND_4: 9 questions');
    bodyContains('No rows were skipped');
    bodyContains('Verify each question and mark it READY');
    expect(onImported).toHaveBeenCalledTimes(1);
  });

  it('shows server-side per-row errors from a rejected confirmation', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview());
    vi.mocked(confirmQuestionImport).mockRejectedValue(new ApiRequestError({
      status: 400,
      kind: 'http',
      code: 'INVALID_REQUEST',
      message: 'Invalid CSV file',
      details: [{ rowNumber: 5, field: 'correct_answer', message: 'correct_answer is required' }],
    }));
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    const confirmButton = screen.getByRole('button', { name: 'Confirm import' });
    await waitFor(() => expect(confirmButton).toBeEnabled());
    fireEvent.click(confirmButton);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Import could not be confirmed');
    expect(alert).toHaveTextContent('Row 5 correct_answer: correct_answer is required');
  });

  it('shows preview request errors', async () => {
    vi.mocked(previewQuestionImport).mockRejectedValue(new ApiRequestError({
      status: 400, kind: 'http', code: 'INVALID_REQUEST', message: 'Only .xlsx or .csv files are supported', details: [],
    }));
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(bodyContains("Only .xlsx or .csv files are supported")).toBeTruthy());
  });

  it('content type + difficulty + points + status + explanation + image rendering per row', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview({
      roundGroups: [
        {
          ...emptyRoundGroup(1, 'ROUND_1'),
          rowCount: 1, validRowCount: 1, easy: 1,
          rows: [makeRow({
            difficulty: 'HARD',
            contentFormat: 'LATEX',
            points: 200,
            explanation: 'Show your work',
            imageUrl: 'https://example.test/img.png',
            imageAltText: 'diagram',
            optionImageUrls: ['https://example.test/a.png', '', '', ''],
          })],
        },
        emptyRoundGroup(2, 'ROUND_2'),
        emptyRoundGroup(3, 'ROUND_3'),
        emptyRoundGroup(4, 'ROUND_4'),
      ],
      rows: [makeRow({
        difficulty: 'HARD',
        contentFormat: 'LATEX',
        points: 200,
        explanation: 'Show your work',
        imageUrl: 'https://example.test/img.png',
        imageAltText: 'diagram',
        optionImageUrls: ['https://example.test/a.png', '', '', ''],
      })],
      difficultyCounts: { EASY: 0, MEDIUM: 0, HARD: 1 },
    }));
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    const row = await screen.findByTestId('import-row-ROUND_1-2');
    expect(row).toBeInTheDocument();
    bodyContains('HARD');
    bodyContains('LATEX');
    bodyContains('200');
    bodyContains('DRAFT');
    bodyContains('Show your work');
    bodyContains('https://example.test/img.png');
    bodyContains('https://example.test/a.png');
    bodyContains('diagram');
    bodyContains('B. 4');
  });

  it('rows with an invalid round value are listed separately and not imported', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview({
      valid: false,
      token: null,
      rowCount: 1,
      validRowCount: 0,
      invalidRowCount: 1,
      roundGroups: [
        emptyRoundGroup(1, 'ROUND_1'),
        emptyRoundGroup(2, 'ROUND_2'),
        emptyRoundGroup(3, 'ROUND_3'),
        emptyRoundGroup(4, 'ROUND_4'),
      ],
      rows: [makeRow({ rowNumber: 2, roundNumber: null, round: 'EXTREME', valid: false, errors: [
        { rowNumber: 2, field: 'round', message: "Invalid round 'EXTREME'; expected ROUND_1, ROUND_2, ROUND_3, or ROUND_4" },
      ] })],
      errors: [{ rowNumber: 2, field: 'round', message: "Invalid round 'EXTREME'; expected ROUND_1, ROUND_2, ROUND_3, or ROUND_4" }],
    }));
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));

    const invalidSection = await screen.findByLabelText('Rows with an invalid round value');
    expect(invalidSection).toBeInTheDocument();
    bodyContains("Invalid round 'EXTREME'");
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
  });

  it('expired/stale preview token shows a clear re-preview message, disables confirm, and allows previewing again', async () => {
    vi.mocked(previewQuestionImport)
      .mockResolvedValueOnce(makePreview({ token: 'expired-token' }))
      .mockResolvedValueOnce(makePreview({ token: 'fresh-token' }));
    vi.mocked(confirmQuestionImport)
      .mockRejectedValueOnce(new ApiRequestError({
        status: 400,
        kind: 'http',
        code: 'INVALID_PREVIEW_TOKEN',
        message: 'This preview is no longer valid or has expired. Preview the file again, then confirm the new preview.',
        details: [],
      }))
      .mockResolvedValueOnce({
        imported: true,
        importedCount: 36,
        totalRowCount: 36,
        createdQuestionIds: ['q-1'],
        importedByRound: { 1: 9, 2: 9, 3: 9, 4: 9 },
      });
    render(<QuestionImportPanel competitionId="c1" />);
    const file = selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Import could not be confirmed');
    expect(alert).toHaveTextContent('Preview the file again');
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
    expect(screen.queryByLabelText('Import preview result')).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    await waitFor(() => expect(confirmQuestionImport).toHaveBeenLastCalledWith('c1', file, 'fresh-token'));
  });

  it('a new preview replaces the previous token so confirm uses only the latest preview', async () => {
    vi.mocked(previewQuestionImport)
      .mockResolvedValueOnce(makePreview({ token: 'first-token' }))
      .mockResolvedValueOnce(makePreview({ token: 'second-token' }));
    vi.mocked(confirmQuestionImport).mockResolvedValue({
      imported: true,
      importedCount: 36,
      totalRowCount: 36,
      createdQuestionIds: ['q-1'],
      importedByRound: { 1: 9, 2: 9, 3: 9, 4: 9 },
    });
    render(<QuestionImportPanel competitionId="c1" />);
    const file = selectFile();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(previewQuestionImport).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    await waitFor(() => expect(confirmQuestionImport).toHaveBeenCalledWith('c1', file, 'second-token'));
    expect(confirmQuestionImport).not.toHaveBeenCalledWith('c1', file, 'first-token');
  });

  it('does not allow a rapid double-click to send two confirmation requests', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview({ token: 'single-use-token' }));
    let resolveConfirm!: (value: Awaited<ReturnType<typeof confirmQuestionImport>>) => void;
    const confirmPromise = new Promise<Awaited<ReturnType<typeof confirmQuestionImport>>>((resolve) => {
      resolveConfirm = resolve;
    });
    vi.mocked(confirmQuestionImport).mockReturnValue(confirmPromise);
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    const confirmButton = screen.getByRole('button', { name: 'Confirm import' });
    fireEvent.click(confirmButton);
    fireEvent.click(confirmButton);
    expect(confirmQuestionImport).toHaveBeenCalledTimes(1);

    resolveConfirm({
      imported: true,
      importedCount: 36,
      totalRowCount: 36,
      createdQuestionIds: ['q-1'],
      importedByRound: { 1: 9, 2: 9, 3: 9, 4: 9 },
    });
    await waitFor(() => expect(screen.getByText('Import completed')).toBeInTheDocument());
  });

  it('changing the selected file clears the old preview and disables confirm', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview({ token: 'old-file-token' }));
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile('first.csv');
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    selectFile('second.csv');
    expect(screen.queryByLabelText('Import preview result')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    expect(confirmQuestionImport).not.toHaveBeenCalled();
  });

  it('switching competition clears the old preview and requires a preview for the new competition', async () => {
    vi.mocked(previewQuestionImport)
      .mockResolvedValueOnce(makePreview({ token: 'c1-token' }))
      .mockResolvedValueOnce(makePreview({ token: 'c2-token' }));
    vi.mocked(confirmQuestionImport).mockResolvedValue({
      imported: true,
      importedCount: 36,
      totalRowCount: 36,
      createdQuestionIds: ['q-1'],
      importedByRound: { 1: 9, 2: 9, 3: 9, 4: 9 },
    });
    const { rerender } = render(<QuestionImportPanel competitionId="c1" />);
    const file = selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    rerender(<QuestionImportPanel competitionId="c2" />);
    expect(screen.queryByLabelText('Import preview result')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    expect(confirmQuestionImport).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(previewQuestionImport).toHaveBeenLastCalledWith('c2', file));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    await waitFor(() => expect(confirmQuestionImport).toHaveBeenCalledWith('c2', file, 'c2-token'));
  });

  it('shows a session-expired message when confirmation receives HTTP 401', async () => {
    vi.mocked(previewQuestionImport).mockResolvedValue(makePreview());
    vi.mocked(confirmQuestionImport).mockRejectedValue(new ApiRequestError({
      status: 401, kind: 'http', code: 'AUTHENTICATION_REQUIRED', message: 'Authentication required', details: [],
    }));
    render(<QuestionImportPanel competitionId="c1" />);
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Your session has expired. Sign in again to continue.');
  });

  it('a stale preview for a previously selected file cannot populate after a different file is chosen', async () => {
    let resolveFirst!: (value: QuestionImportPreviewResponse) => void;
    const firstPromise = new Promise<QuestionImportPreviewResponse>((resolve) => { resolveFirst = resolve; });
    vi.mocked(previewQuestionImport).mockReturnValue(firstPromise);
    render(<QuestionImportPanel competitionId="c1" />);
    const firstFile = new File(['x'], 'first.csv', { type: 'text/csv' });
    fireEvent.change(screen.getByLabelText('Question file (.xlsx or csv) - all 36 questions'), { target: { files: [firstFile] } });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(previewQuestionImport).toHaveBeenCalledWith('c1', firstFile));

    const secondFile = new File(['y'], 'second.csv', { type: 'text/csv' });
    fireEvent.change(screen.getByLabelText('Question file (.xlsx or csv) - all 36 questions'), { target: { files: [secondFile] } });
    resolveFirst(makePreview({ token: 'stale-token' }));
    await new Promise((resolve) => { setTimeout(resolve, 0); });

    expect(document.body.textContent).not.toContain('stale-token');
    expect(document.body.textContent).not.toContain('VALID');
    bodyContains('Upload one Excel');
  });
});
