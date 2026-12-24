import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Link, Navigate } from 'react-router-dom';
import { getCurrentSuperOverQuestion, getTeamSuperOver, submitSuperOverAnswer } from '../../api/superOverApi';
import { getTeamState } from '../../api/teamApi';
import { normalizeError, type ApiRequestError } from '../../api/httpClient';
import { computePollingDelayMs } from '../../utils/pollingBackoff';
import { useCountdown } from '../../hooks/useCountdown';
import { BrandLogo } from '../../components/common/BrandLogo';
import { QuestionImage } from '../../components/common/QuestionImage';
import { QuestionText } from '../../components/common/QuestionText';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { useAuth } from '../../hooks/useAuth';
import type { SuperOverTeamView, TeamQuestionView, TeamStateView } from '../../types/api';
import './competition.css';
import './teamSuperOver.css';

const STATE_REFRESH_MS = 5_000;

interface SuperOverQuestionItem {
  /** Backend slot id (`tieBreakQuestionId`) — the accepted-submission path key. */
  slotId: string;
  questionId: string;
  questionNumber: number;
  questionText: string;
  contentFormat: TeamQuestionView['contentFormat'];
  mediaUrl: string | null;
  mediaAltText: string | null;
  difficulty: TeamQuestionView['difficulty'];
  durationSeconds: number;
  startedAt: string | null;
  deadlineAt: string | null;
  closedAt: string | null;
  options: TeamQuestionView['options'];
}

function GridIcon({ className }: { className?: string }) {
  return (
    <svg className={className} viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      {[6, 12, 18].flatMap((cy) => [6, 12, 18].map((cx) => (
        <circle key={`${cx}-${cy}`} cx={cx} cy={cy} r="1.7" fill="currentColor" />
      )))}
    </svg>
  );
}

