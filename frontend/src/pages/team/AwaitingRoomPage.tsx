import { lazy, Suspense, useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, Navigate } from 'react-router-dom';
import { getCurrentCompetition, getTeamState } from '../../api/teamApi';
import { getTeamSuperOver } from '../../api/superOverApi';
import { normalizeError, type ApiRequestError } from '../../api/httpClient';
import { computePollingDelayMs } from '../../utils/pollingBackoff';
import { BrandLogo } from '../../components/common/BrandLogo';
import { CosmicBackdrop } from '../../components/common/CosmicBackdrop';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { useAuth } from '../../hooks/useAuth';
import type {
  CurrentCompetitionView,
  RoundStatus,
  SuperOverTeamView,
  TeamStateView,
} from '../../types/api';
import './awaitingRoom.css';

const STATE_REFRESH_MS = 5_000;
const CosmicPlanetScene = lazy(() => import('./CosmicPlanetScene').then(
  ({ CosmicPlanetScene: Scene }) => ({ default: Scene }),
));

interface AwaitingRoomSnapshot {
  state: TeamStateView;
  competition: CurrentCompetitionView;
}

interface RoundAvailability {
  label: string;
  tone: 'neutral' | 'positive' | 'warning' | 'blocked';
}

function errorMessage(error: ApiRequestError): string {
  if (error.kind === 'network') {
    return 'Unable to connect to competition services. Check your connection and retry.';
  }
  if (error.status === 403) return 'This account cannot access the Team Portal.';
  if (error.status === 404) return 'Team competition state is currently unavailable.';
  if (error.status === 503) return 'Competition services are temporarily unavailable. Please retry.';
  return error.message || 'Competition state could not be loaded. Please retry.';
}

function roundAvailability(status: RoundStatus | null | undefined, paused: boolean): RoundAvailability {
  if (paused || status === 'PAUSED') return { label: 'Round paused', tone: 'warning' };

  switch (status) {
    case 'ACTIVE':
      return { label: 'Round in progress', tone: 'positive' };
    case 'READY':
      return { label: 'Round not started', tone: 'neutral' };
    case 'ROUND_CLOSED':
      return { label: 'Round closed', tone: 'neutral' };
    case 'RESULTS_PENDING':
      return { label: 'Results pending', tone: 'neutral' };
    case 'RESULTS_VERIFIED':
      return { label: 'Results verified', tone: 'positive' };
    case 'RESULTS_PUBLISHED':
      return { label: 'Results published', tone: 'positive' };
    default:
      return { label: 'Waiting for the round', tone: 'neutral' };
  }
}

function eliminationMessage(state: TeamStateView): string {
  const eliminatedAtRoundNumber = state.participation?.eliminatedAtRoundNumber ?? null;
  const eliminatedAtRoundName = state.participation?.eliminatedAtRoundName ?? null;

  if (eliminatedAtRoundNumber && eliminatedAtRoundNumber > 0) {
    const roundLabel = `Round ${eliminatedAtRoundNumber}`;
    const nameSuffix = eliminatedAtRoundName && eliminatedAtRoundName !== roundLabel
      ? ` (${eliminatedAtRoundName})`
      : '';
    return `Your team was eliminated in ${roundLabel}${nameSuffix}. `
      + 'Your published results and the accessible leaderboard are available.';
  }
  return 'Your team did not qualify. Your published results and the accessible leaderboard are available.';
}

function waitingMessage({ competition, state }: AwaitingRoomSnapshot): string {
  const round = state.round;

  if (competition.status === 'COMPLETED' || competition.status === 'ARCHIVED' || competition.status === 'CANCELLED') {
    return 'The competition has ended. Final results and the accessible leaderboard are available.';
  }
  if (state.participation?.status === 'ELIMINATED') {
    return eliminationMessage(state);
  }
  if (state.paused || competition.paused || round?.status === 'PAUSED') {
    return 'The round is paused. Please wait for the Admin to resume it.';
  }
  if (!round) {
    return 'Please wait. The Admin will start your round shortly.';
  }
  if (state.participation?.status === 'NOT_PARTICIPATING') {
    return 'Your team is not taking part in this round.';
  }

  switch (round.status) {
    case 'READY':
      return 'Please wait. The Admin will start your round shortly.';
    case 'ACTIVE':
      return 'The round is live. Open the competition to answer the questions.';
    case 'ROUND_CLOSED':
      return 'This round has ended. Please wait for the results.';
    case 'RESULTS_PENDING':
    case 'RESULTS_VERIFIED':
      return 'The results are being checked. They will appear here when published.';
    case 'RESULTS_PUBLISHED':
      return 'The results for this round have been published.';
    default:
      return 'Please wait. The Admin will start your round shortly.';
  }
}

