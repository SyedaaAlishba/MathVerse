import { useState, type FormEvent } from 'react';
import { QuestionText } from '../common/QuestionText';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import type {
  ContentFormat,
  OptionLabel,
  QuestionDifficulty,
  QuestionInput,
  QuestionOptionInput,
} from '../../types/api';

// ---------------------------------------------------------------------------
// Dedicated Super Over question creation form.
// Fixed: scope SUPER_OVER, difficulty HARD, points 0, no round assignment.
// Exactly 4 options (A-D) with exactly 1 correct option. The backend enforces
// the maximum of 5 active Super Over questions.
// ---------------------------------------------------------------------------

const OPTION_LABELS: OptionLabel[] = ['A', 'B', 'C', 'D'];
const CONTENT_FORMATS: ContentFormat[] = ['PLAIN_TEXT', 'MARKDOWN', 'LATEX'];
const SUPER_OVER_DIFFICULTY: QuestionDifficulty = 'HARD';
const SUPER_OVER_POINTS = 0;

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
    mediaUrl: '',
    mediaAltText: '',
    options: makeBlankOptions(),
  };
}

function isValidMediaUrl(value: string): boolean {
  const trimmed = value.trim();
  if (trimmed === '') return true;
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

/** Validate every required field and option. Returns human-readable errors (empty when valid). */
function validateSuperOverQuestionForm(form: QuestionFormState): string[] {
  const errors: string[] = [];

  if (form.questionText.trim() === '') errors.push('Question text must not be blank.');
  if (!isValidMediaUrl(form.mediaUrl)) {
    errors.push('Image URL must be a valid HTTP(S) URL.');
  }
  if (form.mediaUrl.trim() !== '' && form.mediaUrl.trim().length > 2048) {
    errors.push('Image URL must not exceed 2048 characters.');
  }
  if (form.mediaAltText.length > 500) errors.push('Image description must not exceed 500 characters.');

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

function toSuperOverQuestionInput(form: QuestionFormState): QuestionInput {
  const options: QuestionOptionInput[] = form.options.map((opt) => ({
    optionLabel: opt.optionLabel,
    optionText: opt.optionText.trim(),
    contentFormat: opt.contentFormat,
    mediaUrl: opt.mediaUrl,
    mediaAltText: opt.mediaAltText,
    isCorrect: opt.isCorrect,
  }));
  return {
    roundId: null,
    questionScope: 'SUPER_OVER',
    questionText: form.questionText.trim(),
    contentFormat: form.contentFormat,
    mediaUrl: nullIfBlank(form.mediaUrl),
    mediaAltText: nullIfBlank(form.mediaAltText),
    difficulty: SUPER_OVER_DIFFICULTY,
    points: SUPER_OVER_POINTS,
    options,
  };
}

interface SuperOverQuestionFormProps {
  submitting: boolean;
  serverError: string | null;
  onCancel: () => void;
  onSubmit: (input: QuestionInput) => void;
}

export function SuperOverQuestionForm({
  submitting,
  serverError,
  onCancel,
  onSubmit,
}: SuperOverQuestionFormProps) {
  const [form, setForm] = useState<QuestionFormState>(makeBlankForm);
  const [formErrors, setFormErrors] = useState<string[]>([]);

  const expectedPoints = SUPER_OVER_POINTS;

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

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const errors = validateSuperOverQuestionForm(form);
    setFormErrors(errors);
    if (errors.length > 0) return;
    onSubmit(toSuperOverQuestionInput(form));
  }

  return (
    <Card className="admin-so__form-panel" aria-label="Create Super Over question">
      <div className="admin-so__panel-head">
        <p className="admin-so__label">New Super Over question</p>
        <h2 className="admin-so__panel-title">Create Super Over question</h2>
        <p className="admin-so__muted">
          Scope: SUPER_OVER &middot; Difficulty: HARD &middot; Points: {expectedPoints} &middot; no round assigned.
          Exactly 4 options (A-D), exactly 1 correct.
        </p>
      </div>

      <form className="admin-so__form" onSubmit={handleSubmit} noValidate>
        {(formErrors.length > 0 || serverError) && (
          <div className="admin-so__alert admin-so__alert--error" role="alert">
            <p className="admin-so__alert-title">Unable to save Super Over question</p>
            {formErrors.length > 0 && (
              <ul className="admin-so__list" aria-label="Validation errors">
                {formErrors.map((error) => (
                  <li key={error} className="admin-so__list-item">{error}</li>
                ))}
              </ul>
            )}
            {serverError && <p className="admin-so__alert-text">{serverError}</p>}
          </div>
        )}

        <div className="admin-so__form-section">
          <h3 className="admin-so__subheading">Question</h3>
          <div className="admin-so__field admin-so__field--full">
            <label className="admin-so__field-label" htmlFor="super-over-question-text">Question text</label>
            <textarea
              id="super-over-question-text"
              className="admin-so__textarea"
              rows={3}
              value={form.questionText}
              required
              onChange={(e) => setForm((prev) => ({ ...prev, questionText: e.target.value }))}
            />
          </div>
          <div className="admin-so__field admin-so__field--full">
            <p className="admin-so__field-label">Question preview</p>
            <div className="admin-so__question-preview" aria-label="Question preview">
              {form.questionText.trim()
                ? <QuestionText text={form.questionText} />
                : <span className="admin-so__muted">Enter question text to preview how it will appear to participants.</span>}
            </div>
          </div>
        </div>

        <div className="admin-so__form-grid">
          <h3 className="admin-so__subheading admin-so__field--full">Settings</h3>
          <div className="admin-so__field">
            <label className="admin-so__field-label" htmlFor="super-over-question-format">Content format</label>
            <select
              id="super-over-question-format"
              className="admin-so__select"
              value={form.contentFormat}
              required
              onChange={(e) => setForm((prev) => ({ ...prev, contentFormat: e.target.value as ContentFormat }))}
            >
              {CONTENT_FORMATS.map((format) => (
                <option key={format} value={format}>{format}</option>
              ))}
            </select>
          </div>
          <div className="admin-so__field admin-so__field--full">
            <p className="admin-so__field-label">Difficulty</p>
            <p className="admin-so__muted admin-so__muted--value">{SUPER_OVER_DIFFICULTY}</p>
          </div>
          <div className="admin-so__field admin-so__field--full">
            <p className="admin-so__field-label">Points</p>
            <p className="admin-so__muted admin-so__muted--value">{expectedPoints}</p>
          </div>
          <div className="admin-so__field admin-so__field--full">
            <p className="admin-so__field-label">Scope</p>
            <p className="admin-so__muted admin-so__muted--value">SUPER_OVER</p>
          </div>
          <div className="admin-so__field admin-so__field--full">
            <p className="admin-so__field-label">Round</p>
            <p className="admin-so__muted admin-so__muted--value">None (independent Super Over question bank)</p>
          </div>

          <h3 className="admin-so__subheading admin-so__field--full">Media (optional)</h3>
          <div className="admin-so__field admin-so__field--full">
            <label className="admin-so__field-label" htmlFor="super-over-question-media-url">Graph / image URL (optional)</label>
            <input
              id="super-over-question-media-url"
              className="admin-so__input"
              type="text"
              value={form.mediaUrl}
              maxLength={2048}
              placeholder="Permanent HTTP(S) image URL"
              onChange={(e) => setForm((prev) => ({ ...prev, mediaUrl: e.target.value }))}
            />
          </div>
          <div className="admin-so__field admin-so__field--full">
            <label className="admin-so__field-label" htmlFor="super-over-question-media-alt">Image description / alt text (optional)</label>
            <input
              id="super-over-question-media-alt"
              className="admin-so__input"
              type="text"
              value={form.mediaAltText}
              maxLength={500}
              placeholder="e.g. Bar graph showing Friday sales higher than Monday"
              onChange={(e) => setForm((prev) => ({ ...prev, mediaAltText: e.target.value }))}
            />
          </div>
        </div>

        <hr className="admin-so__divider" />

        <div className="admin-so__subhead">
          <h3 className="admin-so__subheading">Options</h3>
          <span className="admin-so__muted">4 required &middot; exactly 1 correct</span>
        </div>

        <div className="admin-so__options">
          {form.options.map((opt, index) => (
            <div key={opt.optionLabel} className="admin-so__option">
              <div className="admin-so__option-head">
                <span className="admin-so__option-label">Option {opt.optionLabel}</span>
                <label className="admin-so__check">
                  <input
                    type="radio"
                    name="super-over-correct-option"
                    checked={opt.isCorrect}
                    onChange={() => selectCorrect(opt.optionLabel)}
                    aria-label={`Mark option ${opt.optionLabel} correct`}
                  />
                  Correct
                </label>
              </div>
              <div className="admin-so__field">
                <label className="admin-so__field-label" htmlFor={`super-over-option-${opt.optionLabel}-text`}>
                  Option {opt.optionLabel} text
                </label>
                <input
                  id={`super-over-option-${opt.optionLabel}-text`}
                  className="admin-so__input"
                  type="text"
                  value={opt.optionText}
                  required
                  onChange={(e) => updateOption(index, { optionText: e.target.value })}
                />
              </div>
              <div className="admin-so__field">
                <label className="admin-so__field-label" htmlFor={`super-over-option-${opt.optionLabel}-format`}>
                  Option {opt.optionLabel} content format
                </label>
                <select
                  id={`super-over-option-${opt.optionLabel}-format`}
                  className="admin-so__select"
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

        <div className="admin-so__form-actions">
          <Button type="submit" loading={submitting} disabled={submitting}>
            Create Super Over question
          </Button>
          <Button type="button" variant="secondary" onClick={onCancel} disabled={submitting}>
            Cancel
          </Button>
        </div>
      </form>
    </Card>
  );
}
