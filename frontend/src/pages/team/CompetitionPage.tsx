import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, Navigate } from 'react-router-dom';
import { getRoundQuestions } from '../../api/questionApi';
import { getAcceptedSubmissions, submitAnswer } from '../../api/submissionApi';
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
import type {
  TeamAcceptedSubmissionView,
  TeamQuestionView,
  TeamStateView,
} from '../../types/api';
import { CompetitionCosmos } from './CompetitionCosmos';
import './competition.css';

const STATE_REFRESH_MS = 5_000;

/** Main competition consists of four rounds (PRD); used only for the chip. */
const MAIN_ROUND_TOTAL = 4;

type AcceptedByQuestion = Record<string, TeamAcceptedSubmissionView>;

type DifficultyTone = 'easy' | 'medium' | 'hard' | 'neutral';

interface DifficultyMeta {
  label: string;
  tone: DifficultyTone;
}

/**
 * Difficulty labels are derived from the backend question payload
 * (`TeamQuestionView.difficulty`) - nothing is hardcoded per question.
 */
const DIFFICULTY_META: Record<string, DifficultyMeta> = {
  EASY: { label: 'Easy', tone: 'easy' },
  MEDIUM: { label: 'Medium', tone: 'medium' },
  HARD: { label: 'Hard', tone: 'hard' },
};

function difficultyMeta(value: string | null | undefined): DifficultyMeta {
  if (!value) return { label: 'Unrated', tone: 'neutral' };
  const known = DIFFICULTY_META[value.toUpperCase()];
  if (known) return known;
  return {
    label: value.charAt(0).toUpperCase() + value.slice(1).toLowerCase(),
    tone: 'neutral',
  };
}

function toAcceptedByQuestion(items: TeamAcceptedSubmissionView[]): AcceptedByQuestion {
  return Object.fromEntries(items.map((item) => [item.questionId, item]));
}

function describeApiError(error: ApiRequestError, context: 'state' | 'questions' | 'submission'): string {
  if (error.kind === 'network') return 'Unable to connect to competition services. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) {
    return context === 'submission'
      ? 'The server did not permit this submission. Round access and eligibility are checked by the server.'
      : 'This team cannot access the current round.';
  }
  if (error.status === 404) return 'The current round data is unavailable. Please retry.';
  if (error.status === 409) return 'The round state changed before the request completed. Refreshing the latest state.';
  if (error.status === 503) return 'Competition services are temporarily unavailable. Please retry.';
  return error.message || 'Competition data could not be loaded. Please retry.';
}

function formatServerTime(remainingSeconds: number): string {
  const safeSeconds = Number.isFinite(remainingSeconds) ? Math.max(0, Math.floor(remainingSeconds)) : 0;
  const minutes = Math.floor(safeSeconds / 60).toString().padStart(2, '0');
  const seconds = (safeSeconds % 60).toString().padStart(2, '0');
  return `${minutes}:${seconds}`;
}

function TrophyIcon({ className }: { className?: string }) {
  return (
    <svg className={className} viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path d="M8 4h8v5.2a4 4 0 0 1-8 0V4Z" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinejoin="round" />
      <path d="M8 5.4H4.6v1.8A4 4 0 0 0 8.4 11M16 5.4h3.4v1.8a4 4 0 0 1-3.8 3.8" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" />
      <path d="M12 13.4V17m-2.6 3h5.2M9.8 17h4.4" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" />
    </svg>
  );
}

function ClockIcon() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <circle cx="12" cy="12" r="8.4" fill="none" stroke="currentColor" strokeWidth="1.7" />
      <path d="M12 7.4V12l3.1 2" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

function GridIcon() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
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

function CheckIcon() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path d="m5.5 12.5 4.2 4.2 8.8-9.4" fill="none" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

