import { useCallback, useEffect, useMemo, useState, type ChangeEvent, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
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
} from '../../api/questionApi';
import { listAdminRounds, startRound } from '../../api/competitionApi';
import { getAdminMonitoring } from '../../api/monitoringApi';
import { normalizeError } from '../../api/httpClient';
import { QuestionImportPanel } from '../../components/admin/QuestionImportPanel';
import { QuestionImage } from '../../components/common/QuestionImage';
import { QuestionText } from '../../components/common/QuestionText';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import type {
  AdminMonitoringResponse,
  AdminQuestionView,
  ContentFormat,
  OptionLabel,
  QuestionDifficulty,
  QuestionInput,
  QuestionOptionInput,
  QuestionScope,
  QuestionStatus,
  QuestionValidationResult,
  RoundStatusDto,
  SuperOverPreparedQuestionView,
} from '../../types/api';
import '../../styles/adminQuestions.css';

// ---------------------------------------------------------------------------
// Verified backend contracts (QuestionService / QuestionInput / AdminQuestionView)
// ---------------------------------------------------------------------------

const OPTION_LABELS: OptionLabel[] = ['A', 'B', 'C', 'D'];
const CONTENT_FORMATS: ContentFormat[] = ['PLAIN_TEXT', 'MARKDOWN', 'LATEX'];
const DIFFICULTIES: QuestionDifficulty[] = ['EASY', 'MEDIUM', 'HARD'];
const QUESTION_STATUSES: QuestionStatus[] = ['DRAFT', 'READY', 'PUBLISHED', 'ARCHIVED'];
const QUESTION_SCOPES: QuestionScope[] = ['MAIN', 'SUPER_OVER'];
const SCOPE_FILTERS: Array<'ALL' | QuestionScope> = ['ALL', ...QUESTION_SCOPES];
const STATUS_FILTERS: Array<'ALL' | QuestionStatus> = ['ALL', ...QUESTION_STATUSES];
const DIFFICULTY_FILTERS: Array<'ALL' | QuestionDifficulty> = ['ALL', ...DIFFICULTIES];

const MAX_IMAGE_BYTES = 5 * 1024 * 1024;
const ACCEPTED_IMAGE_TYPES = ['image/png', 'image/jpeg'];
const BACKEND_IMAGE_URL_PATTERN =
  /^\/api\/v1\/question-images\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Required points per difficulty for MAIN questions (QuestionService.validateQuestionInput). */
const POINTS_BY_DIFFICULTY: Record<QuestionDifficulty, number> = { EASY: 100, MEDIUM: 150, HARD: 200 };

const MAIN_ROUND_RULES_HINT =
  'Main rounds require exactly 9 READY MAIN questions: 3 EASY + 3 MEDIUM + 3 HARD. ' +
  'Every question needs 4 options (A-D), exactly 1 correct option, and correct points per difficulty.';

// ---------------------------------------------------------------------------
// Error formatting (existing httpClient error contract)
// ---------------------------------------------------------------------------

