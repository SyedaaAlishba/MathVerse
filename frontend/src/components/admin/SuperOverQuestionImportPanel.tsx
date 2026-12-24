import { useEffect, useRef, useState, type ChangeEvent } from 'react';
import {
  confirmSuperOverQuestionImport,
  isSupportedSuperOverImportFile,
  previewSuperOverQuestionImport,
  SUPER_OVER_QUESTION_IMPORT_ACCEPT,
  superOverQuestionImportTemplateUrl,
} from '../../api/questionApi';
import { normalizeError } from '../../api/httpClient';
import { QuestionText } from '../common/QuestionText';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import type {
  SuperOverQuestionImportConfirmResponse,
  SuperOverQuestionImportPreviewResponse,
} from '../../types/api';

// ---------------------------------------------------------------------------
// Bulk Super Over question import panel (Excel .xlsx / CSV).
// Separate from the competition-wide MAIN import: no round column, no MAIN
// scope - every row is SUPER_OVER / HARD / 0 points, exactly five questions per
// completed import. Upload -> preview (every row valid or invalid) -> confirm.
// Confirmed questions are created as DRAFT; the Admin marks them READY before
// they can be published one or two at a time. Nothing is published or started.
// ---------------------------------------------------------------------------

const OPTION_LABELS = ['A', 'B', 'C', 'D'] as const;
const REQUIRED_COLUMNS = [
  'question_text',
  'option_a',
  'option_b',
  'option_c',
  'option_d',
  'correct_answer',
  'content_format',
];
const OPTIONAL_COLUMNS = [
  'explanation',
  'image_url',
  'image_alt_text',
  'option_a_image_url',
  'option_b_image_url',
  'option_c_image_url',
  'option_d_image_url',
];
const PREVIEW_TOKEN_RETRY_MESSAGE =
  'This preview is no longer valid or has expired. Preview the file again, then confirm the new preview.';

