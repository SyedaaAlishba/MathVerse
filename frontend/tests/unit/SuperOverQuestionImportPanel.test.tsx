import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { SuperOverQuestionImportPanel } from '../../src/components/admin/SuperOverQuestionImportPanel';
import {
  confirmSuperOverQuestionImport,
  previewSuperOverQuestionImport,
} from '../../src/api/questionApi';
import { ApiRequestError } from '../../src/api/httpClient';
import type {
  SuperOverQuestionImportPreviewResponse,
  SuperOverQuestionImportRowView,
} from '../../src/types/api';

vi.mock('../../src/api/questionApi', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../src/api/questionApi')>();
  return {
    ...actual,
    previewSuperOverQuestionImport: vi.fn(),
    confirmSuperOverQuestionImport: vi.fn(),
    superOverQuestionImportTemplateUrl: vi.fn(() => 'http://localhost/api/v1/admin/super-over/questions/import/template'),
  };
});

function makeRow(overrides: Partial<SuperOverQuestionImportRowView> = {}): SuperOverQuestionImportRowView {
  return {
    rowNumber: 2,
    questionText: 'What is 2 + 2?',
    options: ['3', '4', '5', '6'],
    correctAnswer: 'B',
    contentFormat: 'PLAIN_TEXT',
    explanation: '',
    imageUrl: '',
    imageAltText: '',
    optionImageUrls: ['', '', '', ''],
    points: 0,
    status: 'DRAFT',
    valid: true,
    errors: [],
    ...overrides,
  };
}

function makePreview(overrides: Partial<SuperOverQuestionImportPreviewResponse> = {}): SuperOverQuestionImportPreviewResponse {
  const row = makeRow();
  return {
    fileHash: 'hash',
    token: 'token-123',
    expiresAt: '2026-12-12T00:00:00Z',
    rowCount: 5,
    validRowCount: 5,
    invalidRowCount: 0,
    valid: true,
    rows: [row, makeRow({ rowNumber: 3 }), makeRow({ rowNumber: 4 }), makeRow({ rowNumber: 5 }), makeRow({ rowNumber: 6 })],
    errors: [],
    ...overrides,
  };
}

function selectFile(name = 'super.csv') {
  const file = new File(['question_text,option_a'], name, { type: 'text/csv' });
  fireEvent.change(screen.getByLabelText('Super Over question file (.xlsx or csv) - exactly 5 questions'), {
    target: { files: [file] },
  });
  return file;
}

function bodyContains(text: string) {
  return expect(document.body.textContent).toContain(text);
}