function superOverEntryLabel(status: SuperOverTeamView['status']): string {
  switch (status) {
    case 'READY':
      return 'The Super Over tie-break is prepared and waiting for the Admin to start it.';
    case 'ACTIVE':
      return 'The Super Over tie-break is live. Answer the published Hard questions before the shared deadline.';
    case 'PAUSED':
      return 'The Super Over tie-break is paused. Wait for an update from the event team.';
    case 'COMPLETED':
      return 'The Super Over tie-break has ended. View the outcome.';
    case 'UNRESOLVED':
      return 'The Super Over tie-break is unresolved. View the outcome.';
    default:
      return 'The Super Over tie-break is being prepared.';
  }
}

function superOverTitle(status: SuperOverTeamView['status']): string {
  switch (status) {
    case 'READY':
      return 'Super Over is ready';
    case 'ACTIVE':
      return 'Super Over in progress';
    case 'PAUSED':
      return 'Super Over paused';
    case 'COMPLETED':
      return 'Super Over complete';
    case 'UNRESOLVED':
      return 'Super Over unresolved';
    default:
      return 'Super Over';
  }
}

export function AwaitingRoomPage() {
  const auth = useAuth();
  const isTeamSession = auth.status === 'authenticated' && auth.user?.role === 'TEAM';
  const [snapshot, setSnapshot] = useState<AwaitingRoomSnapshot | null>(null);
  const [initialLoading, setInitialLoading] = useState(true);
  const [loadError, setLoadError] = useState<ApiRequestError | null>(null);
  const [refreshError, setRefreshError] = useState<ApiRequestError | null>(null);
  const [retryNumber, setRetryNumber] = useState(0);
  const hasSnapshotRef = useRef(snapshot !== null);
  const [superOver, setSuperOver] = useState<SuperOverTeamView | null>(null);
  const [superOverError, setSuperOverError] = useState<ApiRequestError | null>(null);

  useEffect(() => {
    if (!isTeamSession) return undefined;

    let active = true;
    let timeoutId: number | undefined;
    let consecutiveFailures = 0;

    const refresh = async () => {
      try {
        const [stateResult, competitionResult, superOverResult] = await Promise.allSettled([
          getTeamState(),
          getCurrentCompetition(),
          getTeamSuperOver(),
        ]);
        if (!active) return;

        if (stateResult.status === 'fulfilled' && competitionResult.status === 'fulfilled') {
          setSnapshot({ state: stateResult.value, competition: competitionResult.value });
          hasSnapshotRef.current = true;
          setLoadError(null);
          setRefreshError(null);
          consecutiveFailures = 0;
        } else {
          const reason = stateResult.status === 'rejected'
            ? stateResult.reason
            : (competitionResult as PromiseRejectedResult).reason;
          const normalized = normalizeError(reason);
          if (hasSnapshotRef.current) setRefreshError(normalized);
          else setLoadError(normalized);
          consecutiveFailures += 1;
        }

        if (superOverResult.status === 'fulfilled') {
          setSuperOver(superOverResult.value);
          setSuperOverError(null);
        } else {
          const normalizedSuperOver = normalizeError(superOverResult.reason);
          if (normalizedSuperOver.status === 404) {
            setSuperOver(null);
            setSuperOverError(null);
          } else {
            setSuperOverError(normalizedSuperOver);
          }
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
  }, [isTeamSession, retryNumber]);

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

  if (initialLoading) return <StatusView label="Loading competition state" />;

  if (!snapshot && loadError) {
    return (
      <StatusView
        title="Competition state unavailable"
        message={errorMessage(loadError)}
        action={<Button variant="secondary" onClick={() => setRetryNumber((value) => value + 1)}>Try again</Button>}
      />
    );
  }

  if (!snapshot) return <StatusView label="Loading competition state" />;

  const team = auth.user;
  const round = snapshot.state.round;
  const participation = snapshot.state.participation?.status;
  const isEliminated = participation === 'ELIMINATED';
  const paused = snapshot.state.paused || snapshot.competition.paused;
  const availability = roundAvailability(round?.status, paused);
  const competitionEnded = snapshot.competition.status === 'COMPLETED'
    || snapshot.competition.status === 'ARCHIVED'
    || snapshot.competition.status === 'CANCELLED';
  const canEnterCompetition = Boolean(
    round?.roundId
    && participation === 'ELIGIBLE'
    && (round.status === 'ACTIVE' || round.status === 'PAUSED'),
  );
  const canOpenResults = Boolean(
    competitionEnded || (round && (round.roundNumber > 1 || round.status === 'ROUND_CLOSED'
      || round.status === 'RESULTS_PENDING' || round.status === 'RESULTS_VERIFIED'
      || round.status === 'RESULTS_PUBLISHED')),
  );
  const canViewOutcome = canOpenResults || isEliminated;
  const roundLabel = round?.roundNumber && round.roundNumber > 0
    ? `Round ${round.roundNumber}`
    : null;
  const isSuperOverStage = superOver?.participating === true;
  const stageLabel = competitionEnded
    ? 'Competition status'
    : isSuperOverStage
    ? 'Final tie-break'
    : isEliminated
    ? 'Competition outcome'
    : roundLabel ?? 'Awaiting the next round';
  const stageTitle = competitionEnded
    ? 'Competition Ended'
    : isSuperOverStage
    ? 'Super Over'
    : isEliminated
    ? 'Your team was eliminated'
    : round
      ? round.name && round.name !== roundLabel ? round.name : roundLabel ?? 'Round to be announced'
      : 'Awaiting your next mission';
  const stageMessage = isSuperOverStage
    ? superOverEntryLabel(superOver.status)
    : waitingMessage(snapshot);
  const stageStatus = competitionEnded
    ? 'Competition Ended'
    : isSuperOverStage
    ? superOverTitle(superOver.status)
    : isEliminated
    ? 'Eliminated'
    : availability.label;
  const stageTheme = isSuperOverStage
    ? 'super-over'
    : isEliminated
    ? 'eliminated'
    : round?.roundNumber
      ? `round-${round.roundNumber}`
      : 'unannounced';

  return (
    <main className="team-room-shell" data-stage={stageTheme}>
      <CosmicBackdrop />
      <div className="team-room-content">
        <header className="team-room-header">
          <div className="team-room-brand">
            <BrandLogo className="team-room-logo" />
            <span className="team-room-brand__name">MathVerse</span>
          </div>
          <div className="team-room-session" aria-label="Team session">
            <span className="team-room-session__label">Team</span>
            <span className="team-room-session__name">{team.teamName}</span>
          </div>
        </header>

        {refreshError && (
          <div className="team-room-connection" role="status">
            <span>{errorMessage(refreshError)} Showing the most recent state.</span>
            <Button variant="ghost" onClick={() => setRetryNumber((value) => value + 1)}>Retry</Button>
          </div>
        )}

        <section className="team-room-stage" aria-labelledby="team-room-title">
          <div className="team-room-scene-column">
            <div className="team-room-scene-heading">
              <p className="team-room-stage-label">{stageLabel}</p>
              <h1 id="team-room-title">{stageTitle}</h1>
              <p className="team-room-scene-message" role="status">{stageMessage}</p>
            </div>
            <Suspense fallback={<div className="team-room-planet-loading" aria-hidden="true" />}>
              <CosmicPlanetScene
                isSuperOver={isSuperOverStage}
                stageNumber={round?.roundNumber ?? null}
              />
            </Suspense>
            <div className="team-room-math-drift" aria-hidden="true">
              <span className="team-room-math-drift__symbol team-room-math-drift__symbol--one">π</span>
              <span className="team-room-math-drift__symbol team-room-math-drift__symbol--two">∑</span>
              <span className="team-room-math-drift__symbol team-room-math-drift__symbol--three">√x</span>
              <span className="team-room-math-drift__symbol team-room-math-drift__symbol--four">∞</span>
            </div>
            <p className="team-room-scene-hint">Drag to explore <span aria-hidden="true">·</span> Tap the planet to discover its core</p>
          </div>

          <aside className="team-room-status-panel" aria-labelledby="competition-state-title">
            <div className="team-room-panel-heading">
              <div>
                <p className="team-room-panel-kicker">Mission status</p>
                <h2 id="competition-state-title">{snapshot.competition.name}</h2>
              </div>
              <span className={`team-status-pill team-status-pill--${isSuperOverStage ? 'special' : availability.tone}`}>
                <span className="team-status-pill__dot" aria-hidden="true" />
                {stageStatus}
              </span>
            </div>

            <dl className="team-room-details">
              <div>
                <dt>{isSuperOverStage ? 'Tie-break' : round?.status === 'READY' ? 'Upcoming round' : 'Stage'}</dt>
                <dd>
                  {isSuperOverStage
                    ? 'Super Over · Final tie-break'
                    : round
                    ? <>{roundLabel && <span>{roundLabel}{round.name && round.name !== roundLabel ? ': ' : ''}</span>}{round.name && round.name !== roundLabel ? round.name : ''}</>
                      : 'Next round to be announced'}
                </dd>
              </div>
              <div>
                <dt>Team</dt>
                <dd>{team.teamName}</dd>
              </div>
            </dl>

            {superOver && superOver.participating && (
              <Link
                className="mv-button mv-button--primary team-room-enter"
                to="/team/super-over"
              >
                {superOver.status === 'COMPLETED' || superOver.status === 'UNRESOLVED'
                  ? 'View Super Over outcome'
                  : 'Open Super Over'}
              </Link>
            )}

            {superOver && superOverError && (
              <div className="team-room-connection" role="status">
                <span>Super Over status could not be refreshed. Showing the last known state.</span>
                <Button variant="ghost" onClick={() => setRetryNumber((value) => value + 1)}>Retry</Button>
              </div>
            )}

            {(canEnterCompetition || canViewOutcome) && (
              <div className="team-room-actions">
                {canEnterCompetition && (
                  <Link className="mv-button mv-button--primary team-room-enter" to="/team/competition">
                    Open live competition
                  </Link>
                )}
                {canOpenResults && (
                  <Link className="mv-button mv-button--secondary team-room-enter" to="/team/results">
                    View published results
                  </Link>
                )}
                {canViewOutcome && (
                  <Link className="mv-button mv-button--secondary team-room-enter" to="/team/leaderboard">
                    View leaderboard
                  </Link>
                )}
              </div>
            )}

            <details className="team-room-briefing">
              <summary>
                <svg aria-hidden="true" viewBox="0 0 24 24">
                  <circle cx="12" cy="12" r="9" />
                  <path d="M12 11v5m0-8h.01" />
                </svg>
                <span>Mission Briefing</span>
                <svg className="team-room-briefing__chevron" aria-hidden="true" viewBox="0 0 24 24">
                  <path d="m7 10 5 5 5-5" />
                </svg>
              </summary>
              <ul>
                <li>
                  <strong>Round Duration:</strong> R1 – 15 minutes | R2 – 25 minutes | R3 – 25 minutes | R4 – 15 minutes.
                </li>
                <li>
                  <strong>Passing Scores:</strong> R1 – 810 | R2 – 1,620 | R3 – 2,430 points.
                </li>
                <li>
                  <strong>Final Answers:</strong> Once submitted, an answer cannot be changed.
                </li>
                <li>
                  <strong>Elimination:</strong> Teams that do not qualify in a round cannot proceed to subsequent rounds.
                </li>
                <li>
                  <strong>Final Tie:</strong> If teams are tied in Round 4, the team with more correct answers will be considered. If the tie remains, a Super Over may be conducted.
                </li>
              </ul>
            </details>
            </aside>
          </section>
        </div>
      </main>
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
    <main className="team-room-status-view">
      <CosmicBackdrop />
      <Card className="team-room-status-card" role={message ? 'alert' : undefined}>
        <BrandLogo className="team-room-status-logo" />
        {label && <LoadingIndicator label={label} />}
        {title && <h1>{title}</h1>}
        {message && <p>{message}</p>}
        {action}
      </Card>
    </main>
  );
}