function importErrorMessage(error: unknown, action: 'preview' | 'confirm'): string {
  const normalized = normalizeError(error);
  if (normalized.kind === 'network') {
    return `Unable to connect to the server while ${action === 'preview' ? 'previewing' : 'confirming'} the import.`;
  }
  if (normalized.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (normalized.status === 403) return 'You are not permitted to import Super Over questions.';
  if (normalized.code === 'INVALID_PREVIEW_TOKEN') return PREVIEW_TOKEN_RETRY_MESSAGE;
  if (normalized.status === 400 || normalized.status === 409 || normalized.status === 422) {
    const details = normalized.details
      .map((detail) => {
        const rowPrefix = detail.rowNumber ? `Row ${detail.rowNumber} ` : '';
        const field = detail.field ? `${detail.field}: ` : '';
        return `${rowPrefix}${field}${detail.message}`.trim();
      })
      .join('; ');
    const base = normalized.message || `The Super Over import ${action} request was invalid.`;
    return details ? `${base}: ${details}` : base;
  }
  if (normalized.status === 503) return 'The service is temporarily unavailable. Please retry.';
  return normalized.message || `Unable to ${action} Super Over question import.`;
}

export interface SuperOverQuestionImportPanelProps {
  onImported?: () => void;
}

export function SuperOverQuestionImportPanel({ onImported }: SuperOverQuestionImportPanelProps) {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<SuperOverQuestionImportPreviewResponse | null>(null);
  const fileRef = useRef<File | null>(null);
  const previewRequestVersionRef = useRef(0);
  const confirmRequestVersionRef = useRef(0);
  const confirmInFlightRef = useRef(false);
  fileRef.current = file;

  const [previewLoading, setPreviewLoading] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [confirmLoading, setConfirmLoading] = useState(false);
  const [confirmError, setConfirmError] = useState<string | null>(null);
  const [confirmResult, setConfirmResult] = useState<SuperOverQuestionImportConfirmResponse | null>(null);

  // Reset preview + results when the selected file changes.
  useEffect(() => {
    previewRequestVersionRef.current += 1;
    confirmRequestVersionRef.current += 1;
    setPreview(null);
    setPreviewError(null);
    setConfirmError(null);
    setPreviewLoading(false);
    setConfirmLoading(false);
  }, [file]);

  function handleFileChange(event: ChangeEvent<HTMLInputElement>) {
    const selected = event.target.files?.[0] ?? null;
    previewRequestVersionRef.current += 1;
    confirmRequestVersionRef.current += 1;
    setPreviewLoading(false);
    setConfirmError(null);
    setConfirmResult(null);
    setPreview(null);
    if (!selected) {
      setFile(null);
      setPreviewError(null);
      return;
    }
    if (!isSupportedSuperOverImportFile(selected.name)) {
      setFile(null);
      setPreviewError('Choose a .xlsx (Excel) or .csv file.');
      event.target.value = '';
      return;
    }
    setFile(selected);
    setPreviewError(null);
  }

  async function handlePreview() {
    if (!file) {
      setPreviewError('Select a .xlsx or .csv file before previewing.');
      return;
    }
    if (confirmInFlightRef.current) return;
    const requestFile = file;
    const requestVersion = ++previewRequestVersionRef.current;
    const requestStillCurrent = () => (
      previewRequestVersionRef.current === requestVersion
      && fileRef.current === requestFile
    );
    setPreview(null); // a new preview supersedes the old preview/token
    setPreviewLoading(true);
    setPreviewError(null);
    setConfirmError(null);
    setConfirmResult(null);
    try {
      const response = await previewSuperOverQuestionImport(requestFile);
      if (!requestStillCurrent()) return; // file changed; discard stale preview
      setPreview(response);
    } catch (err) {
      if (!requestStillCurrent()) return;
      setPreview(null);
      setPreviewError(importErrorMessage(err, 'preview'));
    } finally {
      if (requestStillCurrent()) setPreviewLoading(false);
    }
  }

  async function handleConfirmImport() {
    if (confirmInFlightRef.current) return;
    if (!file || !preview?.token || !preview.valid) {
      setConfirmError('A valid preview is required before confirming import. Fix invalid rows and preview again.');
      return;
    }
    const requestFile = file;
    const requestToken = preview.token;
    const requestVersion = ++confirmRequestVersionRef.current;
    const requestStillCurrent = () => (
      confirmRequestVersionRef.current === requestVersion
      && fileRef.current === requestFile
    );
    confirmInFlightRef.current = true;
    setConfirmLoading(true);
    setConfirmError(null);
    try {
      const response = await confirmSuperOverQuestionImport(requestFile, requestToken);
      if (!requestStillCurrent()) return; // never apply stale confirmation output
      setConfirmResult(response);
      setPreview(null);
      setFile(null);
      if (fileInputRef.current) fileInputRef.current.value = '';
      onImported?.();
    } catch (err) {
      if (!requestStillCurrent()) return;
      const normalized = normalizeError(err);
      if (normalized.code === 'INVALID_PREVIEW_TOKEN') {
        setPreview(null);
      }
      setConfirmError(importErrorMessage(normalized, 'confirm'));
    } finally {
      confirmInFlightRef.current = false;
      if (requestStillCurrent()) setConfirmLoading(false);
    }
  }

  const canConfirm = Boolean(
    file && preview?.valid && preview.token && !previewLoading && !confirmLoading,
  );
  const fileLevelErrors = (preview?.errors ?? []).filter(
    (e) => e.rowNumber === null || e.rowNumber === undefined || e.rowNumber < 2,
  );

  const confirmResultSummary = confirmResult?.imported
    ? `Imported ${confirmResult.importedCount} Super Over question${confirmResult.importedCount === 1 ? '' : 's'} as DRAFT.`
    : 'The import request completed, but no questions were reported as imported.';

  return (
    <Card className="admin-so__import-panel" aria-labelledby="super-over-import-title">
      <div className="admin-so__import-panel-head">
        <div className="admin-so__import-heading">
          <h2 id="super-over-import-title" className="admin-so__import-panel-title">Super Over CSV Import</h2>
          <p className="admin-so__import-muted">
            Exactly five Super Over questions per import. Every row is HARD, zero-points, SUPER_OVER scope; there is
            no round column and no MAIN scope. Questions are imported as DRAFT - mark them READY before publishing.
          </p>
        </div>
      </div>

      <div className="admin-so__import-format" aria-label="Import format">
        <div className="admin-so__import-format-item">
          <p className="admin-so__import-label">Required columns</p>
          <p className="admin-so__import-mono">{REQUIRED_COLUMNS.join(', ')}</p>
        </div>
        <div className="admin-so__import-format-item">
          <p className="admin-so__import-label">Optional columns</p>
          <p className="admin-so__import-mono">{OPTIONAL_COLUMNS.join(', ')}</p>
        </div>
      </div>

      <div className="admin-so__import-row">
        <div className="admin-so__import-field admin-so__import-field--full">
          <label className="admin-so__import-field-label" htmlFor="super-over-import-file">
            Super Over question file (.xlsx or csv) - exactly 5 questions
          </label>
          <input
            id="super-over-import-file"
            ref={fileInputRef}
            className="admin-so__import-input"
            type="file"
            accept={SUPER_OVER_QUESTION_IMPORT_ACCEPT}
            disabled={confirmLoading}
            onChange={handleFileChange}
            aria-label="Super Over question file (.xlsx or .csv)"
          />
        </div>
      </div>

      <div className="admin-so__import-actions admin-so__import-actions">
        <Button
          type="button"
          variant="secondary"
          onClick={() => void handlePreview()}
          loading={previewLoading}
          disabled={!file || previewLoading || confirmLoading}
        >
          Preview import
        </Button>
        <Button
          type="button"
          onClick={() => void handleConfirmImport()}
          loading={confirmLoading}
          disabled={!canConfirm}
        >
          Confirm import
        </Button>
        {!file && <p className="admin-so__import-muted">No file selected.</p>}
        <a
          className="admin-so__import-template-link"
          href={superOverQuestionImportTemplateUrl()}
          download="mathverse-super-over-question-import-template.xlsx"
        >
          Download sample Excel template
        </a>
      </div>

      {previewError && (
        <div className="admin-so__import-alert admin-so__import-alert--error" role="alert">
          <p className="admin-so__import-alert-title">Preview failed</p>
          <p className="admin-so__import-alert-text">{previewError}</p>
        </div>
      )}

      {confirmError && (
        <div className="admin-so__import-alert admin-so__import-alert--error" role="alert">
          <p className="admin-so__import-alert-title">Import could not be confirmed</p>
          <p className="admin-so__import-alert-text">{confirmError}</p>
        </div>
      )}

      {confirmResult && (
        <div className="admin-so__import-alert admin-so__import-alert--success" role="status">
          <p className="admin-so__import-alert-title">Import completed</p>
          <p className="admin-so__import-alert-text">{confirmResultSummary}</p>
        </div>
      )}

      {preview && (
        <div className="admin-so__import-preview" aria-label="Super Over import preview result">
          <div className="admin-so__import-preview-summary" role="group" aria-label="Preview summary">
            <span className={`admin-so__import-badge ${preview.valid ? 'admin-so__import-badge--ready' : 'admin-so__import-badge--draft'}`}>
              {preview.valid ? 'VALID' : 'INVALID'}
            </span>
            <span>Questions: {preview.rowCount}</span>
            <span>Valid: {preview.validRowCount}</span>
            <span>Invalid: {preview.invalidRowCount}</span>
          </div>

          {fileLevelErrors.length > 0 && (
            <div className="admin-so__import-alert admin-so__import-alert--error" role="alert">
              <p className="admin-so__import-alert-title">File-level problems</p>
              <ul className="admin-so__import-list" aria-label="Super Over import file-level errors">
                {fileLevelErrors.map((e, index) => (
                  <li key={`${e.rowNumber ?? 'file'}-${e.field}-${index}`} className="admin-so__import-list-item">
                    {e.rowNumber ? `Row ${e.rowNumber} ` : ''}
                    {e.field ? `${e.field}: ` : ''}
                    {e.message}
                  </li>
                ))}
              </ul>
            </div>
          )}

          {preview.rows.length === 0 ? (
            <p className="admin-so__import-muted">No question rows were found in the file.</p>
          ) : (
            <div className="admin-so__import-table-wrap">
              <table className="admin-so__import-table" aria-label="Super Over import preview rows">
                <thead>
                  <tr>
                    <th scope="col">Row</th>
                    <th scope="col">Question</th>
                    <th scope="col">Options (A-D)</th>
                    <th scope="col">Correct</th>
                    <th scope="col">Content type</th>
                    <th scope="col">Points</th>
                    <th scope="col">Status</th>
                    <th scope="col">Valid</th>
                    <th scope="col">Problems</th>
                  </tr>
                </thead>
                <tbody>
                  {preview.rows.map((row) => (
                    <tr
                      key={row.rowNumber}
                      className={row.valid ? undefined : 'admin-so__import-row--invalid'}
                      data-testid={`super-over-import-row-${row.rowNumber}`}
                      data-valid={row.valid}
                    >
                      <td>{row.rowNumber}</td>
                      <td><QuestionText text={row.questionText} /></td>
                      <td>
                        <ul className="admin-so__import-list">
                          {OPTION_LABELS.map((label, index) => (
                            <li key={label} className="admin-so__import-list-item">
                              {label}. <QuestionText text={row.options[index] ?? ''} />
                            </li>
                          ))}
                        </ul>
                      </td>
                      <td>{row.correctAnswer}</td>
                      <td>{row.contentFormat}</td>
                      <td>{row.points}</td>
                      <td><span className="admin-so__import-badge admin-so__import-badge--draft">{row.status}</span></td>
                      <td>{row.valid ? 'Yes' : 'No'}</td>
                      <td>
                        {row.errors.length === 0 ? (
                          '—'
                        ) : (
                          <ul className="admin-so__import-list" aria-label={`Row ${row.rowNumber} problems`}>
                            {row.errors.map((e, index) => (
                              <li key={`${e.field}-${index}`} className="admin-so__import-list-item">
                                {e.field ? `${e.field}: ` : ''}
                                {e.message}
                              </li>
                            ))}
                          </ul>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {!preview.valid ? (
            <p className="admin-so__import-muted" role="status">
              Fix invalid rows and preview again. Confirmation requires a fully valid preview; invalid rows are
              not silently skipped.
            </p>
          ) : null}
        </div>
      )}
    </Card>
  );
}
