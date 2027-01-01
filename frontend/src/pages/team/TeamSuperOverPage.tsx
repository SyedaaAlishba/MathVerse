import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Link, Navigate } from 'react-router-dom';
import { getCurrentSuperOverQuestion, getTeamSuperOver, submitSuperOverAnswer, getTeamAcceptedAnswers, getTeamSelectedOptions } from '../../api/superOverApi';
import { getTeamState } from '../../api/teamApi';
import { normalizeError, type ApiRequestError } from '../../api/httpClient';
import { computePollingDelayMs } from '../../utils/pollingBackoff';
import { useCountdown } from '../../hooks/useCountdown';
import { BrandLogo } from '../../components/common/BrandLogo';
import { CosmicBackdrop } from '../../components/common/CosmicBackdrop';
import { CompetitionCosmos } from './CompetitionCosmos';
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
  const [questionRefreshCount, setQuestionRefreshCount] = useState(0);
  const [currentQuestionIndex, setCurrentQuestionIndex] = useState(0);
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

  // Server-backed restoration: persisted accepted answers per slot and selected options
  const [restoredFromServer, setRestoredFromServer] = useState(false);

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
          // Transient 404: if we already have a valid snapshot, preserve it and show a warning
          // rather than immediately clearing everything.
          if (normalized.status === 404) {
            if (hasSnapshotRef.current) {
              // Preserve the last known good state; show a refresh warning instead of clearing.
              setRefreshError(normalized);
            } else {
              // Initial load — genuine absence of Super Over.
              setSuperOver(null);
              hasSnapshotRef.current = true;
              setLoadError(null);
              setRefreshError(normalized);
            }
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
  }, [isTeamSession, superOverTieBreakId, superOverIsPlayable, questionRefreshCount]);

  // ---------------------------------------------------------------------------
  // Restore accepted answers and selected options from server after mount / refresh / re-entry.
  // ---------------------------------------------------------------------------
  useEffect(() => {
    if (!isTeamSession || !superOver || !superOverIsPlayable) {
      setRestoredFromServer(false);
      return undefined;
    }

    // Avoid re-restoring if we already did (idempotent).
    if (restoredFromServer) return undefined;

    void Promise.allSettled([
      getTeamAcceptedAnswers()
        .then((accepted) => {
          const acceptedBySlotRestored: Record<string, boolean> = {};
          Object.entries(accepted ?? {}).forEach(
            ([slotId, acceptedFlag]) => (acceptedBySlotRestored[String(slotId)] = acceptedFlag === true)
          );
          setAcceptedBySlot(acceptedBySlotRestored);
        })
        .catch((err) => setSubmissionError(errorMessage(normalizeError(err), 'submission'))),
      getTeamSelectedOptions()
        .then((selected) => {
          const selectedBySlotRestored: Record<string, string> = {};
          Object.entries(selected ?? {}).forEach(
            ([slotId, optionId]) => (selectedBySlotRestored[String(slotId)] = String(optionId))
          );
          setSelectedBySlot(selectedBySlotRestored);
        })
        .catch((err) => setSubmissionError(errorMessage(normalizeError(err), 'submission'))),
    ]).then((results) => {
      // Only mark restoration complete if both promises fulfilled successfully.
      const bothFulfilled = results.every(
        (r) => r.status === 'fulfilled'
      );
      if (bothFulfilled) {
        setRestoredFromServer(true);
      }
      // If either rejected, keep restoredFromServer false for retry on next mount/refresh.
    });
  }, [isTeamSession, superOver, superOverIsPlayable, restoredFromServer]);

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

  const timerTotalSecondsRef = useRef<number | null>(null);
  const effectiveRemaining = countdownRemaining ?? (paused ? pausedSnapshot : null) ?? 0;
  if (effectiveRemaining > 0 && (timerTotalSecondsRef.current === null || effectiveRemaining > timerTotalSecondsRef.current)) {
    timerTotalSecondsRef.current = effectiveRemaining;
  }
  const timerProgress = timerTotalSecondsRef.current && timerTotalSecondsRef.current > 0
    ? Math.max(0, Math.min(1, effectiveRemaining / timerTotalSecondsRef.current))
    : 0;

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
    if (isSlotAccepted(item.slotId)) return; // already accepted — cannot change
    submittingSlotsRef.current.add(item.slotId);
    setPendingBySlot((previous) => ({ ...previous, [item.slotId]: true }));
    setSubmissionMessage('');
    setSubmissionError('');
    try {
      const response = await submitSuperOverAnswer(item.slotId, { selectedOptionId });
      // Server confirmed already-accepted: restore and keep locked
      if (response.alreadyAccepted) {
        setAcceptedBySlot((previous) => ({ ...previous, [item.slotId]: true }));
        setSelectedBySlot((previous) => ({ ...previous, [item.slotId]: selectedOptionId }));
        setSubmissionMessage('This answer was already recorded and remains locked.');
      } else {
        setAcceptedBySlot((previous) => ({ ...previous, [item.slotId]: true }));
        setSelectedBySlot((previous) => ({ ...previous, [item.slotId]: selectedOptionId }));
        setSubmissionMessage('Answer accepted. This question is now locked.');
      }
    } catch (error) {
      const normalized = normalizeError(error);
      // Preserve the selected option and represent the result as uncertain.
      // The option remains visible and locked-to-submission; user can retry with same option.
      setSubmissionError(errorMessage(normalized, 'submission'));
      // Keep the selected option visible; do NOT clear selectedBySlot.
      // The slot will render as "uncertain — submitted but not yet accepted by server".
    } finally {
      submittingSlotsRef.current.delete(item.slotId);
      setPendingBySlot((previous) => ({ ...previous, [item.slotId]: false }));
    }
  };

  const isSlotAccepted = (slotId: string) => Boolean(acceptedBySlot[slotId]);
  const isSlotPending = (slotId: string) => Boolean(pendingBySlot[slotId]);
  const isSlotSelected = (slotId: string) => selectedBySlot[slotId] ?? '';
  const answeredCount = displayItems.filter((item) => isSlotAccepted(item.slotId)).length;
  const safeQuestionIndex = currentQuestionIndex < displayItems.length ? currentQuestionIndex : 0;
  const currentItem = displayItems[safeQuestionIndex] ?? null;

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
  const isCompleted = superOver.status === 'COMPLETED';
  const winnerTeamId = superOver.winnerTeamId ?? null;
  const winnerStanding = winnerTeamId
    ? superOver.standings.find((standing) => standing.teamId === winnerTeamId)
    : undefined;
  /** The winner is confirmed only when its team id actually resolves to a standing. */
  const winnerIsConfirmed = Boolean(winnerStanding);

  const winnerName = isCompleted && winnerIsConfirmed
    ? (winnerStanding?.teamName ?? null)
    : null;

  /** Team names at a given dynamic placement (ties share a position). */
  const teamsAtPlacement = (placement: number): string[] =>
    (superOver.standings ?? [])
      .filter((standing) => standing.placement === placement)
      .map((standing) => standing.teamName);

  /** Winner's placement in the standings (defaults to 1 when not confirmed). */
  const winnerPlacement = winnerIsConfirmed ? (winnerStanding?.placement ?? 1) : 1;

  /** Placement values strictly after the confirmed winner, sorted ascending. */
  const placementsAfterWinner = winnerIsConfirmed
    ? uniquePlacements(superOver.standings).filter((placement) => placement > winnerPlacement)
    : [];

  /** All placement values for an unresolved Super Over, sorted ascending. */
  const unresolvedPlacements =
    superOverStatus === 'UNRESOLVED' ? uniquePlacements(superOver.standings) : [];

  /**
   * Renders one placement group (rank medallion + placement label + tied team
   * names) as a single grid cell so the placements spread across the result
   * card instead of collapsing into a narrow shrink-to-fit column. Returns
   * null when the placement has no teams.
   */
  const renderPlacementGroup = (placement: number, keyPrefix: string): ReactNode => {
    const teams = teamsAtPlacement(placement);
    if (teams.length === 0) return null;
    const ordinal = placementOrdinal(placement);
    const tone = placement === 1
      ? ' team-super-over-placement--first'
      : placement === 2
        ? ' team-super-over-placement--second'
        : placement === 3
          ? ' team-super-over-placement--third'
          : '';
    return (
      <div className={`team-super-over-placement${tone}`} key={`${keyPrefix}-${placement}`}>
        {ordinal && (
          <span className="team-super-over-placement__rank" aria-hidden="true">{ordinal}</span>
        )}
        <h3 className="team-super-over-placement__label">{placementLabel(placement)}</h3>
        <p className="team-super-over-placement__team">{teams.join(', ')}</p>
      </div>
    );
  };

  return (
    <main className={`team-room-shell team-super-over-shell${ended ? ' team-super-over-shell--result' : ''}${playable ? ' competition-shell' : ''}`}>
      {ended && <CosmicBackdrop />}
      {playable && <CompetitionCosmos />}
      <div className={`team-room-content team-super-over-content${playable ? ' competition-content' : ''}`}>
        {playable ? (
          <>
            <header className="competition-header">
              <Link className="competition-brand" to="/team" aria-label="MathVerse Team Portal">
                <span className="competition-brand__logo-frame"><BrandLogo /></span>
                <span className="competition-brand__divider" aria-hidden="true" />
                <span className="competition-brand__name">Math<span>Verse</span></span>
              </Link>
              <div className="competition-header__meta">
                <span className="competition-round-chip">
                  <span className="competition-round-chip__text">Super Over</span>
                </span>
              </div>
            </header>

            <div className="competition-heading-row">
              <div className="competition-round-heading">
                <p className="competition-round-eyebrow">Team Portal · Tie-Break</p>
                <h1 id="team-super-over-title">Super Over</h1>
              </div>
              <div
                className={`competition-timer${paused ? ' competition-timer--paused' : ''}`}
                role="group"
                aria-label="Server-authoritative Super Over timer"
              >
                <span className="competition-timer__icon" aria-hidden="true">
                  <svg viewBox="0 0 24 24" focusable="false">
                    <circle cx="12" cy="13" r="8" fill="none" stroke="currentColor" strokeWidth="1.8" />
                    <path d="M12 9v4.2l2.8 1.6M9.5 3h5" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" />
                  </svg>
                </span>
                <span className="competition-timer__label">{paused ? 'Timer paused' : 'Time remaining'}</span>
                <strong className="competition-timer__value" aria-live="off">{timerValue}</strong>
                <span
                  className="competition-timer__track"
                  role="progressbar"
                  aria-label="Super Over time remaining"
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
          </>
        ) : (
          <>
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
              <h1
                id="team-super-over-title"
                className={ended ? 'team-super-over-result-title' : undefined}
              >
                {ended ? (
                  <>
                    Super Over <span>Result</span>
                  </>
                ) : (
                  'Super Over'
                )}
              </h1>
              {!ended && awaitingStart && (
                <p>A verified tie-break is prepared and waiting for the Admin to start it.</p>
              )}
            </section>
          </>
        )}

        {refreshError && (
          <div className="team-room-connection" role="status">
            <span>{errorMessage(refreshError, 'state')} Showing the most recent state.</span>
            <Button variant="ghost" onClick={() => setRetryCount((count) => count + 1)}>Retry</Button>
          </div>
        )}

        {ended ? (
          <Card
            className={`team-super-over-result-card${isCompleted ? ' team-super-over-result-card--completed' : ' team-super-over-result-card--unresolved'}`}
            role="status"
          >
            <div className="team-super-over-result-card__trophy" aria-hidden="true">
              <svg viewBox="0 0 220 176" focusable="false">
                <defs>
                  <radialGradient id="mv-trophy-back-glow" cx="50%" cy="44%" r="48%">
                    <stop offset="0%" stopColor="#FFE58F" stopOpacity="0.48" />
                    <stop offset="42%" stopColor="#FA9032" stopOpacity="0.22" />
                    <stop offset="100%" stopColor="#6C3CFC" stopOpacity="0" />
                  </radialGradient>
                  <linearGradient id="mv-trophy-gold-body" x1="0%" y1="0%" x2="100%" y2="0%">
                    <stop offset="0%" stopColor="#B86B14" />
                    <stop offset="18%" stopColor="#F5B841" />
                    <stop offset="36%" stopColor="#FFF4B8" />
                    <stop offset="52%" stopColor="#FFD15C" />
                    <stop offset="78%" stopColor="#D9821E" />
                    <stop offset="100%" stopColor="#8F4E0B" />
                  </linearGradient>
                  <linearGradient id="mv-trophy-gold-vertical" x1="0%" y1="0%" x2="0%" y2="100%">
                    <stop offset="0%" stopColor="#FFF7C8" />
                    <stop offset="22%" stopColor="#FFD35E" />
                    <stop offset="68%" stopColor="#E08B22" />
                    <stop offset="100%" stopColor="#8C4B09" />
                  </linearGradient>
                  <linearGradient id="mv-trophy-rim" x1="0%" y1="0%" x2="100%" y2="0%">
                    <stop offset="0%" stopColor="#C97818" />
                    <stop offset="32%" stopColor="#FFF6C9" />
                    <stop offset="64%" stopColor="#FFE082" />
                    <stop offset="100%" stopColor="#9E570D" />
                  </linearGradient>
                  <linearGradient id="mv-trophy-handle-l" x1="0%" y1="0%" x2="100%" y2="100%">
                    <stop offset="0%" stopColor="#FFF3B0" />
                    <stop offset="45%" stopColor="#F4B23A" />
                    <stop offset="100%" stopColor="#8F4E0B" />
                  </linearGradient>
                  <linearGradient id="mv-trophy-handle-r" x1="100%" y1="0%" x2="0%" y2="100%">
                    <stop offset="0%" stopColor="#FFF3B0" />
                    <stop offset="45%" stopColor="#F4B23A" />
                    <stop offset="100%" stopColor="#8F4E0B" />
                  </linearGradient>
                  <linearGradient id="mv-trophy-base-dark" x1="0%" y1="0%" x2="100%" y2="0%">
                    <stop offset="0%" stopColor="#141024" />
                    <stop offset="32%" stopColor="#3B3154" />
                    <stop offset="60%" stopColor="#241C38" />
                    <stop offset="100%" stopColor="#0E0A18" />
                  </linearGradient>
                  <linearGradient id="mv-trophy-orbit" x1="0%" y1="0%" x2="100%" y2="0%">
                    <stop offset="0%" stopColor="#B9A4FF" stopOpacity="0.1" />
                    <stop offset="30%" stopColor="#E4D7FF" stopOpacity="0.88" />
                    <stop offset="50%" stopColor="#FFFFFF" stopOpacity="0.95" />
                    <stop offset="72%" stopColor="#B9A4FF" stopOpacity="0.72" />
                    <stop offset="100%" stopColor="#8424FC" stopOpacity="0.08" />
                  </linearGradient>
                </defs>

                {/* Subtle ambient golden glow */}
                <circle cx="110" cy="76" r="72" fill="url(#mv-trophy-back-glow)" />

                {/* Subtle orbital light ring */}
                <ellipse
                  cx="110"
                  cy="104"
                  rx="76"
                  ry="20"
                  transform="rotate(-7 110 104)"
                  fill="none"
                  stroke="url(#mv-trophy-orbit)"
                  strokeWidth="2.4"
                  opacity="0.8"
                />

                {/* Pedestal ground glow */}
                <ellipse cx="110" cy="153" rx="46" ry="8.5" fill="rgba(185, 164, 255, 0.24)" stroke="rgba(225, 210, 255, 0.65)" strokeWidth="1.2" />

                {/* Left & Right 3D Handles */}
                <path
                  d="M78 36 C56 35, 52 62, 66 76 C73 83, 81 84, 86 82"
                  fill="none"
                  stroke="url(#mv-trophy-handle-l)"
                  strokeWidth="6.2"
                  strokeLinecap="round"
                />
                <path
                  d="M77 38 C59 38, 56 61, 68 73"
                  fill="none"
                  stroke="#FFF7C8"
                  strokeWidth="1.4"
                  strokeLinecap="round"
                  opacity="0.75"
                />
                <path
                  d="M142 36 C164 35, 168 62, 154 76 C147 83, 139 84, 134 82"
                  fill="none"
                  stroke="url(#mv-trophy-handle-r)"
                  strokeWidth="6.2"
                  strokeLinecap="round"
                />
                <path
                  d="M143 38 C161 38, 164 61, 152 73"
                  fill="none"
                  stroke="#FFF7C8"
                  strokeWidth="1.4"
                  strokeLinecap="round"
                  opacity="0.65"
                />

                {/* Trophy Cup Bowl */}
                <path
                  d="M76 26 L144 26 L141 64 C139 87 126 102 110 105 C94 102 81 87 79 64 Z"
                  fill="url(#mv-trophy-gold-body)"
                />
                {/* Vertical specular highlight on bowl */}
                <path
                  d="M89 29 L102 29 L100 66 C99 84 102 95 106 102 C95 98 89 84 89 65 Z"
                  fill="url(#mv-trophy-gold-vertical)"
                  opacity="0.55"
                />
                {/* Top Cup Rim */}
                <rect x="73" y="21" width="74" height="7" rx="3.5" fill="url(#mv-trophy-rim)" />
                <ellipse cx="110" cy="21.5" rx="35" ry="2.2" fill="#FFF8D6" opacity="0.78" />

                {/* Stem & Collars */}
                <ellipse cx="110" cy="107" rx="14" ry="4" fill="url(#mv-trophy-rim)" />
                <path d="M103 108 L117 108 L114 125 L106 125 Z" fill="url(#mv-trophy-gold-body)" />
                <ellipse cx="110" cy="126" rx="17" ry="4.2" fill="url(#mv-trophy-rim)" />

                {/* Stepped Dark & Gold Pedestal Base */}
                <path d="M88 130 L132 130 L136 146 L84 146 Z" fill="url(#mv-trophy-base-dark)" />
                <rect x="82" y="145" width="56" height="6" rx="2.5" fill="url(#mv-trophy-base-dark)" stroke="rgba(255, 224, 130, 0.35)" strokeWidth="0.8" />
                <rect x="97" y="135" width="26" height="7" rx="1.5" fill="url(#mv-trophy-rim)" />

                {/* Subtle Sparkles */}
                <path d="M46 46 L48.5 52 L54.5 54.5 L48.5 57 L46 63 L43.5 57 L37.5 54.5 L43.5 52 Z" fill="#FFE694" opacity="0.9" />
                <path d="M174 70 L175.6 74 L179.6 75.6 L175.6 77.2 L174 81.2 L172.4 77.2 L168.4 75.6 L172.4 74 Z" fill="#FFE694" opacity="0.75" />
                <circle cx="164" cy="40" r="1.8" fill="#FFF4B8" opacity="0.8" />
              </svg>
            </div>
            {!isCompleted && (
              <StatusPill
                label="Unresolved"
                tone="warning"
              />
            )}
            {isCompleted ? (
              winnerName ? (
                <h2 className="team-super-over-result-winner">
                  The winning team is <span>{winnerName}</span>!
                </h2>
              ) : (
                <>
                  <h2 className="team-super-over-result-winner">Super Over Completed</h2>
                  <p className="team-super-over-result-note">
                    The Super Over has ended, but the winning team could not be identified.
                  </p>
                </>
              )
            ) : (
              <>
                <h2 className="team-super-over-result-winner">Super Over Unresolved</h2>
                <p className="team-super-over-result-note">
                  The Super Over did not produce a unique winner and is awaiting an organizer resolution.
                </p>
              </>
            )}

            {/* Dynamic standings placements: the confirmed winner is rendered as the
                 leading placement cell, followed by every placement after it (completed)
                 or a read-only ranking grid (unresolved). Placement groups come from
                 superOver.standings; teams sharing a placement are listed together. */}
            {isCompleted && winnerIsConfirmed && winnerStanding ? (
              <div className="team-super-over-placements">
                <div className="team-super-over-placement team-super-over-placement--winner">
                  <span className="team-super-over-placement__rank" aria-hidden="true">
                    {placementOrdinal(winnerStanding.placement) ?? ''}
                  </span>
                  <h3 className="team-super-over-placement__label">Winner</h3>
                  <p className="team-super-over-placement__team">{winnerStanding.teamName}</p>
                </div>
                {placementsAfterWinner.map((placement) => renderPlacementGroup(placement, 'placement'))}
              </div>
            ) : superOverStatus === 'UNRESOLVED' && unresolvedPlacements.length > 0 ? (
              <div className="team-super-over-placements">
                {unresolvedPlacements.map((placement) => renderPlacementGroup(placement, 'placement'))}
              </div>
            ) : null}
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
                <Button variant="secondary" onClick={() => setQuestionRefreshCount((count) => count + 1)}>Try again</Button>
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
                      const selected = index === safeQuestionIndex;
                      const answered = isSlotAccepted(item.slotId);
                      const difficultyTone = item.difficulty === 'EASY' ? 'easy' : item.difficulty === 'MEDIUM' ? 'medium' : 'hard';
                      const difficultyLabel = item.difficulty === 'EASY' ? 'Easy' : item.difficulty === 'MEDIUM' ? 'Medium' : 'Hard';
                      return (
                        <li key={item.slotId}>
                          <button
                            type="button"
                            className={`competition-question-nav${selected ? ' is-current' : ''}${answered ? ' is-answered' : ''} competition-question-nav--${difficultyTone}`}
                            aria-current={selected ? 'step' : undefined}
                            aria-label={`Question ${index + 1} ${answered ? 'Answered' : 'Unanswered'}, ${difficultyLabel} difficulty`}
                            title={`Question ${index + 1} · ${difficultyLabel}${answered ? ' · Answered' : ''}`}
                            onClick={() => setCurrentQuestionIndex(index)}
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

                {currentItem && (() => {
                  const item = currentItem;
                  const accepted = isSlotAccepted(item.slotId);
                  const pending = isSlotPending(item.slotId);
                  const selectedOptionId = isSlotSelected(item.slotId);
                  const locked = accepted || pending || paused || superOverStatus !== 'ACTIVE' || deadlineReached;
                  const canSubmit = Boolean(selectedOptionId) && !accepted && !locked;
                  return (
                    <Card className="competition-question-card" key={item.slotId} aria-labelledby={`super-over-question-${item.slotId}`}>
                      <div className="competition-question-card__topline">
                        <span className="competition-question-position">
                          Question {safeQuestionIndex + 1} <span>of {displayItems.length}</span>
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
                })()}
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

        <footer className={ended ? 'team-super-over-footer team-super-over-footer--result' : 'team-super-over-footer'}>
          {ended ? (
            <div className="team-super-over-result-actions">
              <Link className="team-super-over-action team-super-over-action--secondary" to="/team">
                Back to Awaiting Room
              </Link>
              <Link className="team-super-over-action team-super-over-action--primary" to="/team/leaderboard">
                View Leaderboard
              </Link>
            </div>
          ) : (
            <>
              <Link className="mv-button mv-button--secondary" to="/team">Back to Awaiting Room</Link>
              <Link className="mv-button mv-button--ghost" to="/team/leaderboard">View leaderboard</Link>
            </>
          )}
        </footer>
      </div>
    </main>
  );
}

/** Short ordinal for a valid placement (e.g. `1st`, `2nd`, `11th`), or null. */
function placementOrdinal(placement: number | null | undefined): string | null {
  const n = Number(placement);
  if (!Number.isFinite(n) || !Number.isInteger(n) || n < 1) return null;
  const mod100 = n % 100;
  const suffix =
    mod100 >= 11 && mod100 <= 13
      ? 'th'
      : n % 10 === 1
        ? 'st'
        : n % 10 === 2
          ? 'nd'
          : n % 10 === 3
            ? 'rd'
            : 'th';
  return `${n}${suffix}`;
}

function placementLabel(placement: number | null | undefined): string {
  const n = Number(placement);
  const ordinal = placementOrdinal(placement);
  // Guard against invalid, non-positive, and non-integer placements so we never
  // emit misleading labels such as `NaNth place` or `0th place`.
  if (ordinal === null) {
    return 'Invalid placement';
  }
  if (n === 1) return '1st place';
  if (n === 2) return 'Runner-up';
  if (n === 3) return 'Third place';
  return `${ordinal} place`;
}

function uniquePlacements(standings: SuperOverTeamView['standings']): number[] {
  return [...new Set(
    (standings ?? [])
      .map((standing) => standing.placement)
      .filter((placement): placement is number => placement !== null && placement !== undefined),
  )].sort((a, b) => Number(a) - Number(b));
}
