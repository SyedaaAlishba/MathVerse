import { useEffect, useRef, useState, type ChangeEvent } from 'react';
import {
  confirmQuestionImport,
  isSupportedQuestionImportFile,
  previewQuestionImport,
  QUESTION_IMPORT_ACCEPT,
  questionImportTemplateUrl,
} from '../../api/questionApi';
import { normalizeError } from '../../api/httpClient';
import { QuestionText } from '../common/QuestionText';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import type { QuestionImportConfirmResponse, QuestionImportPreviewResponse } from '../../types/api';

// ---------------------------------------------------------------------------
// Bulk question import panel (Excel .xlsx / CSV), competition-wide.
// Admin uploads ONE file with all 36 questions. Each row carries a `round`
// column (ROUND_1 .. ROUND_4); questions are grouped and validated by round
// automatically - exactly 9 per round (3 EASY + 3 MEDIUM + 3 HARD) - and on
// confirmation are imported as DRAFT and assigned to their rounds. There is no
// per-round upload and no manual question selection or round-wise assignment.
// Nothing is published or started; no competition or round state changes during
// import. Admin verifies each question and marks it READY manually.
// ---------------------------------------------------------------------------

const OPTION_LABELS = ['A', 'B', 'C', 'D'] as const;
const DIFFICULTIES = ['EASY', 'MEDIUM', 'HARD'] as const;
const ROUNDS = ['ROUND_1', 'ROUND_2', 'ROUND_3', 'ROUND_4'] as const;

const REQUIRED_COLUMNS = [
  'round',
  'question_text',
  'option_a',
  'option_b',
  'option_c',
  'option_d',
  'correct_answer',
  'difficulty',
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
  if (normalized.status === 403) return 'You are not permitted to import questions.';
  if (normalized.code === 'INVALID_PREVIEW_TOKEN') return PREVIEW_TOKEN_RETRY_MESSAGE;
  if (normalized.status === 404) return 'The competition could not be found.';
  if (normalized.status === 400 || normalized.status === 409 || normalized.status === 422) {
    const details = normalized.details
      .map((detail) => {
        const rowPrefix = detail.rowNumber ? `Row ${detail.rowNumber} ` : '';
        const field = detail.field ? `${detail.field}: ` : '';
        return `${rowPrefix}${field}${detail.message}`.trim();
      })
      .join('; ');
    const base = normalized.message || `The import ${action} request was invalid.`;
    return details ? `${base}: ${details}` : base;
  }
  if (normalized.status === 503) return 'The service is temporarily unavailable. Please retry.';
  return normalized.message || `Unable to ${action} question import.`;
}

export interface QuestionImportPanelProps {
  competitionId: string | null;
  onImported?: () => void;
}