function RocketIcon() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path d="M13.4 4.5c2.5-1.4 4.6-1.3 5.8-1.1.2 1.2.3 3.3-1.1 5.8-1.1 1.9-3 3.9-5.4 5.6l-4-4c1.8-2.4 3.8-4.2 4.7-6.3Z" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinejoin="round" />
      <path d="m8.7 10.8-3 .6-1.9 3.4 3.9 1.1m3.4 3.4 1.1 3.9 3.4-1.9.6-3M7.2 16.8 4.5 19.5" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" />
      <circle cx="15.4" cy="7.4" r="1.25" fill="none" stroke="currentColor" strokeWidth="1.4" />
    </svg>
  );
}

function StatusPill({ label, tone = 'neutral' }: { label: string; tone?: 'neutral' | 'positive' | 'warning' | 'blocked' }) {
  return (
    <span className={`competition-lock-pill competition-lock-pill--${tone}`}>
      <span className="competition-lock-pill__dot" aria-hidden="true" />
      {label}
    </span>
  );
}

export function CompetitionPage() {
  const auth = useAuth();
  const isTeamSession = auth.status === 'authenticated' && auth.user?.role === 'TEAM';
  const [teamState, setTeamState] = useState<TeamStateView | null>(null);
  const [initialLoading, setInitialLoading] = useState(true);
  const [stateError, setStateError] = useState<ApiRequestError | null>(null);
  const [stateRefreshError, setStateRefreshError] = useState<ApiRequestError | null>(null);
  const [stateRetry, setStateRetry] = useState(0);
  const [questions, setQuestions] = useState<TeamQuestionView[]>([]);
  const [questionsLoading, setQuestionsLoading] = useState(false);
  const [questionsError, setQuestionsError] = useState<ApiRequestError | null>(null);
  const [acceptedByQuestion, setAcceptedByQuestion] = useState<AcceptedByQuestion>({});
  const [acceptedRoundId, setAcceptedRoundId] = useState<string | null>(null);
  const [submissionSyncError, setSubmissionSyncError] = useState<ApiRequestError | null>(null);
  const [selectedByQuestion, setSelectedByQuestion] = useState<Record<string, string>>({});
  const [uncertainByQuestion, setUncertainByQuestion] = useState<Record<string, boolean>>({});
  const [pendingByQuestion, setPendingByQuestion] = useState<Record<string, boolean>>({});
  const [submissionMessage, setSubmissionMessage] = useState('');
  const [submissionError, setSubmissionError] = useState('');
  const [currentQuestionIndex, setCurrentQuestionIndex] = useState(0);
  const [timerBaseline, setTimerBaseline] = useState<{ roundId: string | null; seconds: number }>({
    roundId: null,
    seconds: 0,
  });
  const hasStateRef = useRef(false);
  const submittingQuestionsRef = useRef(new Set<string>());
  const questionsLoadedForRoundRef = useRef<string | null>(null);
  const prevRoundIdRef = useRef<string | null>(null);
  const roundIdRef = useRef<string | null>(null);

  const retryAll = () => setStateRetry((value) => value + 1);

  // --- State and round computations ---
  const round = teamState?.round ?? null;
  const roundId = round?.roundId ?? null;
  roundIdRef.current = roundId;
  const eligible = teamState?.participation?.status === 'ELIGIBLE';
  const roundIsLive = round?.status === 'ACTIVE' || round?.status === 'PAUSED';
  const paused = Boolean(teamState?.paused || round?.status === 'PAUSED');
  const deadlineReached = round?.status === 'ROUND_CLOSED' || round?.remainingSeconds === 0;

  // --- useCountdown hook: moved above all conditional returns to preserve
  // React hook order on every render. This fixes the "Rendered more hooks
  // than during the previous render" error. The hook handles null deadlineAt
  // and pausedSnapshot safely.
  const { remainingSeconds: countdownRemaining } = useCountdown({
    deadlineAt: round?.deadlineAt ?? null,
    serverTime: teamState?.serverTime ?? null,
    paused,
    pausedSnapshot: round?.remainingSeconds ?? null,
    startWhenReady: false,
  });

  const timerValue = formatServerTime(deadlineReached ? 0 : (countdownRemaining ?? round?.remainingSeconds ?? 0));
  const remainingForProgress = deadlineReached ? 0 : (countdownRemaining ?? round?.remainingSeconds ?? 0);

  // The team state does not expose the full round duration, so the progress
  // indicator is anchored to the largest remaining value observed for this
  // round (server values only) and drains from there. Purely visual.
  useEffect(() => {
    setTimerBaseline((previous) => {
      const seconds = Math.max(0, remainingForProgress);
      if (previous.roundId !== roundId) return { roundId, seconds };
      if (seconds > previous.seconds) return { roundId, seconds };
      return previous;
    });
  }, [roundId, remainingForProgress]);

  const timerProgress = timerBaseline.roundId === roundId && timerBaseline.seconds > 0
    ? Math.min(1, Math.max(0, remainingForProgress / timerBaseline.seconds))
    : 0;

  // Reset round-specific state when the active round changes.
  useEffect(() => {
    const previousRoundId = prevRoundIdRef.current;
    prevRoundIdRef.current = roundId;
    if (previousRoundId === roundId) return;
    // Skip the initial null -> first-round transition to avoid wiping in-flight poll results.
    if (previousRoundId === null) return;

    setQuestions([]);
    setQuestionsError(null);
    setQuestionsLoading(false);
    setAcceptedByQuestion({});
    setAcceptedRoundId(null);
    setSubmissionSyncError(null);
    setSelectedByQuestion({});
    setUncertainByQuestion({});
    setPendingByQuestion({});
    setSubmissionMessage('');
    setSubmissionError('');
    setCurrentQuestionIndex(0);
    submittingQuestionsRef.current.clear();
    questionsLoadedForRoundRef.current = null;
  }, [roundId]);

  // --- Poll: fetch team state, accepted submissions, and round questions from server ---
  useEffect(() => {
    if (!isTeamSession) return undefined;
    let active = true;
    let timeoutId: number | undefined;
    let consecutiveFailures = 0;

    const poll = async () => {
      try {
        const nextState = await getTeamState();
        if (!active) return;
        setTeamState(nextState);
        setStateError(null);
        setStateRefreshError(null);
        hasStateRef.current = true;
        consecutiveFailures = 0;

        const nextRoundId = nextState.round?.roundId;
        if (nextRoundId && nextState.participation?.status === 'ELIGIBLE') {
          try {
            const latestAccepted = await getAcceptedSubmissions(nextRoundId);
            if (!active) return;
            if (roundIdRef.current && roundIdRef.current !== nextRoundId) return;
            setAcceptedByQuestion((previous) => ({ ...previous, ...toAcceptedByQuestion(latestAccepted) }));
            setAcceptedRoundId(nextRoundId);
            setSubmissionSyncError(null);
          } catch (error) {
            if (!active) return;
            if (roundIdRef.current && roundIdRef.current !== nextRoundId) return;
            setSubmissionSyncError(normalizeError(error));
          }
          // --- Fetch round questions ---
          const shouldShowLoading = questionsLoadedForRoundRef.current !== nextRoundId;
          try {
            if (shouldShowLoading) setQuestionsLoading(true);
            const latestQuestions = await getRoundQuestions(nextRoundId);
            if (!active) return;
            if (roundIdRef.current && roundIdRef.current !== nextRoundId) {
              if (shouldShowLoading) setQuestionsLoading(false);
              return;
            }
            setQuestions(latestQuestions);
            questionsLoadedForRoundRef.current = nextRoundId;
            setQuestionsError(null);
            setQuestionsLoading(false);
          } catch (error) {
            if (!active) return;
            if (roundIdRef.current && roundIdRef.current !== nextRoundId) {
              if (shouldShowLoading) setQuestionsLoading(false);
              return;
            }
            const normalized = normalizeError(error);
            setQuestionsError(normalized);
            setQuestionsLoading(false);
          }
        } else {
          setAcceptedByQuestion({});
          setAcceptedRoundId(nextRoundId ?? null);
          setQuestions([]);
          setQuestionsLoading(false);
          setQuestionsError(null);
          setSubmissionSyncError(null);
        }
      } catch (error) {
        if (!active) return;
        const normalized = normalizeError(error);
        if (hasStateRef.current) setStateRefreshError(normalized);
        else setStateError(normalized);
        consecutiveFailures += 1;
      } finally {
        if (active) {
          setInitialLoading(false);
          timeoutId = window.setTimeout(
            () => { void poll(); },
            computePollingDelayMs(STATE_REFRESH_MS, consecutiveFailures),
          );
        }
      }
    };

    setInitialLoading(!hasStateRef.current);
    void poll();

    return () => {
      active = false;
      if (timeoutId !== undefined) window.clearTimeout(timeoutId);
    };
  }, [isTeamSession, stateRetry]);

  // --- Early return checks (auth, loading, state) ---
  if (auth.status === 'loading') return <StatusView label="Checking your team session" />;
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

  if (initialLoading) return <StatusView label="Loading live competition state" />;
  if (!teamState && stateError) {
    return (
      <StatusView
        title="Competition unavailable"
        message={describeApiError(stateError, 'state')}
        action={<Button variant="secondary" onClick={() => setStateRetry((value) => value + 1)}>Try again</Button>} />
    );
  }
  if (!teamState) return <StatusView label="Loading live competition state" />;

  if (teamState.competitionStatus === 'COMPLETED' || teamState.competitionStatus === 'ARCHIVED' || teamState.competitionStatus === 'CANCELLED') {
    return <Navigate to="/team?competition=ended" replace />;
  }

  if (round?.status === 'ROUND_CLOSED' || round?.status === 'RESULTS_PENDING'
    || round?.status === 'RESULTS_VERIFIED' || round?.status === 'RESULTS_PUBLISHED') {
    return <Navigate to="/team/results" replace />;
  }
  if (!roundId || !eligible || !roundIsLive) return <Navigate to="/team" replace />;

  // --- Main competition content ---
  const activeRound = round?.status === 'ACTIVE';
  const roundName = round?.name ?? (round?.roundNumber ? `Round ${round.roundNumber}` : 'Current round');

  // Compute current question and accepted state.
  const currentQuestions = round?.roundId === roundId ? questions : [];
  const currentAccepted = acceptedRoundId === roundId ? acceptedByQuestion : {};
  const currentQuestion = currentQuestions[currentQuestionIndex] ?? null;

  const selectedOptionId = currentQuestion
    ? currentAccepted[currentQuestion.id]?.selectedOptionId ?? selectedByQuestion[currentQuestion.id] ?? ''
    : '';
  const questionAccepted = currentQuestion ? Boolean(currentAccepted[currentQuestion.id]) : false;
  const questionUncertain = currentQuestion ? Boolean(uncertainByQuestion[currentQuestion.id]) : false;
  const questionPending = currentQuestion ? Boolean(pendingByQuestion[currentQuestion.id]) : false;
  const selectionLocked = questionAccepted || questionPending || paused || !activeRound
    || deadlineReached || !eligible || Boolean(submissionSyncError) || Boolean(stateRefreshError);
  const canSubmitCurrent = Boolean(currentQuestion && selectedOptionId && !selectionLocked);
  const currentDifficulty = difficultyMeta(currentQuestion?.difficulty);
  const answeredCount = Object.keys(currentAccepted).length;

  const handleSubmit = async () => {
    if (!currentQuestion || !roundId) return;
    const selectedOptionIdForQuestion = acceptedByQuestion[currentQuestion.id]?.selectedOptionId
      ?? selectedByQuestion[currentQuestion.id];
    if (!selectedOptionIdForQuestion) return;
    if (questionAccepted || paused || !activeRound || deadlineReached || !eligible || submissionSyncError || stateRefreshError) return;
    if (submittingQuestionsRef.current.has(currentQuestion.id)) return;

    submittingQuestionsRef.current.add(currentQuestion.id);
    setPendingByQuestion((previous) => ({ ...previous, [currentQuestion.id]: true }));
    setSubmissionMessage('');
    setSubmissionError('');

    try {
      const response = await submitAnswer(roundId, currentQuestion.id, {
        selectedOptionId: selectedOptionIdForQuestion,
      });
      setAcceptedByQuestion((previous) => ({
        ...previous,
        [currentQuestion.id]: {
          questionId: currentQuestion.id,
          selectedOptionId: selectedOptionIdForQuestion,
          status: 'ACCEPTED',
        },
      }));
      setSelectedByQuestion((previous) => ({ ...previous, [currentQuestion.id]: selectedOptionIdForQuestion }));
      setUncertainByQuestion((previous) => ({ ...previous, [currentQuestion.id]: false }));
      setSubmissionMessage(response.alreadyAccepted
        ? 'This answer was already recorded and remains locked.'
        : 'Answer accepted. This question is now locked.');
    } catch (error) {
      const normalized = normalizeError(error);
      setUncertainByQuestion((previous) => ({ ...previous, [currentQuestion.id]: true }));
      setSubmissionError(describeApiError(normalized, 'submission'));
    } finally {
      submittingQuestionsRef.current.delete(currentQuestion.id);
      setPendingByQuestion((previous) => ({ ...previous, [currentQuestion.id]: false }));
    }
  };

  const statusLabel = questionAccepted
    ? 'Answered · Locked'
    : paused
      ? 'Paused'
      : deadlineReached
        ? 'Closed'
        : questionPending
          ? 'Submitting'
          : 'Not answered';
  const statusTone = questionAccepted
    ? 'positive'
    : paused || questionPending
      ? 'warning'
      : deadlineReached
        ? 'blocked'
        : 'neutral';

  return (
    <main className="team-room-shell competition-shell">
      <CompetitionCosmos />
      <div className="competition-content">
        <header className="competition-header">
          <Link className="competition-brand" to="/team" aria-label="MathVerse Team Portal">
            <span className="competition-brand__logo-frame"><BrandLogo /></span>
            <span className="competition-brand__divider" aria-hidden="true" />
            <span className="competition-brand__name">Math<span>Verse</span></span>
          </Link>
          <div className="competition-header__meta">
            {round?.roundNumber ? (
              <span className="competition-round-chip">
                <TrophyIcon />
                <span className="competition-round-chip__text">Round {round.roundNumber}</span>
                <span className="competition-round-chip__total" aria-hidden="true">/ {MAIN_ROUND_TOTAL}</span>
              </span>
            ) : null}
          </div>
        </header>

        <div className="competition-heading-row">
          <div className="competition-round-heading">
            <p className="competition-round-eyebrow">Live Competition</p>
            <h1>{roundName}</h1>
          </div>
          <div
            className={`competition-timer${paused ? ' competition-timer--paused' : ''}`}
            role="group"
            aria-label="Server-authoritative round timer"
          >
            <span className="competition-timer__icon" aria-hidden="true"><ClockIcon /></span>
            <span className="competition-timer__label">{paused ? 'Timer paused' : 'Time remaining'}</span>
            <strong className="competition-timer__value" aria-live="off">{timerValue}</strong>
            <span
              className="competition-timer__track"
              role="progressbar"
              aria-label="Round time remaining"
              aria-valuemin={0}
              aria-valuemax={100}
              aria-valuenow={Math.round(timerProgress * 100)}
            >
              <span
                className="competition-timer__fill"
                style={{ width: `${(timerProgress * 100).toFixed(1)}%` }}
              />
            </span>
          </div>
        </div>

        {stateRefreshError && (
          <div className="competition-alert" role="status">
            <span>{describeApiError(stateRefreshError, 'state')} Showing the latest available state.</span>
            <Button variant="ghost" onClick={() => setStateRetry((value) => value + 1)}>Retry sync</Button>
          </div>
        )}

        {questionsLoading ? (
          <Card className="competition-status-card">
            <LoadingIndicator label="Loading published questions and accepted answers" />
          </Card>
        ) : questionsError ? (
          <Card className="competition-status-card" role="alert">
            <h2>Round questions unavailable</h2>
            <p>{describeApiError(questionsError, 'questions')}</p>
            <Button variant="secondary" onClick={() => { questionsLoadedForRoundRef.current = null; setQuestionsError(null); setStateRetry((value) => value + 1); }}>Try again</Button>
            <Link className="mv-button mv-button--ghost" to="/team">Back to Awaiting Room</Link>
          </Card>
        ) : submissionSyncError ? (
          <Card className="competition-status-card" role="alert">
            <h2>Submission state unavailable</h2>
            <p>{describeApiError(submissionSyncError, 'questions')} New answers are temporarily disabled until accepted answers can be checked.</p>
            <Button variant="secondary" onClick={retryAll}>Retry synchronization</Button>
          </Card>
        ) : computeHasNoQuestions(questionsLoading, round?.roundId, roundId, currentQuestions, questionsError) ? (
          <Card className="competition-status-card" role="status">
            <h2>No published questions are available.</h2>
            <p>The server has not returned questions for this round.</p>
          </Card>
        ) : (
          <div className="competition-layout">
            <Card className="competition-navigation" aria-label="Round questions">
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
                <strong>{answeredCount}</strong> of {currentQuestions.length} answered
              </p>

              <ol className="competition-question-list">
                {currentQuestions.map((question, index) => {
                  const answered = Boolean(currentAccepted[question.id]);
                  const selected = index === currentQuestionIndex;
                  const difficulty = difficultyMeta(question.difficulty);
                  const navLocked = answered || paused || deadlineReached || !activeRound;
                  return (
                    <li key={question.id}>
                      <button
                        type="button"
                        className={`competition-question-nav${selected ? ' is-current' : ''}${answered ? ' is-answered' : ''}${navLocked ? ' is-locked' : ''} competition-question-nav--${difficulty.tone}`}
                        aria-current={selected ? 'step' : undefined}
                        aria-label={`Question ${index + 1} ${answered ? 'Answered' : 'Unanswered'}${navLocked ? ', locked' : ''}, ${difficulty.label} difficulty`}
                        title={`Question ${index + 1} · ${difficulty.label}${answered ? ' · Answered' : ''}`}
                        onClick={() => {
                          setCurrentQuestionIndex(index);
                          setSubmissionMessage('');
                          setSubmissionError('');
                        }}
                      >
                        <span className="competition-question-nav__number">{index + 1}</span>
                        <span
                          className={`competition-question-nav__dot competition-question-nav__dot--${difficulty.tone}`}
                          aria-hidden="true"
                        />
                        {answered && (
                          <span className="competition-question-nav__check" aria-hidden="true">
                            <CheckIcon />
                          </span>
                        )}
                      </button>
                    </li>
                  );
                })}
              </ol>

              <Link className="competition-leaderboard-link" to="/team/leaderboard">
                <span className="competition-leaderboard-link__icon" aria-hidden="true"><TrophyIcon /></span>
                <span className="competition-leaderboard-link__text">Leaderboard</span>
                <ChevronRightIcon className="competition-leaderboard-link__chevron" />
              </Link>
            </Card>

            {currentQuestion && (
              <Card className="competition-question-card" aria-labelledby={`competition-question-${currentQuestion.id}`}>
                <div className="competition-question-card__topline">
                  <div className="competition-question-card__badges">
                    <span className={`competition-difficulty competition-difficulty--${currentDifficulty.tone}`}>
                      <span className="competition-difficulty__dot" aria-hidden="true" />
                      {currentDifficulty.label}
                    </span>
                    <span className="competition-question-position">
                      Question {currentQuestionIndex + 1} <span>of {currentQuestions.length}</span>
                    </span>
                  </div>
                  <StatusPill label={statusLabel} tone={statusTone} />
                </div>

                <h2 id={`competition-question-${currentQuestion.id}`} className="competition-question-text">
                  <QuestionText text={currentQuestion.questionText} />
                </h2>
                {currentQuestion.mediaUrl && (
                  <QuestionImage
                    className="competition-question-media"
                    src={currentQuestion.mediaUrl}
                    alt={currentQuestion.mediaAltText ?? ''}
                  />
                )}

                {paused && (
                  <div className="competition-state-banner competition-state-banner--paused" role="status">
                    The round is paused. The server timer is frozen and answers cannot be submitted.
                  </div>
                )}
                {!paused && deadlineReached && (
                  <div className="competition-state-banner competition-state-banner--closed" role="status">
                    The round deadline has been reached. Answer submission is closed.
                  </div>
                )}

                {submissionError && <p className="competition-error" role="alert">{submissionError}</p>}
                {submissionMessage && <p className="competition-confirmation" role="status">{submissionMessage}</p>}

                <fieldset className="competition-options" disabled={selectionLocked}>
                  <legend>Select one answer</legend>
                  {currentQuestion.options.map((option) => {
                    const isSelected = selectedOptionId === option.id;
                    return (
                      <label
                        key={option.id}
                        className={`competition-option${isSelected ? ' is-selected' : ''}${selectionLocked ? ' is-locked' : ''}`}
                      >
                        <input
                          type="radio"
                          name={`competition-question-${currentQuestion.id}`}
                          value={option.id}
                          checked={isSelected}
                          onChange={() => {
                            if (questionAccepted || questionPending) return;
                            setSelectedByQuestion((previous) => ({ ...previous, [currentQuestion.id]: option.id }));
                            setUncertainByQuestion((previous) => ({ ...previous, [currentQuestion.id]: false }));
                            setSubmissionMessage('');
                            setSubmissionError('');
                          }}
                          disabled={selectionLocked}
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

                {questionAccepted && (
                  <p className="competition-locked-note" role="status">
                    Your answer has been accepted. This question cannot be changed.
                  </p>
                )}

                <div className="competition-submit-row">
                  <span className="competition-submit-row__hint">
                    {questionAccepted ? 'Answer recorded'
                      : paused ? 'Submission paused'
                        : deadlineReached ? 'Deadline reached'
                          : !eligible ? 'Team not eligible'
                            : !selectedOptionId ? 'Choose an option to submit'
                              : questionUncertain ? 'Submission was uncertain. Retry the same answer.'
                                : 'One final answer per question'}
                  </span>
                  {!questionAccepted && (
                    <Button
                      type="button"
                      className="competition-submit"
                      onClick={() => void handleSubmit()}
                      disabled={questionUncertain ? (questionPending || !selectedOptionId || paused || !activeRound || deadlineReached || !eligible || Boolean(submissionSyncError) || Boolean(stateRefreshError)) : (!canSubmitCurrent || questionPending)}
                      loading={questionPending}
                    >
                      <RocketIcon />
                      {questionUncertain ? 'Retry same answer' : 'Submit answer'}
                    </Button>
                  )}
                </div>
              </Card>
            )}
          </div>
        )}
      </div>
    </main>
  );
}

function computeHasNoQuestions(
  questionsLoading: boolean,
  questionsRoundId: string | null,
  roundId: string | null,
  currentQuestions: TeamQuestionView[],
  questionsError: ApiRequestError | null,
): boolean {
  return (
    !questionsLoading
    && questionsRoundId === roundId
    && currentQuestions.length === 0
    && !questionsError
  );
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
    <main className="competition-status-view">
      <CompetitionCosmos />
      <Card className="competition-status-view__card" role={message ? 'alert' : undefined}>
        <BrandLogo />
        {label && <LoadingIndicator label={label} />}
        {title && <h1>{title}</h1>}
        {message && <p>{message}</p>}
        {action}
      </Card>
    </main>
  );
}