function errorMessage(error: unknown, fallback: string): string {
  const normalized = normalizeError(error);
  if (normalized.kind === 'network') return 'Unable to connect to the server. Check your connection and retry.';
  if (normalized.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (normalized.status === 403) return 'You are not permitted to manage questions.';
  if (normalized.status === 404) return normalized.message || 'The requested resource was not found.';
  if (normalized.status === 409) {
    const base = normalized.message || 'The action conflicts with the current question state.';
    const details = normalized.details
      .map((detail) => detail.field === 'reason' ? detail.message : `${detail.field}: ${detail.message}`)
      .join('; ');
    return details ? `${base}: ${details}` : base;
  }
  if (normalized.status === 400 || normalized.status === 422) {
    const details = normalized.details
      .map((detail) => `${detail.field}: ${detail.message}`)
      .join('; ');
    const base = normalized.message || 'The request was invalid.';
    return details ? `${base} (${details})` : base;
  }
  if (normalized.status === 503) return 'The service is temporarily unavailable. Please retry.';
  return normalized.message || fallback;
}

function formatTimestamp(value: string | null | undefined): string {
  if (!value) return '-';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

function statusBadgeClass(status: QuestionStatus): string {
  switch (status) {
    case 'READY': return 'admin-q__badge admin-q__badge--ready';
    case 'PUBLISHED': return 'admin-q__badge admin-q__badge--published';
    case 'ARCHIVED': return 'admin-q__badge admin-q__badge--archived';
    case 'DRAFT': return 'admin-q__badge admin-q__badge--draft';
    default: return 'admin-q__badge';
  }
}

function difficultyBadgeClass(difficulty: QuestionDifficulty | null | undefined): string {
  switch (difficulty) {
    case 'EASY': return 'admin-q__difficulty admin-q__difficulty--easy';
    case 'MEDIUM': return 'admin-q__difficulty admin-q__difficulty--medium';
    case 'HARD': return 'admin-q__difficulty admin-q__difficulty--hard';
    default: return 'admin-q__difficulty';
  }
}

// ---------------------------------------------------------------------------
// Form state + validation (mirrors verified backend QuestionInput checks)
// ---------------------------------------------------------------------------

interface OptionFormState {
  optionLabel: OptionLabel;
  optionText: string;
  contentFormat: ContentFormat;
  mediaUrl: string | null;
  mediaAltText: string | null;
  isCorrect: boolean;
}

interface QuestionFormState {
  questionText: string;
  contentFormat: ContentFormat;
  difficulty: QuestionDifficulty;
  pointsInput: string;
  mediaUrl: string;
  mediaAltText: string;
  options: OptionFormState[];
}

function makeBlankOptions(): OptionFormState[] {
  return OPTION_LABELS.map((label, index) => ({
    optionLabel: label,
    optionText: '',
    contentFormat: 'PLAIN_TEXT',
    mediaUrl: null,
    mediaAltText: null,
    isCorrect: index === 0,
  }));
}

function makeBlankForm(): QuestionFormState {
  return {
    questionText: '',
    contentFormat: 'PLAIN_TEXT',
    difficulty: 'EASY',
    pointsInput: String(POINTS_BY_DIFFICULTY.EASY),
    mediaUrl: '',
    mediaAltText: '',
    options: makeBlankOptions(),
  };
}

function formFromQuestion(question: AdminQuestionView): QuestionFormState {
  const difficulty: QuestionDifficulty = question.difficulty ?? 'EASY';
  return {
    questionText: question.questionText ?? '',
    contentFormat: question.contentFormat ?? 'PLAIN_TEXT',
    difficulty,
    pointsInput: String(question.points ?? POINTS_BY_DIFFICULTY[difficulty]),
    mediaUrl: question.mediaUrl ?? '',
    mediaAltText: question.mediaAltText ?? '',
    options: OPTION_LABELS.map((label) => {
      const existing = (question.options ?? []).find((opt) => opt.optionLabel === label);
      return {
        optionLabel: label,
        optionText: existing?.optionText ?? '',
        contentFormat: existing?.contentFormat ?? 'PLAIN_TEXT',
        mediaUrl: existing?.mediaUrl ?? null,
        mediaAltText: existing?.mediaAltText ?? null,
        isCorrect: existing?.isCorrect ?? false,
      };
    }),
  };
}

function isValidMediaUrl(value: string): boolean {
  const trimmed = value.trim();
  if (trimmed === '') return true;
  if (BACKEND_IMAGE_URL_PATTERN.test(trimmed)) return true;
  if (trimmed.length > 2048) return false;
  try {
    const parsed = new URL(trimmed);
    return (parsed.protocol === 'http:' || parsed.protocol === 'https:')
      && parsed.hostname !== ''
      && parsed.username === ''
      && parsed.password === '';
  } catch {
    return false;
  }
}

/** Validate every required field and option. Returns a list of human-readable errors (empty when valid). */
function validateQuestionForm(form: QuestionFormState, roundId: string | null): string[] {
  const errors: string[] = [];

  if (form.questionText.trim() === '') errors.push('Question text must not be blank.');

  // questionScope is always MAIN for this form; MAIN questions require a round.
  if (roundId === null || roundId === '') errors.push('Round selection is required for MAIN questions.');

  if (!form.contentFormat) errors.push('Content format is required.');

  if (!isValidMediaUrl(form.mediaUrl)) {
    errors.push('Image URL must be a valid HTTP(S) URL or uploaded image.');
  }
  if (form.mediaUrl.trim() !== '' && form.mediaUrl.trim().length > 2048) {
    errors.push('Image URL must not exceed 2048 characters.');
  }
  if (form.mediaAltText.length > 500) errors.push('Image description must not exceed 500 characters.');

  if (!form.difficulty) {
    errors.push('Difficulty is required.');
  }

  // Points: required, whole number, and correct value per difficulty for MAIN questions.
  if (form.pointsInput.trim() === '') {
    errors.push('Points are required.');
  } else {
    const points = Number(form.pointsInput);
    if (!Number.isFinite(points) || !Number.isInteger(points)) {
      errors.push('Points must be a whole number.');
    } else if (form.difficulty && points !== POINTS_BY_DIFFICULTY[form.difficulty]) {
      const expected = POINTS_BY_DIFFICULTY[form.difficulty];
      errors.push(`MAIN ${form.difficulty} question must have ${expected} points.`);
    }
  }

  // Options: exactly 4, labels A-D unique, non-blank text, content format, exactly one correct.
  const options = form.options ?? [];
  if (options.length !== 4) {
    errors.push(`Question must have exactly 4 options (found ${options.length}).`);
  }
  const seenLabels = new Set<string>();
  let correctCount = 0;
  for (const opt of options) {
    const label = opt.optionLabel ?? '?';
    if (!opt.optionLabel) {
      errors.push('Option label is required.');
    } else if (seenLabels.has(opt.optionLabel)) {
      errors.push(`Duplicate option label: ${opt.optionLabel}`);
    } else {
      seenLabels.add(opt.optionLabel);
    }
    if (!opt.optionText || opt.optionText.trim() === '') {
      errors.push(`Option ${label} text must not be blank.`);
    }
    if (!opt.contentFormat) {
      errors.push(`Option ${label} content format is required.`);
    }
    if (opt.isCorrect) correctCount += 1;
  }
  for (const label of OPTION_LABELS) {
    if (options.length === 4 && !seenLabels.has(label)) {
      errors.push(`Options must include label ${label}.`);
    }
  }
  if (correctCount !== 1) {
    errors.push(`Question must have exactly 1 correct option (found ${correctCount}).`);
  }

  return errors;
}

function nullIfBlank(value: string): string | null {
  const trimmed = value.trim();
  return trimmed === '' ? null : trimmed;
}

function toQuestionInput(form: QuestionFormState, roundId: string): QuestionInput {
  const options: QuestionOptionInput[] = form.options.map((opt) => ({
    optionLabel: opt.optionLabel,
    optionText: opt.optionText.trim(),
    contentFormat: opt.contentFormat,
    mediaUrl: opt.mediaUrl,
    mediaAltText: opt.mediaAltText,
    isCorrect: opt.isCorrect,
  }));
  return {
    roundId,
    questionScope: 'MAIN',
    questionText: form.questionText.trim(),
    contentFormat: form.contentFormat,
    mediaUrl: nullIfBlank(form.mediaUrl),
    mediaAltText: nullIfBlank(form.mediaAltText),
    difficulty: form.difficulty,
    points: Number(form.pointsInput),
    options,
  };
}

/** Local readiness checks mirroring backend markReady (4 options + exactly 1 correct). */
function markReadyBlockers(question: AdminQuestionView): string[] {
  const errors: string[] = [];
  const options = question.options ?? [];
  if (options.length !== 4) {
    errors.push(`Question must have exactly 4 options (found ${options.length}).`);
  } else {
    const correctCount = options.filter((o) => o.isCorrect).length;
    if (correctCount !== 1) {
      errors.push(`Question must have exactly 1 correct option (found ${correctCount}).`);
    }
    for (const opt of options) {
      if (!opt.optionText || opt.optionText.trim() === '') errors.push(`Option ${opt.optionLabel} text must not be blank.`);
      if (!opt.contentFormat) errors.push(`Option ${opt.optionLabel} content format is required.`);
      if (!opt.optionLabel) errors.push('Option label is required.');
    }
    for (const label of OPTION_LABELS) {
      if (!options.some((o) => o.optionLabel === label)) errors.push(`Options must include label ${label}.`);
    }
  }
  if (!question.questionText || question.questionText.trim() === '') errors.push('Question text must not be blank.');
  if (!question.contentFormat) errors.push('Content format is required.');
  if (!question.difficulty) errors.push('Difficulty is required.');
  if (question.points === null || question.points === undefined) errors.push('Points are required.');
  return errors;
}

// ---------------------------------------------------------------------------
// Question form (create + edit)
// ---------------------------------------------------------------------------

interface QuestionFormProps {
  mode: 'create' | 'edit';
  roundId: string;
  roundLabel: string;
  initialQuestion: AdminQuestionView | null;
  submitting: boolean;
  serverError: string | null;
  onCancel: () => void;
  onSubmit: (input: QuestionInput) => void;
}

function QuestionForm({
  mode,
  roundId,
  roundLabel,
  initialQuestion,
  submitting,
  serverError,
  onCancel,
  onSubmit,
}: QuestionFormProps) {
  const [form, setForm] = useState<QuestionFormState>(() =>
    initialQuestion ? formFromQuestion(initialQuestion) : makeBlankForm(),
  );
  const [formErrors, setFormErrors] = useState<string[]>([]);
  const [imageUploading, setImageUploading] = useState(false);
  const [imageUploadError, setImageUploadError] = useState<string | null>(null);

  const expectedPoints = POINTS_BY_DIFFICULTY[form.difficulty];

  function updateOption(index: number, patch: Partial<OptionFormState>) {
    setForm((prev) => ({
      ...prev,
      options: prev.options.map((o, i) => (i === index ? { ...o, ...patch } : o)),
    }));
  }

  function selectCorrect(label: OptionLabel) {
    setForm((prev) => ({
      ...prev,
      options: prev.options.map((o) => ({ ...o, isCorrect: o.optionLabel === label })),
    }));
  }

  function changeDifficulty(difficulty: QuestionDifficulty) {
    setForm((prev) => ({
      ...prev,
      difficulty,
      pointsInput: String(POINTS_BY_DIFFICULTY[difficulty]),
    }));
  }

  async function handleImageUpload(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;

    setImageUploadError(null);
    if (!ACCEPTED_IMAGE_TYPES.includes(file.type)) {
      setImageUploadError('Choose a PNG or JPEG image.');
      return;
    }
    if (file.size === 0 || file.size > MAX_IMAGE_BYTES) {
      setImageUploadError(file.size === 0 ? 'The selected image is empty.' : 'Image must not exceed 5 MB.');
      return;
    }

    setImageUploading(true);
    try {
      const uploaded = await uploadAdminQuestionImage(file);
      setForm((prev) => ({ ...prev, mediaUrl: uploaded.url }));
    } catch (err) {
      setImageUploadError(errorMessage(err, 'Unable to upload image.'));
    } finally {
      setImageUploading(false);
    }
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const errors = validateQuestionForm(form, roundId);
    setFormErrors(errors);
    if (errors.length > 0) return;
    onSubmit(toQuestionInput(form, roundId));
  }

  return (
    <Card className="admin-q__panel" aria-label={mode === 'create' ? 'Create question' : 'Edit question'}>
      <div className="admin-q__panel-head">
        <div>
          <p className="admin-q__label">{mode === 'create' ? 'New question' : 'Editing'}</p>
          <h2 className="admin-q__panel-title">{mode === 'create' ? 'Create question' : 'Edit question'}</h2>
        </div>
        <p className="admin-q__muted">Round: {roundLabel}</p>
      </div>

      <form className="admin-q__form" onSubmit={handleSubmit} noValidate>
        {(formErrors.length > 0 || imageUploadError || serverError) && (
          <div className="admin-q__alert admin-q__alert--error" role="alert">
            <p className="admin-q__alert-title">Unable to save question</p>
            {formErrors.length > 0 && (
              <ul className="admin-q__list" aria-label="Validation errors">
                {formErrors.map((error) => (
                  <li key={error} className="admin-q__list-item">{error}</li>
                ))}
              </ul>
            )}
            {imageUploadError && <p className="admin-q__alert-text">{imageUploadError}</p>}
            {serverError && <p className="admin-q__alert-text">{serverError}</p>}
          </div>
        )}

        <div className="admin-q__form-section">
          <h3 className="admin-q__subheading">Question</h3>
          <div className="admin-q__field admin-q__field--full">
            <label className="admin-q__field-label" htmlFor="question-text">Question text</label>
            <textarea
              id="question-text"
              className="admin-q__textarea"
              rows={3}
              value={form.questionText}
              required
              onChange={(e) => setForm((prev) => ({ ...prev, questionText: e.target.value }))}
            />
          </div>

          <div className="admin-q__field admin-q__field--full">
            <p className="admin-q__field-label">Question preview</p>
            <div className="admin-q__question-preview" aria-label="Question preview">
              {form.questionText.trim()
                ? <QuestionText text={form.questionText} />
                : <span className="admin-q__muted">Enter question text to preview how it will appear to participants.</span>}
            </div>
          </div>
        </div>

        <div className="admin-q__form-grid">
          <h3 className="admin-q__subheading admin-q__field--full">Settings</h3>
          <div className="admin-q__field">
            <label className="admin-q__field-label" htmlFor="question-format">Content format</label>
            <select
              id="question-format"
              className="admin-q__select"
              value={form.contentFormat}
              required
              onChange={(e) => setForm((prev) => ({ ...prev, contentFormat: e.target.value as ContentFormat }))}
            >
              {CONTENT_FORMATS.map((format) => (
                <option key={format} value={format}>{format}</option>
              ))}
            </select>
          </div>

          <div className="admin-q__field">
            <label className="admin-q__field-label" htmlFor="question-difficulty">Difficulty</label>
            <select
              id="question-difficulty"
              className="admin-q__select"
              value={form.difficulty}
              required
              onChange={(e) => changeDifficulty(e.target.value as QuestionDifficulty)}
            >
              {DIFFICULTIES.map((difficulty) => (
                <option key={difficulty} value={difficulty}>{difficulty}</option>
              ))}
            </select>
          </div>

          <div className="admin-q__field">
            <label className="admin-q__field-label" htmlFor="question-points">Points</label>
            <input
              id="question-points"
              className="admin-q__input"
              type="number"
              step={1}
              value={form.pointsInput}
              required
              onChange={(e) => setForm((prev) => ({ ...prev, pointsInput: e.target.value }))}
            />
            <p className="admin-q__muted">Required for {form.difficulty}: {expectedPoints} points.</p>
          </div>

          <h3 className="admin-q__subheading admin-q__field--full">Media (optional)</h3>
          <div className="admin-q__field admin-q__field--full">
            <label className="admin-q__field-label" htmlFor="question-media-url">Graph / image URL (optional)</label>
            <input
              id="question-media-url"
              className="admin-q__input"
              type="text"
              value={form.mediaUrl}
              maxLength={2048}
              placeholder="Upload an image below or enter a permanent HTTP(S) image URL"
              onChange={(e) => setForm((prev) => ({ ...prev, mediaUrl: e.target.value }))}
            />
            <p className="admin-q__muted">
              Attach a graph or diagram. Uploaded images are stored securely; local file paths cannot be used.
            </p>
          </div>

          <div className="admin-q__field admin-q__field--full">
            <label className="admin-q__field-label" htmlFor="question-image-file">Upload graph image (PNG or JPEG, up to 5 MB)</label>
            <input
              id="question-image-file"
              className="admin-q__input admin-q__image-input"
              type="file"
              accept=".png,.jpg,.jpeg,image/png,image/jpeg"
              disabled={submitting || imageUploading}
              onChange={(event) => void handleImageUpload(event)}
            />
            {imageUploading && <p className="admin-q__muted" role="status">Uploading image…</p>}
          </div>

          {form.mediaUrl && (
            <div className="admin-q__field admin-q__field--full">
              <div className="admin-q__image-preview-frame">
                <QuestionImage
                  className="admin-q__image-preview"
                  src={form.mediaUrl}
                  alt={form.mediaAltText || 'Question image preview'}
                />
              </div>
              <div className="admin-q__actions">
                <Button
                  type="button"
                  variant="ghost"
                  disabled={submitting || imageUploading}
                  onClick={() => setForm((prev) => ({ ...prev, mediaUrl: '' }))}
                >
                  Remove image
                </Button>
              </div>
            </div>
          )}

          <div className="admin-q__field admin-q__field--full">
            <label className="admin-q__field-label" htmlFor="question-media-alt">Image description / alt text (optional)</label>
            <input
              id="question-media-alt"
              className="admin-q__input"
              type="text"
              value={form.mediaAltText}
              maxLength={500}
              placeholder="e.g. Bar graph showing Friday sales higher than Monday"
              onChange={(e) => setForm((prev) => ({ ...prev, mediaAltText: e.target.value }))}
            />
            <p className="admin-q__muted">Helpful for accessibility and when an image cannot be displayed.</p>
          </div>
        </div>

        <hr className="admin-q__divider" />

        <div className="admin-q__subhead">
          <h3 className="admin-q__subheading">Options</h3>
          <span className="admin-q__muted">4 required · exactly 1 correct</span>
        </div>

        <div className="admin-q__options">
          {form.options.map((opt, index) => (
            <div key={opt.optionLabel} className="admin-q__option">
              <div className="admin-q__option-head">
                <span className="admin-q__option-label">Option {opt.optionLabel}</span>
                <label className="admin-q__check">
                  <input
                    type="radio"
                    name="correct-option"
                    checked={opt.isCorrect}
                    onChange={() => selectCorrect(opt.optionLabel)}
                    aria-label={`Mark option ${opt.optionLabel} correct`}
                  />
                  Correct
                </label>
              </div>
              <div className="admin-q__field">
                <label className="admin-q__field-label" htmlFor={`option-${opt.optionLabel}-text`}>
                  Option {opt.optionLabel} text
                </label>
                <input
                  id={`option-${opt.optionLabel}-text`}
                  className="admin-q__input"
                  type="text"
                  value={opt.optionText}
                  required
                  onChange={(e) => updateOption(index, { optionText: e.target.value })}
                />
              </div>
              <div className="admin-q__field">
                <label className="admin-q__field-label" htmlFor={`option-${opt.optionLabel}-format`}>
                  Option {opt.optionLabel} content format
                </label>
                <select
                  id={`option-${opt.optionLabel}-format`}
                  className="admin-q__select"
                  value={opt.contentFormat}
                  required
                  onChange={(e) => updateOption(index, { contentFormat: e.target.value as ContentFormat })}
                >
                  {CONTENT_FORMATS.map((format) => (
                    <option key={format} value={format}>{format}</option>
                  ))}
                </select>
              </div>
            </div>
          ))}
        </div>

        <div className="admin-q__actions">
          <Button type="submit" loading={submitting} disabled={submitting || imageUploading}>
            {mode === 'create' ? 'Create question' : 'Save changes'}
          </Button>
          <Button type="button" variant="secondary" onClick={onCancel} disabled={submitting || imageUploading}>
            Cancel
          </Button>
        </div>
      </form>
    </Card>
  );
}

// ---------------------------------------------------------------------------
// Admin Questions page
// ---------------------------------------------------------------------------

export function AdminQuestionsPage() {
  const [monitoring, setMonitoring] = useState<AdminMonitoringResponse | null>(null);
  const [rounds, setRounds] = useState<RoundStatusDto[]>([]);
  const [selectedRoundId, setSelectedRoundId] = useState<string | null>(null);
  const [competitionLoading, setCompetitionLoading] = useState(true);
  const [competitionError, setCompetitionError] = useState<string | null>(null);
  const [competitionNotFound, setCompetitionNotFound] = useState(false);

  const [questions, setQuestions] = useState<AdminQuestionView[]>([]);
  const [questionsLoading, setQuestionsLoading] = useState(false);
  const [questionsError, setQuestionsError] = useState<string | null>(null);
  const [selectedQuestionId, setSelectedQuestionId] = useState<string | null>(null);

  const [formMode, setFormMode] = useState<'closed' | 'create' | 'edit'>('closed');
  const [editingQuestion, setEditingQuestion] = useState<AdminQuestionView | null>(null);
  const [formSubmitting, setFormSubmitting] = useState(false);
  const [formServerError, setFormServerError] = useState<string | null>(null);

  const [actionPending, setActionPending] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const [validationResult, setValidationResult] = useState<QuestionValidationResult | null>(null);
  const [validationLoading, setValidationLoading] = useState(false);
  const [validationError, setValidationError] = useState<string | null>(null);

  const [superOverQuestions, setSuperOverQuestions] = useState<SuperOverPreparedQuestionView[]>([]);
  const [superOverLoading, setSuperOverLoading] = useState(true);
  const [superOverError, setSuperOverError] = useState<string | null>(null);
  const [superOverSelectedIds, setSuperOverSelectedIds] = useState<string[]>([]);
  const [superOverPublishing, setSuperOverPublishing] = useState(false);
  const [superOverPublishError, setSuperOverPublishError] = useState<string | null>(null);
  const [superOverSuccess, setSuperOverSuccess] = useState<string | null>(null);
  const [superOverValidationError, setSuperOverValidationError] = useState<string | null>(null);

  // Filters (client-side over the loaded round questions; backend remains authoritative)
  const [search, setSearch] = useState('');
  const [scopeFilter, setScopeFilter] = useState<'ALL' | QuestionScope>('ALL');
  const [statusFilter, setStatusFilter] = useState<'ALL' | QuestionStatus>('ALL');
  const [difficultyFilter, setDifficultyFilter] = useState<'ALL' | QuestionDifficulty>('ALL');

  // ------------------------------------------------------------------
  // Loading
  // ------------------------------------------------------------------

  const loadCompetition = useCallback(async () => {
    setCompetitionLoading(true);
    setCompetitionError(null);
    setCompetitionNotFound(false);
    try {
      const monitoringData = await getAdminMonitoring();
      setMonitoring(monitoringData);
      if (!monitoringData?.competitionId) {
        setRounds([]);
        setSelectedRoundId(null);
        setCompetitionNotFound(true);
        return;
      }
      const roundData = (await listAdminRounds(monitoringData.competitionId)) ?? [];
      const sorted = [...roundData].sort((a, b) => (a.roundNumber ?? 0) - (b.roundNumber ?? 0));
      setRounds(sorted);
      setSelectedRoundId((current) => {
        if (current && sorted.some((round) => round.roundId === current)) return current;
        return sorted[0]?.roundId ?? null;
      });
    } catch (err) {
      const normalized = normalizeError(err);
      setMonitoring(null);
      setRounds([]);
      setCompetitionNotFound(normalized.status === 404);
      setCompetitionError(errorMessage(normalized, 'Unable to load competition and rounds.'));
    } finally {
      setCompetitionLoading(false);
    }
  }, []);

  const loadQuestions = useCallback(async (roundId: string) => {
    setQuestionsLoading(true);
    setQuestionsError(null);
    try {
      const data = await getAdminRoundQuestions(roundId);
      setQuestions(data ?? []);
      setSelectedQuestionId((current) =>
        current && (data ?? []).some((q) => q.id === current) ? current : null,
      );
    } catch (err) {
      setQuestionsError(errorMessage(err, 'Unable to load questions.'));
      setQuestions([]);
    } finally {
      setQuestionsLoading(false);
    }
  }, []);

  const loadSuperOver = useCallback(async () => {
    setSuperOverLoading(true);
    setSuperOverError(null);
    try {
      const prepared = (await getPreparedSuperOverQuestions()) ?? [];
      setSuperOverQuestions(prepared);
      const availableIds = new Set(prepared.map((q) => q.id));
      setSuperOverSelectedIds((current) => current.filter((id) => availableIds.has(id)));
    } catch (err) {
      setSuperOverError(errorMessage(err, 'Unable to load prepared Super Over questions.'));
      setSuperOverQuestions([]);
    } finally {
      setSuperOverLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadCompetition();
  }, [loadCompetition]);

  useEffect(() => {
    void loadSuperOver();
  }, [loadSuperOver]);

  useEffect(() => {
    if (selectedRoundId) {
      void loadQuestions(selectedRoundId);
    } else {
      setQuestions([]);
      setSelectedQuestionId(null);
    }
  }, [selectedRoundId, loadQuestions]);

  useEffect(() => {
    setValidationResult(null);
    setValidationError(null);
  }, [selectedRoundId]);

  // ------------------------------------------------------------------
  // Derived
  // ------------------------------------------------------------------

  const selectedRound = rounds.find((round) => round.roundId === selectedRoundId) ?? null;
  const selectedQuestion = questions.find((q) => q.id === selectedQuestionId) ?? null;

  const roundLabel = selectedRound
    ? `Round ${selectedRound.roundNumber} - ${selectedRound.roundName}`
    : 'No round selected';

  const filteredQuestions = useMemo(() => {
    const query = search.trim().toLowerCase();
    return questions.filter((q) => {
      if (query !== '') {
        const inText = (q.questionText ?? '').toLowerCase().includes(query);
        const inOptions = (q.options ?? []).some((o) => (o.optionText ?? '').toLowerCase().includes(query));
        const inId = (q.id ?? '').toLowerCase().includes(query);
        if (!inText && !inOptions && !inId) return false;
      }
      if (scopeFilter !== 'ALL' && q.questionScope !== scopeFilter) return false;
      if (statusFilter !== 'ALL' && q.status !== statusFilter) return false;
      if (difficultyFilter !== 'ALL' && q.difficulty !== difficultyFilter) return false;
      return true;
    });
  }, [questions, search, scopeFilter, statusFilter, difficultyFilter]);

  const filtersActive = search !== '' || scopeFilter !== 'ALL' || statusFilter !== 'ALL' || difficultyFilter !== 'ALL';

  const questionSummary = useMemo(() => {
    const byDifficulty: Record<QuestionDifficulty, number> = { EASY: 0, MEDIUM: 0, HARD: 0 };
    let draft = 0;
    let ready = 0;
    for (const question of filteredQuestions) {
      if (question.difficulty) byDifficulty[question.difficulty] += 1;
      if (question.status === 'DRAFT') draft += 1;
      if (question.status === 'READY') ready += 1;
    }
    return { byDifficulty, draft, ready };
  }, [filteredQuestions]);

  // ------------------------------------------------------------------
  // Question lifecycle actions
  // ------------------------------------------------------------------

  function clearFeedback() {
    setActionError(null);
    setActionSuccess(null);
  }

  async function refreshQuestions() {
    if (selectedRoundId) await loadQuestions(selectedRoundId);
  }

  async function handleFormSubmit(input: QuestionInput) {
    if (formSubmitting) return;
    setFormSubmitting(true);
    setFormServerError(null);
    clearFeedback();
    try {
      if (formMode === 'edit' && editingQuestion) {
        await updateAdminQuestion(editingQuestion.id, input);
        setActionSuccess('Question updated. Any previous READY status was reset to DRAFT; re-validate options and mark READY again.');
        setSelectedQuestionId(editingQuestion.id);
      } else {
        if (!selectedRoundId) {
          setFormServerError('Round selection is required for MAIN questions.');
          return;
        }
        const created = await createAdminRoundQuestion(selectedRoundId, input);
        setActionSuccess('Question created as DRAFT. Validate required fields, mark READY, then validate the round.');
        setSelectedQuestionId(created?.id ?? null);
      }
      setFormMode('closed');
      setEditingQuestion(null);
      await refreshQuestions();
    } catch (err) {
      setFormServerError(errorMessage(err, 'Unable to save question.'));
    } finally {
      setFormSubmitting(false);
    }
  }

  async function handleMarkReady(questionId: string) {
    if (actionPending) return;
    const question = questions.find((q) => q.id === questionId);
    if (question) {
      const blockers = markReadyBlockers(question);
      if (blockers.length > 0) {
        setActionSuccess(null);
        setActionError(`Cannot mark READY: ${blockers.join(' ')}`);
        return;
      }
    }
    setActionPending(true);
    clearFeedback();
    try {
      await markAdminQuestionReady(questionId);
      setActionSuccess('Question marked READY.');
      setSelectedQuestionId(questionId);
      await refreshQuestions();
    } catch (err) {
      setActionError(errorMessage(err, 'Unable to mark question READY.'));
    } finally {
      setActionPending(false);
    }
  }

  async function handleMarkPublishedBackToReady(questionId: string) {
    if (actionPending) return;
    const question = superOverQuestions.find((q) => q.id === questionId);
    if (question) {
      if (question.status !== 'PUBLISHED') {
        setActionError('Only PUBLISHED questions can be moved back to READY.');
        return;
      }
      if (!confirm('Move this published question back to READY?')) {
        return;
      }
    }
    setActionPending(true);
    clearFeedback();
    try {
      await markAdminQuestionPublishedBackToReady(questionId);
      setActionSuccess('Question moved back to READY.');
      await loadSuperOver();
    } catch (err) {
      setActionError(errorMessage(err, 'Unable to move question back to READY.'));
    } finally {
      setActionPending(false);
    }
  }

  async function handleArchive(questionId: string) {
    if (actionPending) return;
    setActionPending(true);
    clearFeedback();
    try {
      await archiveAdminQuestion(questionId);
      setActionSuccess('Question archived.');
      if (selectedQuestionId === questionId) setSelectedQuestionId(null);
      await refreshQuestions();
    } catch (err) {
      setActionError(errorMessage(err, 'Unable to archive question.'));
    } finally {
      setActionPending(false);
    }
  }

  async function handleValidateRound() {
    if (!selectedRoundId || validationLoading) return;
    setValidationLoading(true);
    setValidationError(null);
    setValidationResult(null);
    clearFeedback();
    try {
      const result = await validateRoundQuestions(selectedRoundId);
      setValidationResult(result ?? null);
    } catch (err) {
      setValidationError(errorMessage(err, 'Unable to validate round questions.'));
    } finally {
      setValidationLoading(false);
    }
  }

  async function handlePublishMainRound() {
    if (!selectedRoundId || actionPending) return;
    setActionPending(true);
    clearFeedback();
    try {
      await startRound(selectedRoundId);
      setActionSuccess('Main-round questions published; round started.');
      await refreshQuestions();
      // Refresh round status shown in the round picker.
      if (monitoring?.competitionId) {
        try {
          const roundData = await listAdminRounds(monitoring.competitionId);
          setRounds([...(roundData ?? [])].sort((a, b) => (a.roundNumber ?? 0) - (b.roundNumber ?? 0)));
        } catch {
          // Round status refresh is best-effort; question list already refreshed.
        }
      }
    } catch (err) {
      setActionError(errorMessage(err, 'Unable to publish main-round questions.'));
    } finally {
      setActionPending(false);
    }
  }

  // ------------------------------------------------------------------
  // Super Over
  // ------------------------------------------------------------------

  function toggleSuperOverQuestion(questionId: string) {
    setSuperOverValidationError(null);
    setSuperOverPublishError(null);
    setSuperOverSuccess(null);
    if (superOverSelectedIds.includes(questionId)) {
      setSuperOverSelectedIds(superOverSelectedIds.filter((id) => id !== questionId));
      return;
    }
    if (superOverSelectedIds.length >= 2) {
      setSuperOverValidationError('Select one or two prepared Super Over questions; no more than two.');
      return;
    }
    setSuperOverSelectedIds([...superOverSelectedIds, questionId]);
  }

  async function handlePublishSuperOver() {
    if (superOverPublishing) return;
    setSuperOverPublishError(null);
    setSuperOverSuccess(null);
    setSuperOverValidationError(null);

    const ids = [...superOverSelectedIds];
    const count = ids.length;
    if (count < 1 || count > 2) {
      setSuperOverValidationError('Select one or two prepared Super Over questions to publish.');
      return;
    }
    if (new Set(ids).size !== count) {
      setSuperOverValidationError('Selected questions must be distinct.');
      return;
    }
    const preparedIds = new Set(superOverQuestions.map((q) => q.id));
    if (!ids.every((id) => preparedIds.has(id))) {
      setSuperOverValidationError('Only prepared Super Over questions can be published.');
      return;
    }

    setSuperOverPublishing(true);
    try {
      await publishSuperOverQuestions(ids);
      setSuperOverSuccess(
        count === 1
          ? 'One Super Over question was published.'
          : `${count} Super Over questions were published. They will run simultaneously under one shared timer.`,
      );
      setSuperOverSelectedIds([]);
      await loadSuperOver();
    } catch (err) {
      setSuperOverPublishError(errorMessage(err, 'Unable to publish Super Over questions.'));
    } finally {
      setSuperOverPublishing(false);
    }
  }

  // ------------------------------------------------------------------
  // Render
  // ------------------------------------------------------------------

  return (
    <div className="admin-q">
      <header className="admin-q__intro">
        <h1 className="admin-q__title">Admin Questions</h1>
      </header>

      {/* Competition + round context */}
      <section className="admin-q__context" aria-label="Competition and round">
        <div className="admin-q__context-main">
          <div className="admin-q__field admin-q__field--round">
            <label className="admin-q__field-label" htmlFor="competition-name">Competition</label>
            <p className="admin-q__context-name" data-testid="competition-name">
              {monitoring?.competitionName || monitoring?.competitionId || 'Unknown competition'}
            </p>
          </div>
        </div>

        <div className="admin-q__field admin-q__field--round">
          <label className="admin-q__field-label" htmlFor="round-select">Round</label>
          <select
            id="round-select"
            className="admin-q__select"
            value={selectedRoundId ?? ''}
            disabled={rounds.length === 0 || competitionLoading}
            onChange={(e) => {
              setSelectedRoundId(e.target.value === '' ? null : e.target.value);
              setFormMode('closed');
              setEditingQuestion(null);
              clearFeedback();
            }}
          >
            {rounds.length === 0 && <option value="">No rounds available</option>}
            {rounds.map((round) => (
              <option key={round.roundId} value={round.roundId}>
                Round {round.roundNumber} - {round.roundName} ({round.status})
              </option>
            ))}
          </select>
        </div>

        <div className="admin-q__context-status">
          {competitionLoading && <LoadingIndicator label="Loading rounds" compact />}
          <p className="admin-q__muted" data-testid="round-info">
            {selectedRound
              ? `Round ${selectedRound.roundNumber} - ${selectedRound.roundName} · status ${selectedRound.status}`
              : 'Round - no round selected'}
          </p>
        </div>

        {competitionNotFound && (
          <div className="admin-q__alert admin-q__context-alert" role="status">
            <p className="admin-q__alert-title">No Competition Available</p>
            <p className="admin-q__alert-text">
              No competition has been created yet. Create a new competition to manage rounds and questions.
            </p>
            <div className="admin-q__actions">
              <Link className="mv-button mv-button--primary" to="/admin/competitions">Create Competition</Link>
            </div>
          </div>
        )}

        {competitionError && !competitionNotFound && (
          <div className="admin-q__alert admin-q__alert--error admin-q__context-alert" role="alert">
            <p className="admin-q__alert-title">Unable to load competition</p>
            <p className="admin-q__alert-text">{competitionError}</p>
            <div className="admin-q__actions">
              <Button type="button" variant="secondary" onClick={() => void loadCompetition()}>
                Retry
              </Button>
            </div>
          </div>
        )}
      </section>

      {actionError && (
        <div className="admin-q__alert admin-q__alert--error" role="alert">
          <p className="admin-q__alert-title">Action failed</p>
          <p className="admin-q__alert-text">{actionError}</p>
        </div>
      )}
      {actionSuccess && (
        <div className="admin-q__alert admin-q__alert--success" role="status">
          <p className="admin-q__alert-title">Done</p>
          <p className="admin-q__alert-text">{actionSuccess}</p>
        </div>
      )}

      <div className="admin-q__layout">
        {/* Question listing + filters + details */}
        <section className="admin-q__panel admin-q__bank" aria-labelledby="question-bank-title">
          <div className="admin-q__panel-head">
            <div>
              <p className="admin-q__label">
                {selectedRound ? `Round ${selectedRound.roundNumber}` : 'Questions'}
              </p>
              <h2 id="question-bank-title" className="admin-q__panel-title">Question bank</h2>
            </div>
            <Button
              type="button"
              aria-label="New question"
              disabled={!selectedRoundId}
              onClick={() => {
                setFormMode('create');
                setEditingQuestion(null);
                setFormServerError(null);
                clearFeedback();
              }}
            >
              New question
            </Button>
          </div>

          <div className="admin-q__row" role="group" aria-label="Question filters">
            <div className="admin-q__field">
              <label className="admin-q__field-label" htmlFor="filter-search">Search</label>
              <input
                id="filter-search"
                className="admin-q__input"
                type="search"
                value={search}
                placeholder="Search question or options"
                onChange={(e) => setSearch(e.target.value)}
              />
            </div>
            <div className="admin-q__field">
              <label className="admin-q__field-label" htmlFor="filter-scope">Scope</label>
              <select
                id="filter-scope"
                className="admin-q__select"
                value={scopeFilter}
                onChange={(e) => setScopeFilter(e.target.value as 'ALL' | QuestionScope)}
              >
                {SCOPE_FILTERS.map((value) => (
                  <option key={value} value={value}>{value === 'ALL' ? 'All scopes' : value}</option>
                ))}
              </select>
            </div>
            <div className="admin-q__field">
              <label className="admin-q__field-label" htmlFor="filter-status">Status</label>
              <select
                id="filter-status"
                className="admin-q__select"
                value={statusFilter}
                onChange={(e) => setStatusFilter(e.target.value as 'ALL' | QuestionStatus)}
              >
                {STATUS_FILTERS.map((value) => (
                  <option key={value} value={value}>{value === 'ALL' ? 'All statuses' : value}</option>
                ))}
              </select>
            </div>
            <div className="admin-q__field">
              <label className="admin-q__field-label" htmlFor="filter-difficulty">Difficulty</label>
              <select
                id="filter-difficulty"
                className="admin-q__select"
                value={difficultyFilter}
                onChange={(e) => setDifficultyFilter(e.target.value as 'ALL' | QuestionDifficulty)}
              >
                {DIFFICULTY_FILTERS.map((value) => (
                  <option key={value} value={value}>{value === 'ALL' ? 'All difficulties' : value}</option>
                ))}
              </select>
            </div>
          </div>
          {filtersActive && (
            <div className="admin-q__actions">
              <Button
                type="button"
                variant="ghost"
                onClick={() => {
                  setSearch('');
                  setScopeFilter('ALL');
                  setStatusFilter('ALL');
                  setDifficultyFilter('ALL');
                }}
              >
                Clear filters
              </Button>
            </div>
          )}

          {questionsLoading && <LoadingIndicator label="Loading questions" />}

          {questionsError && (
            <div className="admin-q__alert admin-q__alert--error" role="alert">
              <p className="admin-q__alert-title">Unable to load questions</p>
              <p className="admin-q__alert-text">{questionsError}</p>
              <div className="admin-q__actions">
                <Button type="button" variant="secondary" onClick={() => void refreshQuestions()}>
                  Retry
                </Button>
              </div>
            </div>
          )}

          {!questionsLoading && !questionsError && (
            <>
              <div className="admin-q__bank-summary">
                <p className="admin-q__muted" data-testid="question-count">
                  {filteredQuestions.length} of {questions.length} questions shown
                </p>
                <div className="admin-q__chip-row" aria-label="Filtered question summary">
                  {DIFFICULTIES.map((difficulty) => (
                    <span key={difficulty} className={`admin-q__chip admin-q__chip--${difficulty.toLowerCase()}`}>
                      {difficulty} {questionSummary.byDifficulty[difficulty]}
                    </span>
                  ))}
                  <span className="admin-q__chip admin-q__chip--draft">DRAFT {questionSummary.draft}</span>
                  <span className="admin-q__chip admin-q__chip--ready">READY {questionSummary.ready}</span>
                </div>
              </div>
              {filteredQuestions.length === 0 ? (
                <p className="admin-q__muted" data-testid="no-questions">
                  {questions.length === 0
                    ? 'No questions in this round yet. Create a question to begin.'
                    : 'No questions match the current filters.'}
                </p>
              ) : (
                <div className="admin-q__table-wrap">
                  <table className="admin-q__table admin-q__table--questions">
                    <thead>
                      <tr>
                        <th scope="col">Question</th>
                        <th scope="col">Difficulty</th>
                        <th scope="col">Points</th>
                        <th scope="col">Status</th>
                        <th scope="col">Scope</th>
                        <th scope="col">Actions</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filteredQuestions.map((question) => (
                        <tr
                          key={question.id}
                          className={question.id === selectedQuestionId ? 'admin-q__row--selected' : undefined}
                        >
                          <td>
                            <button
                              type="button"
                              className="admin-q__list-title admin-q__list-title--button"
                              onClick={() => setSelectedQuestionId(question.id)}
                            >
                              <QuestionText text={question.questionText} />
                            </button>
                          </td>
                          <td>
                            <span className={difficultyBadgeClass(question.difficulty)}>
                              {question.difficulty ?? '-'}
                            </span>
                          </td>
                          <td>{question.points ?? '-'}</td>
                          <td>
                            <span className={statusBadgeClass(question.status)}>{question.status}</span>
                          </td>
                          <td>{question.questionScope}</td>
                          <td>
                            <div className="admin-q__actions">
                              <Button
                                type="button"
                                variant="ghost"
                                aria-label={`View details: ${question.questionText}`}
                                onClick={() => setSelectedQuestionId(question.id)}
                              >
                                View details
                              </Button>
                            </div>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </>
          )}
        </section>

        {/* Details panel */}
        <Card className="admin-q__panel admin-q__details-panel" aria-label="Question details">
          <div className="admin-q__panel-head">
            <div>
              <p className="admin-q__label">Details</p>
              <h2 className="admin-q__panel-title">Question details</h2>
            </div>
            {selectedQuestion && (
              <div className="admin-q__detail-badges">
                <span className={statusBadgeClass(selectedQuestion.status)}>{selectedQuestion.status}</span>
                <span className={difficultyBadgeClass(selectedQuestion.difficulty)}>
                  {selectedQuestion.difficulty ?? '-'}
                </span>
              </div>
            )}
          </div>

          {!selectedQuestion && (
            <p className="admin-q__muted" data-testid="select-a-question">Select a question</p>
          )}

          {selectedQuestion && (
            <div className="admin-q__details-area" data-testid="question-details">
              <dl className="admin-q__details">
                <div>
                  <dt>Question</dt>
                  <dd><QuestionText text={selectedQuestion.questionText} /></dd>
                </div>
                {selectedQuestion.explanation && (
                  <div className="admin-q__field--full">
                    <dt>Explanation</dt>
                    <dd>{selectedQuestion.explanation}</dd>
                  </div>
                )}
                <div>
                  <dt>Status</dt>
                  <dd><span className={statusBadgeClass(selectedQuestion.status)}>{selectedQuestion.status}</span></dd>
                </div>
                <div>
                  <dt>Scope</dt>
                  <dd>{selectedQuestion.questionScope}</dd>
                </div>
                <div>
                  <dt>Difficulty</dt>
                  <dd>{selectedQuestion.difficulty}</dd>
                </div>
                <div>
                  <dt>Points</dt>
                  <dd>{selectedQuestion.points ?? '-'}</dd>
                </div>
                <div>
                  <dt>Content format</dt>
                  <dd>{selectedQuestion.contentFormat}</dd>
                </div>
                <div>
                  <dt>Round</dt>
                  <dd className="admin-q__mono">{selectedQuestion.roundId ?? '-'}</dd>
                </div>
                <div>
                  <dt>Created</dt>
                  <dd>{formatTimestamp(selectedQuestion.createdAt)}</dd>
                </div>
                <div>
                  <dt>Updated</dt>
                  <dd>{formatTimestamp(selectedQuestion.updatedAt)}</dd>
                </div>
                {(selectedQuestion.mediaUrl || selectedQuestion.mediaAltText) && (
                  <div className="admin-q__field--full">
                    <dt>Graph / image</dt>
                    <dd>
                      {selectedQuestion.mediaUrl && (
                        <QuestionImage
                          className="admin-q__image-preview"
                          src={selectedQuestion.mediaUrl}
                          alt={selectedQuestion.mediaAltText ?? 'Question image'}
                        />
                      )}
                      {selectedQuestion.mediaAltText ? <p>{selectedQuestion.mediaAltText}</p> : null}
                    </dd>
                  </div>
                )}
              </dl>

              <div className="admin-q__subhead">
                <h3 className="admin-q__subheading">Options</h3>
                <span className="admin-q__muted">{(selectedQuestion.options ?? []).length} total</span>
              </div>
              {(selectedQuestion.options ?? []).length === 0 ? (
                <p className="admin-q__muted">No options.</p>
              ) : (
                <ul className="admin-q__list" aria-label="Question options">
                  {(selectedQuestion.options ?? []).map((opt) => (
                    <li key={opt.id ?? opt.optionLabel} className="admin-q__list-item">
                      <div className="admin-q__list-body">
                        <p className="admin-q__list-title">
                          {opt.optionLabel}. <QuestionText text={opt.optionText} />
                          {opt.isCorrect && <span className="admin-q__correct"> Correct</span>}
                        </p>
                        <p className="admin-q__list-meta">
                          {opt.contentFormat ?? '-'}
                          {opt.mediaUrl ? ` · ${opt.mediaUrl}` : ''}
                        </p>
                      </div>
                    </li>
                  ))}
                </ul>
              )}

              <div className="admin-q__actions">
                <Button
                  type="button"
                  aria-label="Mark READY"
                  disabled={actionPending || selectedQuestion.status !== 'DRAFT'}
                  onClick={() => void handleMarkReady(selectedQuestion.id)}
                >
                  Mark READY
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  aria-label="Edit question"
                  disabled={
                    actionPending ||
                    (selectedQuestion.status !== 'DRAFT' && selectedQuestion.status !== 'READY')
                  }
                  onClick={() => {
                    setFormMode('edit');
                    setEditingQuestion(selectedQuestion);
                    setFormServerError(null);
                    clearFeedback();
                  }}
                >
                  Edit
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  aria-label="Archive"
                  disabled={actionPending}
                  onClick={() => void handleArchive(selectedQuestion.id)}
                >
                  Archive
                </Button>
              </div>
              {selectedQuestion.status !== 'DRAFT' && selectedQuestion.status !== 'READY' && (
                <p className="admin-q__muted">
                  Only DRAFT or READY questions can be edited; published/archived questions cannot. Only DRAFT
                  questions can be marked READY.
                </p>
              )}
              {selectedQuestion.status === 'READY' && (
                <p className="admin-q__muted">Editing a READY question resets it to DRAFT; mark READY again afterwards.</p>
              )}
            </div>
          )}
        </Card>
      </div>

      {/* Create / edit form */}
      {formMode !== 'closed' && selectedRoundId && (
        <QuestionForm
          key={formMode === 'edit' ? `edit-${editingQuestion?.id ?? ''}` : `create-${selectedRoundId}`}
          mode={formMode === 'edit' ? 'edit' : 'create'}
          roundId={selectedRoundId}
          roundLabel={roundLabel}
          initialQuestion={formMode === 'edit' ? editingQuestion : null}
          submitting={formSubmitting}
          serverError={formServerError}
          onCancel={() => {
            setFormMode('closed');
            setEditingQuestion(null);
            setFormServerError(null);
          }}
          onSubmit={(input) => void handleFormSubmit(input)}
        />
      )}

      {/* Bulk question import (Excel / CSV); competition-wide, DRAFT only; no publish/start */}
      <QuestionImportPanel
        competitionId={monitoring?.competitionId ?? null}
        onImported={() => { void refreshQuestions(); }}
      />

      {/* Round readiness + main-round publishing */}
      <Card className="admin-q__panel" aria-label="Round readiness">
        <div className="admin-q__panel-head">
          <div>
            <p className="admin-q__label">Round readiness</p>
            <h2 className="admin-q__panel-title">Validate round question set</h2>
          </div>
        </div>
        <p className="admin-q__muted">{MAIN_ROUND_RULES_HINT}</p>

        <div className="admin-q__actions">
          <Button
            type="button"
            aria-label="Validate round questions"
            disabled={!selectedRoundId || validationLoading}
            loading={validationLoading}
            onClick={() => void handleValidateRound()}
          >
            Validate round questions
          </Button>
          <Button
            type="button"
            variant="secondary"
            aria-label="Start round"
            title="Publishes main-round questions and starts the round"
            disabled={!selectedRoundId || actionPending}
            onClick={() => void handlePublishMainRound()}
          >
            Start round
          </Button>
        </div>

        {validationError && (
          <div className="admin-q__alert admin-q__alert--error" role="alert">
            <p className="admin-q__alert-title">Validation failed</p>
            <p className="admin-q__alert-text">{validationError}</p>
          </div>
        )}

        {validationResult && (
          <div
            className={`admin-q__alert ${validationResult.valid ? 'admin-q__alert--success' : 'admin-q__alert--warn'}`}
            role="status"
            aria-label="Round validation result"
          >
            <p className="admin-q__alert-title">
              {validationResult.valid ? 'Round question set is valid.' : 'Round question set is not valid.'}
            </p>
            {(validationResult.errors ?? []).length > 0 && (
              <ul className="admin-q__list" aria-label="Round validation errors">
                {(validationResult.errors ?? []).map((error, index) => (
                  <li key={`${index}-${error}`} className="admin-q__list-item">{error}</li>
                ))}
              </ul>
            )}
          </div>
        )}
      </Card>

      {/* Prepared Super Over */}
      <Card className="admin-q__panel" aria-label="Prepared Super Over questions">
        <div className="admin-q__panel-head">
          <div>
            <p className="admin-q__label">Super Over</p>
            <h2 className="admin-q__panel-title">Prepared questions</h2>
            <p className="admin-q__muted">
              Select one or two prepared READY questions to publish.
            </p>
          </div>
          <Button type="button" variant="secondary" onClick={() => void loadSuperOver()} disabled={superOverLoading}>
            Refresh
          </Button>
        </div>

        {superOverLoading && <LoadingIndicator label="Loading prepared Super Over questions" />}

        {superOverError && (
          <div className="admin-q__alert admin-q__alert--error" role="alert">
            <p className="admin-q__alert-title">Unable to load prepared Super Over questions</p>
            <p className="admin-q__alert-text">{superOverError}</p>
            <div className="admin-q__actions">
              <Button type="button" variant="secondary" onClick={() => void loadSuperOver()}>
                Retry
              </Button>
            </div>
          </div>
        )}

        {superOverValidationError && (
          <div className="admin-q__alert admin-q__alert--error" role="alert">
            <p className="admin-q__alert-title">Selection invalid</p>
            <p className="admin-q__alert-text">{superOverValidationError}</p>
          </div>
        )}

        {superOverPublishError && (
          <div className="admin-q__alert admin-q__alert--error" role="alert">
            <p className="admin-q__alert-title">Unable to publish Super Over questions</p>
            <p className="admin-q__alert-text">{superOverPublishError}</p>
          </div>
        )}

        {superOverSuccess && (
          <div className="admin-q__alert admin-q__alert--success" role="status">
            <p className="admin-q__alert-title">Super Over</p>
            <p className="admin-q__alert-text">{superOverSuccess}</p>
          </div>
        )}

        {!superOverLoading && !superOverError && (
          <>
            {superOverQuestions.length === 0 ? (
              <p className="admin-q__muted">No prepared Super Over questions are currently ready.</p>
            ) : (
              <ul className="admin-q__list" aria-label="Prepared Super Over questions">
                {superOverQuestions.map((question) => {
                  const checked = superOverSelectedIds.includes(question.id);
                  const atLimit = superOverSelectedIds.length >= 2 && !checked;
                  return (
                    <li key={question.id} className="admin-q__list-item">
                      <input
                        type="checkbox"
                        checked={checked}
                        disabled={atLimit || superOverPublishing}
                        onChange={() => toggleSuperOverQuestion(question.id)}
                        aria-label={`Select Super Over question: ${question.questionText}`}
                      />
                      <div className="admin-q__list-body">
                        <p className="admin-q__list-title" data-testid="question-text"><QuestionText text={question.questionText} /></p>
                        <p className="admin-q__list-meta">
                          {question.difficulty ?? '-'} · {question.contentFormat ?? '-'} · points{' '}
                          {question.points ?? 0} · status {question.status}
                        </p>
                        {(question.options ?? []).length > 0 && (
                          <ul className="admin-q__list" aria-label={`Options for ${question.id}`}>
                            {(question.options ?? []).map((opt) => (
                              <li key={opt.id} className="admin-q__list-item">
                                {opt.optionLabel}. <QuestionText text={opt.optionText} />
                              </li>
                            ))}
                          </ul>
                        )}
                        {question.status === 'PUBLISHED' && (
                          <Button
                            type="button"
                            variant="ghost"
                            size="small"
                            aria-label={`Move ${question.questionText} back to READY`}
                            onClick={() => void handleMarkPublishedBackToReady(question.id)}
                            disabled={actionPending}
                          >
                            Move to READY
                          </Button>
                        )}
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}

            <div className="admin-q__actions">
              <Button
                type="button"
                aria-label={`Publish selected (${superOverSelectedIds.length})`}
                disabled={
                  superOverPublishing || superOverSelectedIds.length < 1 || superOverSelectedIds.length > 2
                }
                loading={superOverPublishing}
                onClick={() => void handlePublishSuperOver()}
              >
                Publish selected ({superOverSelectedIds.length})
              </Button>
              {superOverSelectedIds.length > 0 && (
                <Button
                  type="button"
                  variant="ghost"
                  onClick={() => setSuperOverSelectedIds([])}
                  disabled={superOverPublishing}
                >
                  Clear selection
                </Button>
              )}
            </div>
          </>
        )}
      </Card>
    </div>
  );
}