export function QuestionImportPanel({ competitionId, onImported }: QuestionImportPanelProps) {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<QuestionImportPreviewResponse | null>(null);
  const fileRef = useRef<File | null>(null);
  const competitionIdRef = useRef<string | null>(competitionId);
  const previewRequestVersionRef = useRef(0);
  const confirmRequestVersionRef = useRef(0);
  const confirmInFlightRef = useRef(false);
  fileRef.current = file;
  competitionIdRef.current = competitionId;
  const [previewLoading, setPreviewLoading] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [confirmLoading, setConfirmLoading] = useState(false);
  const [confirmError, setConfirmError] = useState<string | null>(null);
  const [confirmResult, setConfirmResult] = useState<QuestionImportConfirmResponse | null>(null);

  // Reset preview + results when the selected file changes.
  useEffect(() => {
    previewRequestVersionRef.current += 1; // invalidate any in-flight preview
    confirmRequestVersionRef.current += 1; // invalidate stale result rendering
    setPreview(null);
    setPreviewError(null);
    setConfirmError(null);
    setPreviewLoading(false);
    setConfirmLoading(false);
  }, [file]);

  // A preview token is bound to one competition; switching competitions must
  // discard the old preview (and any stale in-flight responses) so confirmation
  // always uses a preview issued for the current competition.
  useEffect(() => {
    previewRequestVersionRef.current += 1;
    confirmRequestVersionRef.current += 1;
    setPreview(null);
    setPreviewError(null);
    setConfirmError(null);
    setConfirmResult(null);
    setPreviewLoading(false);
    setConfirmLoading(false);
  }, [competitionId]);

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
    if (!isSupportedQuestionImportFile(selected.name)) {
      setFile(null);
      setPreviewError('Choose a .xlsx (Excel) or .csv file.');
      event.target.value = '';
      return;
    }
    setFile(selected);
    setPreviewError(null);
  }

  async function handlePreview() {
    if (!competitionId) {
      setPreviewError('No competition available. Create a competition first, then import its questions.');
      return;
    }
    if (!file) {
      setPreviewError('Select a .xlsx or .csv file before previewing.');
      return;
    }
    if (confirmInFlightRef.current) return;
    const requestFile = file;
    const requestCompetitionId = competitionId;
    const requestVersion = ++previewRequestVersionRef.current;
    const requestStillCurrent = () => (
      previewRequestVersionRef.current === requestVersion
      && fileRef.current === requestFile
      && competitionIdRef.current === requestCompetitionId
    );
    setPreview(null); // a new preview supersedes the old preview/token
    setPreviewLoading(true);
    setPreviewError(null);
    setConfirmError(null);
    setConfirmResult(null);
    try {
      const response = await previewQuestionImport(requestCompetitionId, requestFile);
      if (!requestStillCurrent()) return; // file/competition changed; discard stale preview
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
    if (!competitionId) {
      setConfirmError('No competition available. Create a competition first, then import its questions.');
      return;
    }
    if (!file || !preview?.token || !preview.valid) {
      setConfirmError('A valid preview is required before confirming import. Fix invalid rows and preview again.');
      return;
    }
    const requestFile = file;
    const requestCompetitionId = competitionId;
    const requestToken = preview.token;
    const requestVersion = ++confirmRequestVersionRef.current;
    const requestStillCurrent = () => (
      confirmRequestVersionRef.current === requestVersion
      && fileRef.current === requestFile
      && competitionIdRef.current === requestCompetitionId
    );
    confirmInFlightRef.current = true;
    setConfirmLoading(true);
    setConfirmError(null);
    try {
      const response = await confirmQuestionImport(requestCompetitionId, requestFile, requestToken);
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
        // Force a fresh preview instead of leaving a dead token confirmable.
        setPreview(null);
      }
      setConfirmError(importErrorMessage(normalized, 'confirm'));
    } finally {
      confirmInFlightRef.current = false;
      if (requestStillCurrent()) setConfirmLoading(false);
    }
  }

  const canConfirm = Boolean(
    competitionId && file && preview?.valid && preview.token && !previewLoading && !confirmLoading,
  );
  const difficultyCounts = preview?.difficultyCounts ?? {};
  const fileLevelErrors = (preview?.errors ?? []).filter(
    (e) => e.rowNumber === null || e.rowNumber === undefined || e.rowNumber < 2,
  );
  const ungroupedRows = (preview?.rows ?? []).filter((row) => row.roundNumber === null);

  const roundSummary = confirmResult?.importedByRound
    ? Object.entries(confirmResult.importedByRound)
      .map(([roundNumber, count]) => `ROUND_${roundNumber}: ${count} questions`)
      .join('; ')
    : '';

  return (
    <Card className="admin-q__panel admin-q__import" aria-labelledby="question-import-title">
      <div className="admin-q__panel-head">
        <div className="admin-q__import-heading">
          <h2 id="question-import-title" className="admin-q__panel-title">Excel / CSV Import</h2>
          <p className="admin-q__muted">Upload one Excel or CSV file containing all 36 questions.</p>
        </div>
        {competitionId ? (
          <p className="admin-q__muted admin-q__import-context" title={competitionId}>
            Competition: {competitionId}
          </p>
        ) : (
          <p className="admin-q__muted" role="status">No competition available yet.</p>
        )}
      </div>

      <div className="admin-q__format" aria-label="Import format">
        <div className="admin-q__format-item">
          <p className="admin-q__label">Required columns</p>
          <p className="admin-q__mono">{REQUIRED_COLUMNS.join(', ')}</p>
        </div>
        <div className="admin-q__format-item">
          <p className="admin-q__label">Optional columns</p>
          <p className="admin-q__mono">{OPTIONAL_COLUMNS.join(', ')}</p>
        </div>
      </div>

      <div className="admin-q__row">
        <div className="admin-q__field admin-q__field--full">
          <label className="admin-q__field-label" htmlFor="question-import-file">
            Question file (.xlsx or csv) - all 36 questions
          </label>
          <input
            id="question-import-file"
            ref={fileInputRef}
            className="admin-q__input"
            type="file"
            accept={QUESTION_IMPORT_ACCEPT}
            disabled={!competitionId || confirmLoading}
            onChange={handleFileChange}
            aria-label="Question file (.xlsx or .csv)"
          />
        </div>
      </div>

      <div className="admin-q__actions admin-q__import-actions">
        <Button
          type="button"
          variant="secondary"
          onClick={() => void handlePreview()}
          loading={previewLoading}
          disabled={!competitionId || !file || previewLoading || confirmLoading}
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
        {!file && <p className="admin-q__muted">No file selected.</p>}
        <a
          className="admin-q__template-link"
          href={questionImportTemplateUrl()}
          download="mathverse-question-import-template.xlsx"
        >
          Download sample Excel template
        </a>
      </div>

      {previewError && (
        <div className="admin-q__alert admin-q__alert--error" role="alert">
          <p className="admin-q__alert-title">Preview failed</p>
          <p className="admin-q__alert-text">{previewError}</p>
        </div>
      )}

      {confirmError && (
        <div className="admin-q__alert admin-q__alert--error" role="alert">
          <p className="admin-q__alert-title">Import could not be confirmed</p>
          <p className="admin-q__alert-text">{confirmError}</p>
        </div>
      )}

      {confirmResult && (
        <div className="admin-q__alert admin-q__alert--success" role="status">
          <p className="admin-q__alert-title">Import completed</p>
          <p className="admin-q__alert-text">
            {confirmResult.imported
              ? `Imported ${confirmResult.importedCount} question${confirmResult.importedCount === 1 ? '' : 's'} as ` +
                `DRAFT and assigned to rounds (${roundSummary}). No rows were skipped. Verify each question and ` +
                `mark it READY before starting rounds.`
              : 'The import request completed, but no questions were reported as imported.'}
          </p>
        </div>
      )}

      {preview && (
        <div className="admin-q__preview" aria-label="Import preview result">
          <div className="admin-q__preview-summary" role="group" aria-label="Preview summary">
            <span className={`admin-q__badge ${preview.valid ? 'admin-q__badge--ready' : 'admin-q__badge--draft'}`}>
              {preview.valid ? 'VALID' : 'INVALID'}
            </span>
            <span>Questions: {preview.rowCount}</span>
            <span>Valid: {preview.validRowCount}</span>
            <span>Invalid: {preview.invalidRowCount}</span>
            {DIFFICULTIES.map((d) => (
              <span key={d} className={`admin-q__chip admin-q__chip--${d.toLowerCase()}`}>
                {d}: {difficultyCounts[d] ?? 0}
              </span>
            ))}
          </div>

          {fileLevelErrors.length > 0 && (
            <div className="admin-q__alert admin-q__alert--error" role="alert">
              <p className="admin-q__alert-title">File-level problems</p>
              <ul className="admin-q__list" aria-label="File-level errors">
                {fileLevelErrors.map((e, index) => (
                  <li key={`${e.rowNumber ?? 'file'}-${e.field}-${index}`} className="admin-q__list-item">
                    {e.rowNumber ? `Row ${e.rowNumber} ` : ''}
                    {e.field ? `${e.field}: ` : ''}
                    {e.message}
                  </li>
                ))}
              </ul>
            </div>
          )}

          {preview.rows.length === 0 ? (
            <p className="admin-q__muted">No question rows were found in the file.</p>
          ) : (
            <>
              {ROUNDS.map((roundLabel) => {
                const group = preview.roundGroups.find((g) => g.round === roundLabel);
                if (!group) return null;
                return (
                  <section key={group.roundNumber} className="admin-q__round-group" aria-label={group.round}>
                    <div className="admin-q__round-group-head">
                      <h3 className="admin-q__round-group-title">{group.round}</h3>
                      <p className="admin-q__muted">
                        {group.validRowCount}/{group.rowCount} valid · {group.easy} EASY · {group.medium} MEDIUM · {group.hard} HARD
                      </p>
                    </div>
                    {group.rows.length === 0 ? (
                      <p className="admin-q__muted">No questions target this round.</p>
                    ) : (
                      <div className="admin-q__table-wrap">
                        <table className="admin-q__table" aria-label={`Import preview rows for ${group.round}`}>
                          <thead>
                            <tr>
                              <th scope="col">Row</th>
                              <th scope="col">Question</th>
                              <th scope="col">Options (A-D)</th>
                              <th scope="col">Correct</th>
                              <th scope="col">Difficulty</th>
                              <th scope="col">Content type</th>
                              <th scope="col">Points</th>
                              <th scope="col">Status</th>
                              <th scope="col">Explanation</th>
                              <th scope="col">Image URLs</th>
                              <th scope="col">Valid</th>
                              <th scope="col">Problems</th>
                            </tr>
                          </thead>
                          <tbody>
                            {group.rows.map((row) => (
                              <tr
                                key={row.rowNumber}
                                className={row.valid ? undefined : 'admin-q__row--invalid'}
                                data-testid={`import-row-${roundLabel}-${row.rowNumber}`}
                                data-valid={row.valid}
                              >
                                <td>{row.rowNumber}</td>
                                <td><QuestionText text={row.questionText} /></td>
                                <td>
                                  <ul className="admin-q__list">
                                    {OPTION_LABELS.map((label, index) => (
                                      <li key={label} className="admin-q__list-item">
                                        {label}. <QuestionText text={row.options[index] ?? ''} />
                                      </li>
                                    ))}
                                  </ul>
                                </td>
                                <td>{row.correctAnswer}</td>
                                <td>{row.difficulty}</td>
                                <td>{row.contentFormat}</td>
                                <td>{row.points ?? '-'}</td>
                                <td><span className="admin-q__badge admin-q__badge--draft">{row.status}</span></td>
                                <td>{row.explanation || '—'}</td>
                                <td>
                                  {[row.imageUrl, ...(row.optionImageUrls ?? []).filter(Boolean)]
                                    .filter(Boolean)
                                    .map((url) => <div key={url} className="admin-q__mono">{url}</div>)}
                                  {row.imageAltText ? <div className="admin-q__muted">{row.imageAltText}</div> : null}
                                </td>
                                <td>{row.valid ? 'Yes' : 'No'}</td>
                                <td>
                                  {row.errors.length === 0 ? (
                                    '—'
                                  ) : (
                                    <ul className="admin-q__list" aria-label={`Row ${row.rowNumber} problems`}>
                                      {row.errors.map((e, index) => (
                                        <li key={`${e.field}-${index}`} className="admin-q__list-item">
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
                  </section>
                );
              })}
              {ungroupedRows.length > 0 && (
                <section className="admin-q__round-group" aria-label="Rows with an invalid round value">
                  <div className="admin-q__round-group-head">
                    <h3 className="admin-q__round-group-title">Invalid round value</h3>
                    <p className="admin-q__muted">
                      These rows have a missing or invalid round column and cannot be assigned to a round.
                    </p>
                  </div>
                  <div className="admin-q__table-wrap">
                    <table className="admin-q__table" aria-label="Import preview rows with invalid round">
                      <thead>
                        <tr>
                          <th scope="col">Row</th>
                          <th scope="col">Question</th>
                          <th scope="col">round value</th>
                          <th scope="col">Problems</th>
                        </tr>
                      </thead>
                      <tbody>
                        {ungroupedRows.map((row) => (
                          <tr
                            key={row.rowNumber}
                            className="admin-q__row--invalid"
                            data-testid={`import-row-invalid-${row.rowNumber}`}
                            data-valid={row.valid}
                          >
                            <td>{row.rowNumber}</td>
                            <td><QuestionText text={row.questionText} /></td>
                            <td>{row.round}</td>
                            <td>
                              {row.errors.length === 0 ? (
                                '—'
                              ) : (
                                <ul className="admin-q__list" aria-label={`Row ${row.rowNumber} problems`}>
                                  {row.errors.map((e, index) => (
                                    <li key={`${e.field}-${index}`} className="admin-q__list-item">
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
                </section>
              )}
            </>
          )}

          {!preview.valid ? (
            <p className="admin-q__muted" role="status">
              Fix invalid rows and preview again. Confirmation requires a fully valid preview; invalid rows are
              not silently skipped.
            </p>
          ) : null}
        </div>
      )}
    </Card>
  );
}