function ChevronRightIcon({ className }: { className?: string }) {
  return (
    <svg className={className} viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path d="m9 5.5 6.5 6.5L9 18.5" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

function errorMessage(error: ApiRequestError, context: 'state' | 'questions' | 'submission'): string {
  if (error.kind === 'network') return 'Unable to connect to competition services. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) {
    return context === 'submission'
      ? 'The server did not permit this submission. Super Over access is decided by the server.'
      : 'This team cannot access the Super Over.';
  }
  if (error.status === 404) return 'The Super Over state is currently unavailable.';
  if (error.status === 409) return 'The Super Over state changed before the request completed. Refreshing the latest state.';
  if (error.status === 503) return 'Competition services are temporarily unavailable. Please retry.';
  return error.message || 'Super Over data could not be loaded. Please retry.';
}

function formatServerTime(remainingSeconds: number): string {
  const safeSeconds = Number.isFinite(remainingSeconds) ? Math.max(0, Math.floor(remainingSeconds)) : 0;
  const minutes = Math.floor(safeSeconds / 60).toString().padStart(2, '0');
  const seconds = (safeSeconds % 60).toString().padStart(2, '0');
  return `${minutes}:${seconds}`;
}

function StatusPill({ label, tone = 'neutral' }: { label: string; tone?: 'neutral' | 'positive' | 'warning' | 'blocked' }) {
  return <span className={`team-status-pill team-status-pill--${tone}`}>{label}</span>;
}

function StatusView({
  label,
  title,
  message,
  action,
}: {
  label?: string;
  title?: string;
  message?: string;
  action?: ReactNode;
}) {
  return (
    <main className="team-room-status-view">
      <Card className="team-room-status-card" role={message ? 'alert' : undefined}>
        <BrandLogo />
        {label && <LoadingIndicator label={label} />}
        {title && <h1>{title}</h1>}
        {message && <p>{message}</p>}
        {action}
      </Card>
    </main>
  );
}

export function TeamSuperOverPage() {
  const auth = useAuth();
  const isTeamSession = auth.status === 'authenticated' && auth.user?.role === 'TEAM';
  const [teamState, setTeamState] = useState<TeamStateView | null>(null);
  const [initialLoading, setInitialLoading] = useState(true);
  const [loadError, setLoadError] = useState<ApiRequestError | null>(null);
  const [refreshError, setRefreshError] = useState<ApiRequestError | null>(null);
  const [retryCount, setRetryCount] = useState(0);
  const hasSnapshotRef = useRef(false);

  const [superOver, setSuperOver] = useState<SuperOverTeamView | null>(null);
  const [questions, setQuestions] = useState<TeamQuestionView[] | null>(null);
  const [questionsLoading, setQuestionsLoading] = useState(false);
  const [questionsError, setQuestionsError] = useState<ApiRequestError | null>(null);

  const [acceptedBySlot, setAcceptedBySlot] = useState<Record<string, boolean>>({});
  const [selectedBySlot, setSelectedBySlot] = useState<Record<string, string>>({});
  const [pendingBySlot, setPendingBySlot] = useState<Record<string, boolean>>({});
  const [submissionMessage, setSubmissionMessage] = useState('');
  const [submissionError, setSubmissionError] = useState('');
  const submittingSlotsRef = useRef(new Set<string>());

  const superOverStatus = superOver?.status ?? null;
  const superOverTieBreakId = superOver?.tieBreakId ?? null;
  const superOverIsPlayable = superOverStatus === 'ACTIVE' || superOverStatus === 'PAUSED';

  useEffect(() => {
    if (!isTeamSession) return undefined;
    let active = true;
    let timeoutId: number | undefined;
    let consecutiveFailures = 0;

    const refresh = async () => {
      try {
        const [stateResult, superOverResult] = await Promise.allSettled([getTeamState(), getTeamSuperOver()]);
        if (!active) return;

        let pollFailed = false;
        if (stateResult.status === 'fulfilled') {
          setTeamState(stateResult.value);
        } else {
          pollFailed = true;
          const normalized = normalizeError(stateResult.reason);
          if (hasSnapshotRef.current) setRefreshError(normalized);
          else setLoadError(normalized);
        }

        if (superOverResult.status === 'fulfilled') {
          setSuperOver(superOverResult.value);
          hasSnapshotRef.current = true;
          setLoadError(null);
          setRefreshError(stateResult.status === 'rejected' ? normalizeError(stateResult.reason) : null);
        } else {
          const normalized = normalizeError(superOverResult.reason);
          if (normalized.status === 404) {
            setSuperOver(null);
            hasSnapshotRef.current = true;
            setLoadError(null);
            setRefreshError(stateResult.status === 'rejected' ? normalizeError(stateResult.reason) : null);
          } else {
            pollFailed = true;
            if (hasSnapshotRef.current) {
              setRefreshError(normalized);
            } else {
              setLoadError(normalized);
            }
          }
        }

        if (pollFailed) {
          consecutiveFailures += 1;
        } else {
          consecutiveFailures = 0;
        }
      } finally {
        if (active) {
          setInitialLoading(false);
          timeoutId = window.setTimeout(
            () => { void refresh(); },
            computePollingDelayMs(STATE_REFRESH_MS, consecutiveFailures),
          );
        }
      }
    };

    setInitialLoading(!hasSnapshotRef.current);
    void refresh();

    return () => {
      active = false;
      if (timeoutId !== undefined) window.clearTimeout(timeoutId);
    };
  }, [isTeamSession, retryCount]);

  useEffect(() => {
    if (!isTeamSession || !superOverIsPlayable || !superOver) {
      setQuestions(null);
      setQuestionsLoading(false);
      setQuestionsError(null);
      return undefined;
    }

    let active = true;
    setQuestionsLoading(true);
    setQuestionsError(null);

    getCurrentSuperOverQuestion()
      .then((items: TeamQuestionView[]) => {
        if (!active) return;
        setQuestions(items);
      })
      .catch((error: unknown) => {
        if (active) setQuestionsError(normalizeError(error));
      })
      .finally(() => {
        if (active) setQuestionsLoading(false);
      });

    return () => { active = false; };
  }, [isTeamSession, superOverTieBreakId, superOverIsPlayable]);

  const paused = superOverStatus === 'PAUSED' || Boolean(teamState?.paused);
  const deadlineAt = superOver?.deadlineAt ?? null;

  // Paused snapshot: seconds remaining at the moment the pause was applied
  // by the backend.
  const pausedSnapshot = superOver?.remainingSecondsAtPause ?? null;

  // Server-authoritative countdown with second-by-second ticking and
  // re-anchoring to the latest server snapshot. Handles pause/resume,
  // background-tab delays, and client clock drift.
  // When paused, use serverTime to anchor via deadlineAt - serverTime
  // with pausedSnapshot freezing per the backend-authoritative value.
  const serverForCountdown = teamState?.serverTime ?? null;
  const { remainingSeconds: countdownRemaining } = useCountdown({
    deadlineAt,
    serverTime: serverForCountdown,
    paused,
    pausedSnapshot,
    startWhenReady: false,
  });

  const deadlineReached = superOverStatus === 'ACTIVE'
    && !paused
    && countdownRemaining != null
    && countdownRemaining <= 0;

  const displayItems = useMemo<SuperOverQuestionItem[]>(() => {
    if (!superOver) return [];
    const contentByQuestionId = new Map((questions ?? []).map((item) => [item.id, item]));
    const items: SuperOverQuestionItem[] = [];
    for (const slot of superOver.questions ?? []) {
      if (slot.closedAt) continue;
      const content = contentByQuestionId.get(slot.questionId);
      if (!content) continue;
      items.push({
        slotId: slot.tieBreakQuestionId,
        questionId: slot.questionId,
        questionNumber: slot.questionNumber,
        questionText: content.questionText,
        contentFormat: content.contentFormat,
        mediaUrl: content.mediaUrl,
        mediaAltText: content.mediaAltText,
        difficulty: content.difficulty,
        durationSeconds: slot.durationSeconds,
        startedAt: slot.startedAt,
        deadlineAt: slot.deadlineAt,
        closedAt: slot.closedAt,
        options: content.options,
      });
    }
    return items;
  }, [superOver, questions]);

  const submitAnswer = async (item: SuperOverQuestionItem) => {
    const selectedOptionId = selectedBySlot[item.slotId];
    if (!selectedOptionId) return;
    if (paused || superOverStatus !== 'ACTIVE') return;
    if (submittingSlotsRef.current.has(item.slotId)) return;
    submittingSlotsRef.current.add(item.slotId);
    setPendingBySlot((previous) => ({ ...previous, [item.slotId]: true }));
    setSubmissionMessage('');
    setSubmissionError('');
    try {
      const response = await submitSuperOverAnswer(item.slotId, { selectedOptionId });
      setAcceptedBySlot((previous) => ({ ...previous, [item.slotId]: true }));
      setSelectedBySlot((previous) => ({ ...previous, [item.slotId]: selectedOptionId }));
      setSubmissionMessage(response.alreadyAccepted
        ? 'This answer was already recorded and remains locked.'
        : 'Answer accepted. This question is now locked.');
    } catch (error) {
      const normalized = normalizeError(error);
      setSubmissionError(errorMessage(normalized, 'submission'));
    } finally {
      submittingSlotsRef.current.delete(item.slotId);
      setPendingBySlot((previous) => ({ ...previous, [item.slotId]: false }));
    }
  };

  const isSlotAccepted = (slotId: string) => Boolean(acceptedBySlot[slotId]);
  const isSlotPending = (slotId: string) => Boolean(pendingBySlot[slotId]);
  const isSlotSelected = (slotId: string) => selectedBySlot[slotId] ?? '';
  const answeredCount = displayItems.filter((item) => isSlotAccepted(item.slotId)).length;

  if (auth.status === 'loading') {
    return <StatusView label="Checking your team session" />;
  }

  if (auth.status === 'error') {
    return (
      <StatusView
        title="Session unavailable"
        message={auth.error?.message ?? 'Unable to verify your session.'}
        action={<Button variant="secondary" onClick={() => void auth.refreshSession()}>Retry</Button>}
      />
    );
  }

  if (auth.status === 'anonymous') return <Navigate to="/" replace />;
  if (auth.user?.role === 'ADMIN') return <Navigate to="/admin" replace />;
  if (auth.user?.role !== 'TEAM') return <Navigate to="/" replace />;

  if (initialLoading) return <StatusView label="Loading Super Over state" />;

  if (loadError && loadError.status !== 404) {
    return (
      <StatusView
        title="Super Over unavailable"
        message={errorMessage(loadError, 'state')}
        action={<Button variant="secondary" onClick={() => setRetryCount((count) => count + 1)}>Try again</Button>}
      />
    );
  }

  if (!superOver) {
    return (
      <main className="team-room-shell team-super-over-shell">
        <div className="team-room-content team-super-over-content">
          <section className="team-super-over-intro" aria-labelledby="team-super-over-title">
            <p className="team-room-eyebrow">Team Portal · Super Over</p>
            <h1 id="team-super-over-title">Super Over</h1>
            <p>No Super Over is currently scheduled for your team.</p>
          </section>
          <Card className="team-super-over-status-card" role="status">
            <h2>No tie-break in progress</h2>
            <p>The backend has not created a Super Over for your team. This state updates automatically.</p>
            <Link className="mv-button mv-button--secondary" to="/team">Back to Awaiting Room</Link>
          </Card>
        </div>
      </main>
    );
  }

  const team = auth.user;
  const ended = superOverStatus === 'COMPLETED' || superOverStatus === 'UNRESOLVED';
  const awaitingStart = superOverStatus === 'READY';
  const participating = Boolean(superOver.participating);
  const playable = (superOverStatus === 'ACTIVE' || superOverStatus === 'PAUSED') && participating;
  const timerValue = formatServerTime(countdownRemaining ?? (paused ? pausedSnapshot : null) ?? 0);

  return (
    <main className="team-room-shell team-super-over-shell">
      <div className="team-room-content team-super-over-content">
        <header className="team-room-header">
          <div className="team-room-brand">
            <span className="team-room-brand__logo-frame"><BrandLogo /></span>
            <span className="team-room-brand__name">MathVerse</span>
          </div>
          <div className="team-room-session" aria-label="Team session status">
            <StatusPill label="Signed in" tone="positive" />
            <span className="team-room-session__name">{team.teamName}</span>
          </div>
        </header>

        <section className="team-super-over-intro" aria-labelledby="team-super-over-title">
          <p className="team-room-eyebrow">Team Portal · Super Over</p>
          <h1 id="team-super-over-title">Super Over</h1>
          <p>
            {awaitingStart && 'A verified tie-break is prepared and waiting for the Admin to start it.'}
            {superOverIsPlayable && 'Answer the published Hard questions before the shared server-authoritative deadline.'}
            {ended && 'The shared server-authoritative tie-break has finished.'}
          </p>
        </section>

        {refreshError && (
          <div className="team-room-connection" role="status">
            <span>{errorMessage(refreshError, 'state')} Showing the most recent state.</span>
            <Button variant="ghost" onClick={() => setRetryCount((count) => count + 1)}>Retry</Button>
          </div>
        )}

        {ended ? (
          <Card className={`team-super-over-outcome${superOverStatus === 'COMPLETED' ? ' team-super-over-outcome--completed' : ''}`} role="status">
            <StatusPill label={superOverStatus} tone={superOverStatus === 'COMPLETED' ? 'positive' : 'warning'} />
            <h2>{superOverStatus === 'COMPLETED' ? 'The Super Over has ended' : 'The Super Over is unresolved'}</h2>
            <p>
              {superOverStatus === 'COMPLETED'
                ? 'The backend has resolved the tie-break from authoritative server data. No competition points were awarded.'
                : 'The Super Over did not produce a unique winner and is awaiting an organizer resolution. No competition points were awarded.'}
            </p>
            {superOver.status === 'COMPLETED' && superOver.winnerTeamId && (
              <p className="team-super-over-outcome__winner">
                The winning team is {findStandingTeamName(superOver.standings, superOver.winnerTeamId) ?? 'the resolved winner'}.
              </p>
            )}
            {(superOver.standings ?? []).length > 0 && (
              <ol className="team-super-over-standings" aria-label="Super Over standings">
                {(superOver.standings ?? []).map((entry) => (
                  <li key={entry.teamId}>{entry.teamName}</li>
                ))}
              </ol>
            )}
          </Card>
        ) : awaitingStart ? (
          <Card className="team-super-over-status-card" role="status">
            <StatusPill label={superOverStatus} tone="neutral" />
            <h2>Waiting for the Super Over to start</h2>
            <p>The backend has prepared the selected tie-break questions and awaits the Admin start.</p>
            <p className="team-super-over-status-card__note">The shared server-authoritative timer starts when the Admin starts the Super Over.</p>
            <Link className="mv-button mv-button--secondary" to="/team">Back to Awaiting Room</Link>
          </Card>
        ) : playable ? (
          <div className="team-super-over-play">
            <div className="team-super-over-timer-row">
              <Card className={`competition-timer${paused ? ' competition-timer--paused' : ''}`} aria-label="Server-authoritative Super Over timer">
                <span className="competition-timer__label">{paused ? 'Timer paused' : 'Time remaining'}</span>
                <strong aria-live="off">{timerValue}</strong>
                <span className="competition-timer__caption">Server time</span>
              </Card>
            </div>

            {paused && (
              <div className="competition-state-banner competition-state-banner--paused" role="status">
                The Super Over is paused. The server timer is frozen and answers cannot be submitted.
              </div>
            )}
            {!paused && deadlineReached && (
              <div className="competition-state-banner competition-state-banner--closed" role="status">
                The Super Over deadline has been reached. Answer submission is closed.
              </div>
            )}
            {questionsError && (
              <div className="competition-state-banner competition-state-banner--error" role="alert">
                <span>{errorMessage(questionsError, 'questions')}</span>
                <Button variant="secondary" onClick={() => setRetryCount((count) => count + 1)}>Try again</Button>
              </div>
            )}
            {submissionError && <p className="competition-error" role="alert">{submissionError}</p>}
            {submissionMessage && <p className="competition-confirmation" role="status">{submissionMessage}</p>}

            {questionsLoading ? (
              <Card className="competition-status-card">
                <LoadingIndicator label="Loading published Super Over questions" />
              </Card>
            ) : questionsError ? (
              <Card className="competition-status-card" role="alert">
                <h2>Super Over questions unavailable</h2>
                <p>{errorMessage(questionsError, 'questions')}</p>
                <Button variant="secondary" onClick={() => setRetryCount((count) => count + 1)}>Try again</Button>
              </Card>
            ) : displayItems.length === 0 ? (
              <Card className="competition-status-card" role="status">
                <h2>No published Super Over questions are available.</h2>
                <p>The server has not returned questions for this Super Over.</p>
              </Card>
            ) : (
              <div className="competition-layout">
                <Card className="competition-navigation" aria-label="Question navigation">
                  <div className="competition-navigation__heading">
                    <span className="competition-navigation__icon" aria-hidden="true"><GridIcon /></span>
                    <h2>Question Navigation</h2>
                    <ChevronRightIcon className="competition-navigation__chevron" />
                  </div>

                  <div className="competition-legend" aria-label="Difficulty legend">
                    <span className="competition-legend__item">
                      <span className="competition-legend__dot competition-legend__dot--easy" aria-hidden="true" />
                      Easy
                    </span>
                    <span className="competition-legend__item">
                      <span className="competition-legend__dot competition-legend__dot--medium" aria-hidden="true" />
                      Medium
                    </span>
                    <span className="competition-legend__item">
                      <span className="competition-legend__dot competition-legend__dot--hard" aria-hidden="true" />
                      Hard
                    </span>
                  </div>

                  <p className="competition-navigation__progress">
                    <strong>{answeredCount}</strong> of {displayItems.length} answered
                  </p>

                  <ol className="competition-question-list">
                    {displayItems.map((item, index) => {
                      const answered = isSlotAccepted(item.slotId);
                      const difficultyTone = item.difficulty === 'EASY' ? 'easy' : item.difficulty === 'MEDIUM' ? 'medium' : 'hard';
                      const difficultyLabel = item.difficulty === 'EASY' ? 'Easy' : item.difficulty === 'MEDIUM' ? 'Medium' : 'Hard';
                      return (
                        <li key={item.slotId}>
                          <button
                            type="button"
                            className={`competition-question-nav${answered ? ' is-answered' : ''} competition-question-nav--${difficultyTone}`}
                            aria-label={`Question ${index + 1} ${answered ? 'Answered' : 'Unanswered'}, ${difficultyLabel} difficulty`}
                            title={`Question ${index + 1} · ${difficultyLabel}${answered ? ' · Answered' : ''}`}
                            onClick={() => {
                              const target = document.getElementById(`super-over-question-${item.slotId}`);
                              target?.scrollIntoView({ behavior: 'smooth', block: 'start' });
                            }}
                          >
                            <span className="competition-question-nav__number">{index + 1}</span>
                            <span className={`competition-question-nav__dot competition-question-nav__dot--${difficultyTone}`} aria-hidden="true" />
                            {answered && (
                              <span className="competition-question-nav__check" aria-hidden="true">
                                <svg viewBox="0 0 24 24" focusable="false">
                                  <path d="m5 12.5 4.2 4.2L19 6.8" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" />
                                </svg>
                              </span>
                            )}
                          </button>
                        </li>
                      );
                    })}
                  </ol>
                </Card>

                <div className="team-super-over-questions">
                  {displayItems.map((item) => {
                const accepted = isSlotAccepted(item.slotId);
                const pending = isSlotPending(item.slotId);
                const selectedOptionId = isSlotSelected(item.slotId);
                const locked = accepted || pending || paused || superOverStatus !== 'ACTIVE' || deadlineReached;
                const canSubmit = Boolean(selectedOptionId) && !accepted && !locked;
                return (
                  <Card className="competition-question-card" key={item.slotId} aria-labelledby={`super-over-question-${item.slotId}`}>
                    <div className="competition-question-card__topline">
                      <span className="competition-question-position">
                        Question {item.questionNumber} <span>of {displayItems.length}</span>
                      </span>
                      {accepted ? <StatusPill label="Answered · Locked" tone="positive" /> : <StatusPill label="Not answered" />}
                    </div>
                    <h2 id={`super-over-question-${item.slotId}`} className="competition-question-text">
                      <QuestionText text={item.questionText} />
                    </h2>
                    {item.mediaUrl && (
                      <QuestionImage
                        className="competition-question-media"
                        src={item.mediaUrl}
                        alt={item.mediaAltText ?? ''}
                      />
                    )}

                    <fieldset className="competition-options" disabled={locked}>
                      <legend>Select one answer</legend>
                      {item.options.map((option) => {
                        const isSelected = selectedOptionId === option.id;
                        return (
                          <label
                            key={option.id}
                            className={`competition-option${isSelected ? ' is-selected' : ''}${locked ? ' is-locked' : ''}`}
                          >
                            <input
                              type="radio"
                              name={`super-over-question-${item.slotId}`}
                              value={option.id}
                              checked={isSelected}
                              onChange={() => {
                                if (accepted || pending) return;
                                setSelectedBySlot((previous) => ({ ...previous, [item.slotId]: option.id }));
                                setSubmissionMessage('');
                                setSubmissionError('');
                              }}
                              disabled={locked}
                            />
                            <span className="competition-option__letter">{option.optionLabel}</span>
                            <span className="competition-option__text"><QuestionText text={option.optionText} /></span>
                            {option.mediaUrl && (
                              <QuestionImage
                                className="competition-option__media"
                                src={option.mediaUrl}
                                alt={option.mediaAltText ?? ''}
                              />
                            )}
                          </label>
                        );
                      })}
                    </fieldset>

                    {accepted && (
                      <p className="competition-locked-note" role="status">
                        Your answer has been accepted. This question cannot be changed.
                      </p>
                    )}

                    <div className="competition-submit-row">
                      <span className="competition-submit-row__hint">
                        {accepted ? 'Answer recorded'
                          : paused ? 'Submission paused'
                            : deadlineReached ? 'Deadline reached'
                              : !participating ? 'Team not eligible'
                                : !selectedOptionId ? 'Choose an option to submit'
                                  : 'One final answer per question'}
                      </span>
                      {!accepted && (
                        <Button
                          type="button"
                          onClick={() => void submitAnswer(item)}
                          disabled={!canSubmit || pending}
                          loading={pending}
                        >
                          Submit answer
                        </Button>
                      )}
                    </div>
                  </Card>
                );
              })}
                </div>
              </div>
            )}
          </div>
        ) : (
          <Card className="competition-status-card" role="status">
            <h2>Super Over is not accepting answers right now</h2>
            <p>The backend has not opened question submission for this Super Over.</p>
            <Link className="mv-button mv-button--secondary" to="/team">Back to Awaiting Room</Link>
          </Card>
        )}

        <footer className="team-super-over-footer">
          <Link className="mv-button mv-button--secondary" to="/team">Back to Awaiting Room</Link>
          <Link className="mv-button mv-button--ghost" to="/team/leaderboard">View leaderboard</Link>
        </footer>
      </div>
    </main>
  );
}

function findStandingTeamName(standings: SuperOverTeamView['standings'], winnerTeamId: string): string | null {
  const entry = (standings ?? []).find((candidate) => candidate.teamId === winnerTeamId);
  return entry ? entry.teamName : null;
}