describe('SuperOverQuestionImportPanel', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('renders import title, format docs, file input, accepted types, and template link', async () => {
    vi.mocked(previewSuperOverQuestionImport).mockResolvedValue(makePreview());
    render(<SuperOverQuestionImportPanel />);
    expect(screen.getByText('Super Over CSV Import')).toBeInTheDocument();
    expect(screen.getByText(/Exactly five Super Over questions per import/)).toBeInTheDocument();
    expect(screen.getByLabelText('Super Over question file (.xlsx or csv) - exactly 5 questions')).toHaveAttribute(
      'accept',
      expect.stringContaining('.xlsx'),
    );
    expect(screen.getByLabelText('Super Over question file (.xlsx or csv) - exactly 5 questions')).toHaveAttribute(
      'accept',
      expect.stringContaining('.csv'),
    );
    expect(screen.getByRole('link', { name: 'Download sample Excel template' })).toBeInTheDocument();
    bodyContains('question_text, option_a, option_b, option_c, option_d, correct_answer, content_format');
    bodyContains('no round column and no MAIN scope');
    expect(screen.getByText('No file selected.')).toBeInTheDocument();
  });

  it('rejects unsupported file types without calling the API', () => {
    render(<SuperOverQuestionImportPanel />);
    const file = new File(['x'], 'super.txt', { type: 'text/plain' });
    fireEvent.change(screen.getByLabelText('Super Over question file (.xlsx or csv) - exactly 5 questions'), {
      target: { files: [file] },
    });
    expect(screen.getByText('Choose a .xlsx (Excel) or .csv file.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    expect(previewSuperOverQuestionImport).not.toHaveBeenCalled();
  });

  it('disables preview when no file is selected', () => {
    render(<SuperOverQuestionImportPanel />);
    expect(screen.getByRole('button', { name: 'Preview import' })).toBeDisabled();
    expect(screen.getByText('No file selected.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    expect(previewSuperOverQuestionImport).not.toHaveBeenCalled();
  });

  it('accepts .xlsx and .csv files', async () => {
    vi.mocked(previewSuperOverQuestionImport).mockResolvedValue(makePreview());
    render(<SuperOverQuestionImportPanel />);

    const xlsx = new File(['x'], 'super.xlsx', { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
    fireEvent.change(screen.getByLabelText('Super Over question file (.xlsx or csv) - exactly 5 questions'), {
      target: { files: [xlsx] },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(previewSuperOverQuestionImport).toHaveBeenCalledWith(xlsx));
  });

  it('previews all rows incl invalid ones with per-row reasons; confirm disabled when invalid', async () => {
    const invalidRow = makeRow({
      rowNumber: 3,
      questionText: 'Broken row',
      valid: false,
      errors: [
        { rowNumber: 3, field: 'option_d', message: 'option_d is required' },
        { rowNumber: 3, field: 'content_format', message: "Invalid content type 'EXTREME'; expected PLAIN_TEXT, MARKDOWN, or LATEX" },
      ],
    });
    const invalidPreview = makePreview({
      valid: false,
      token: null,
      rowCount: 5,
      validRowCount: 4,
      invalidRowCount: 1,
      rows: [makeRow({ rowNumber: 2 }), invalidRow, makeRow({ rowNumber: 4 }), makeRow({ rowNumber: 5 }), makeRow({ rowNumber: 6 })],
      errors: [
        { rowNumber: 3, field: 'option_d', message: 'option_d is required' },
        { rowNumber: 3, field: 'content_format', message: "Invalid content type 'EXTREME'; expected PLAIN_TEXT, MARKDOWN, or LATEX" },
      ],
    });
    vi.mocked(previewSuperOverQuestionImport).mockResolvedValue(invalidPreview);
    render(<SuperOverQuestionImportPanel />);
    selectFile();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));

    await waitFor(() => expect(screen.getByTestId('super-over-import-row-2')).toBeInTheDocument());
    expect(screen.getByTestId('super-over-import-row-3')).toBeInTheDocument();
    expect(screen.getByTestId('super-over-import-row-3')).toHaveAttribute('data-valid', 'false');
    bodyContains('option_d is required');
    bodyContains("Invalid content type 'EXTREME'");
    expect(screen.getByText('INVALID')).toBeInTheDocument();
    expect(screen.getByText('Valid: 4')).toBeInTheDocument();
    bodyContains('invalid rows are not silently skipped');
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
  });

  it('typesets math in import preview questions and options', async () => {
    const mathRow = makeRow({
      questionText: 'If $f(x)=x^2$, find $f(3)$.',
      options: ['$3$', '$6$', '$9$', '$12$'],
      contentFormat: 'LATEX',
    });
    vi.mocked(previewSuperOverQuestionImport).mockResolvedValueOnce(makePreview({ rows: [mathRow, makeRow({ rowNumber: 3 }), makeRow({ rowNumber: 4 }), makeRow({ rowNumber: 5 }), makeRow({ rowNumber: 6 })] }));
    render(<SuperOverQuestionImportPanel />);
    selectFile();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    const row = await screen.findByTestId('super-over-import-row-2');
    expect(row.querySelectorAll('.katex').length).toBeGreaterThanOrEqual(2);
  });

  it('confirmation only enabled for fully valid preview; confirms + refreshes', async () => {
    vi.mocked(previewSuperOverQuestionImport).mockResolvedValue(makePreview());
    vi.mocked(confirmSuperOverQuestionImport).mockResolvedValue({
      imported: true,
      importedCount: 5,
      totalRowCount: 5,
      createdQuestionIds: ['q-1', 'q-2', 'q-3', 'q-4', 'q-5'],
    });
    const onImported = vi.fn();
    render(<SuperOverQuestionImportPanel onImported={onImported} />);
    const file = selectFile();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    expect(screen.getByText('VALID')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));

    await waitFor(() => expect(confirmSuperOverQuestionImport).toHaveBeenCalledWith(file, 'token-123'));
    bodyContains('Imported 5 Super Over questions as DRAFT.');
    expect(onImported).toHaveBeenCalledTimes(1);
  });

  it('shows server-side per-row errors from a rejected confirmation', async () => {
    vi.mocked(previewSuperOverQuestionImport).mockResolvedValue(makePreview());
    vi.mocked(confirmSuperOverQuestionImport).mockRejectedValue(new ApiRequestError({
      status: 400,
      kind: 'http',
      code: 'INVALID_REQUEST',
      message: 'Invalid CSV file',
      details: [{ rowNumber: 5, field: 'correct_answer', message: 'correct_answer is required' }],
    }));
    render(<SuperOverQuestionImportPanel />);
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
    vi.mocked(previewSuperOverQuestionImport).mockRejectedValue(new ApiRequestError({
      status: 400, kind: 'http', code: 'INVALID_REQUEST', message: 'Only .xlsx or .csv files are supported', details: [],
    }));
    render(<SuperOverQuestionImportPanel />);
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(bodyContains("Only .xlsx or .csv files are supported")).toBeTruthy());
  });

  it('expired preview token shows a clear re-preview message, disables confirm, and allows previewing again', async () => {
    vi.mocked(previewSuperOverQuestionImport)
      .mockResolvedValueOnce(makePreview({ token: 'expired-token' }))
      .mockResolvedValueOnce(makePreview({ token: 'fresh-token' }));
    vi.mocked(confirmSuperOverQuestionImport)
      .mockRejectedValueOnce(new ApiRequestError({
        status: 400,
        kind: 'http',
        code: 'INVALID_PREVIEW_TOKEN',
        message: 'Preview the file again',
        details: [],
      }))
      .mockResolvedValueOnce({ imported: true, importedCount: 5, totalRowCount: 5, createdQuestionIds: ['q-1'] });
    render(<SuperOverQuestionImportPanel />);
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
    await waitFor(() => expect(confirmSuperOverQuestionImport).toHaveBeenLastCalledWith(file, 'fresh-token'));
  });

  it('does not allow a rapid double-click to send two confirmation requests', async () => {
    vi.mocked(previewSuperOverQuestionImport).mockResolvedValue(makePreview({ token: 'single-use-token' }));
    let resolveConfirm!: (value: Awaited<ReturnType<typeof confirmSuperOverQuestionImport>>) => void;
    const confirmPromise = new Promise<Awaited<ReturnType<typeof confirmSuperOverQuestionImport>>>((resolve) => {
      resolveConfirm = resolve;
    });
    vi.mocked(confirmSuperOverQuestionImport).mockReturnValue(confirmPromise);
    render(<SuperOverQuestionImportPanel />);
    selectFile();
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    const confirmButton = screen.getByRole('button', { name: 'Confirm import' });
    fireEvent.click(confirmButton);
    fireEvent.click(confirmButton);
    expect(confirmSuperOverQuestionImport).toHaveBeenCalledTimes(1);

    resolveConfirm({ imported: true, importedCount: 5, totalRowCount: 5, createdQuestionIds: ['q-1'] });
    await waitFor(() => expect(screen.getByText('Import completed')).toBeInTheDocument());
  });

  it('changing the selected file clears the old preview and disables confirm', async () => {
    vi.mocked(previewSuperOverQuestionImport).mockResolvedValue(makePreview({ token: 'old-file-token' }));
    render(<SuperOverQuestionImportPanel />);
    selectFile('first.csv');
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());

    selectFile('second.csv');
    expect(screen.queryByLabelText('Import preview result')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    expect(confirmSuperOverQuestionImport).not.toHaveBeenCalled();
  });
});
