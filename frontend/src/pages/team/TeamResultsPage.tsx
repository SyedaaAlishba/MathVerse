import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, Navigate } from 'react-router-dom';
import { normalizeError, type ApiRequestError } from '../../api/httpClient';
import { computePollingDelayMs } from '../../utils/pollingBackoff';
import { getTeamResults } from '../../api/qualificationApi';
import { getTeamState } from '../../api/teamApi';
import { BrandLogo } from '../../components/common/BrandLogo';
import { CosmicBackdrop } from '../../components/common/CosmicBackdrop';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { useAuth } from '../../hooks/useAuth';
import type { TeamRoundResultView, TeamStateView } from '../../types/api';
import './teamResults.css';

const REFRESH_MS = 5_000;
const TOTAL_ROUNDS = 4;

interface ResultsSnapshot {
  results: TeamRoundResultView[];
  teamState: TeamStateView | null;
}

interface RoundProgressItem {
  roundNumber: number;
  state: 'completed' | 'active' | 'upcoming';
  hasResult: boolean;
}

function errorMessage(error: ApiRequestError): string {
  if (error.kind === 'network') return 'Unable to connect to competition services. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'This team cannot access published results.';
  if (error.status === 404) return 'Published results are currently unavailable.';
  if (error.status === 503) return 'Results services are temporarily unavailable. Please retry.';
  return error.message || 'Results could not be loaded. Please retry.';
}

function StatusPill({ label, tone = 'neutral' }: { label: string; tone?: 'neutral' | 'positive' | 'warning' | 'blocked' }) {
  return <span className={`team-status-pill team-status-pill--${tone}`}>{label}</span>;
}

/* ------------------------------------------------------------------ icons */

function TrophyGlyph() {
  return (
    <svg viewBox="0 0 64 64" aria-hidden="true" focusable="false">
      <path
        d="M17 14H9.5c0 8.7 3.7 13.6 9.2 15.4"
        fill="none"
        stroke="currentColor"
        strokeWidth="4"
        strokeLinecap="round"
      />
      <path
        d="M47 14h7.5c0 8.7-3.7 13.6-9.2 15.4"
        fill="none"
        stroke="currentColor"
        strokeWidth="4"
        strokeLinecap="round"
      />
      <path d="M17 9h30v13c0 8.3-6.7 15-15 15s-15-6.7-15-15V9z" fill="currentColor" />
      <path d="M28.5 36h7v7.5h-7z" fill="currentColor" />
      <path d="M20 43.5h24l3 9.5H17z" fill="currentColor" />
      <path
        d="M32 13.6l2.6 5.3 5.8.9-4.2 4.1 1 5.8-5.2-2.7-5.2 2.7 1-5.8-4.2-4.1 5.8-.9z"
        fill="#080511"
        opacity="0.5"
      />
    </svg>
  );
}

function StarGlyph() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path
        d="M12 2.6l2.9 5.9 6.5.9-4.7 4.6 1.1 6.5L12 17.4l-5.8 3.1 1.1-6.5-4.7-4.6 6.5-.9z"
        fill="currentColor"
      />
    </svg>
  );
}

function ChartGlyph() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path d="M4 20V10.5h4V20z" fill="currentColor" />
      <path d="M10 20V4h4v16z" fill="currentColor" />
      <path d="M16 20v-6.5h4V20z" fill="currentColor" />
    </svg>
  );
}

function MedalGlyph() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path d="M7 2h3.1l2.2 6.2-3.2 1.6L7 2z" fill="currentColor" opacity="0.8" />
      <path d="M17 2h-3.1l-2.2 6.2 3.2 1.6L17 2z" fill="currentColor" opacity="0.55" />
      <circle cx="12" cy="14.2" r="6" fill="none" stroke="currentColor" strokeWidth="1.9" />
      <circle cx="12" cy="14.2" r="2.7" fill="currentColor" />
    </svg>
  );
}

function ClockGlyph() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <circle cx="12" cy="13.4" r="7.4" fill="none" stroke="currentColor" strokeWidth="1.9" />
      <path d="M12 9.4v4.4l3 1.8" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" />
      <path d="M9.3 2.6h5.4" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" />
    </svg>
  );
}

function CheckGlyph() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path
        d="M4.5 12.6l4.8 4.8L19.5 7"
        fill="none"
        stroke="currentColor"
        strokeWidth="2.6"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function ArrowLeftGlyph() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path d="M20 12H4.5" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" />
      <path
        d="M10.8 5.4 4.2 12l6.6 6.6"
        fill="none"
        stroke="currentColor"
        strokeWidth="2.4"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/* --------------------------------------------------------------- helpers */

function roundCaption(roundNumber: number): string {
  const ordinal = ['first', 'second', 'third', 'fourth'][roundNumber - 1];
  return ordinal ? `Your performance in the ${ordinal} round` : `Your performance in round ${roundNumber}`;
}

function qualificationBadge(status: TeamRoundResultView['qualification']['status']): {
  label: string;
  tone: 'qualified' | 'eliminated' | 'neutral';
} {
  if (status === 'QUALIFIED') return { label: 'Qualified', tone: 'qualified' };
  if (status === 'ELIMINATED') return { label: 'Not qualified', tone: 'eliminated' };
  return { label: 'Not applicable', tone: 'neutral' };
}

/* -------------------------------------------------------- round progress */

function RoundProgress({
  items,
  selectedRoundNumber,
  onSelectRound,
}: {
  items: RoundProgressItem[];
  selectedRoundNumber: number | null;
  onSelectRound: (roundNumber: number) => void;
}) {
  return (
    <nav className="team-results-progress" aria-label="Round selection">
      <ol className="team-results-progress__list">
        {items.map((item) => {
          const isSelected = selectedRoundNumber === item.roundNumber;
          return (
            <li
              key={item.roundNumber}
              className={`team-results-progress__item is-${item.state}${isSelected ? ' is-selected' : ''}`}
              aria-current={item.state === 'active' ? 'step' : undefined}
            >
              <button
                type="button"
                className="team-results-progress__button"
                disabled={!item.hasResult}
                aria-pressed={isSelected}
                onClick={() => onSelectRound(item.roundNumber)}
              >
                <span className="team-results-progress__label">Round {item.roundNumber}</span>
                <span className="team-results-progress__marker" aria-hidden="true">
                  {item.state === 'completed' && <CheckGlyph />}
                  {item.state === 'active' && <span className="team-results-progress__pulse" />}
                  {item.state === 'upcoming' && <span className="team-results-progress__ring" />}
                </span>
                <span className="team-results-progress__status">
                  {item.state === 'completed' ? 'Published' : item.state === 'active' ? 'Current' : 'Upcoming'}
                </span>
              </button>
            </li>
          );
        })}
      </ol>
    </nav>
  );
}

/* ------------------------------------------------------------------ page */

export function TeamResultsPage() {
  const auth = useAuth();
  const isTeamSession = auth.status === 'authenticated' && auth.user?.role === 'TEAM';
  const [snapshot, setSnapshot] = useState<ResultsSnapshot | null>(null);
  const [initialLoading, setInitialLoading] = useState(true);
  const [loadError, setLoadError] = useState<ApiRequestError | null>(null);
  const [refreshError, setRefreshError] = useState<ApiRequestError | null>(null);
  const [retryCount, setRetryCount] = useState(0);
  const [selectedRoundNumber, setSelectedRoundNumber] = useState<number | null>(null);
  const hasSnapshotRef = useRef(false);

  useEffect(() => {
    if (!isTeamSession) return undefined;
    let active = true;
    let timeoutId: number | undefined;
    let consecutiveFailures = 0;

    const refresh = async () => {
      try {
        const [resultsResponse, stateResponse] = await Promise.allSettled([
          getTeamResults(),
          getTeamState(),
        ]);
        if (!active) return;

        if (resultsResponse.status === 'rejected') {
          const normalized = normalizeError(resultsResponse.reason);
          if (hasSnapshotRef.current) setRefreshError(normalized);
          else setLoadError(normalized);
          consecutiveFailures += 1;
        } else {
          setSnapshot((previous) => ({
            results: resultsResponse.value,
            teamState: stateResponse.status === 'fulfilled' ? stateResponse.value : previous?.teamState ?? null,
          }));
          hasSnapshotRef.current = true;
          setLoadError(null);
          setRefreshError(stateResponse.status === 'rejected'
            ? normalizeError(stateResponse.reason)
            : null);
          consecutiveFailures = 0;
        }
      } finally {
        if (active) {
          setInitialLoading(false);
          timeoutId = window.setTimeout(
            () => { void refresh(); },
            computePollingDelayMs(REFRESH_MS, consecutiveFailures),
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

  if (initialLoading) return <StatusView label="Loading published results" />;
  if (!snapshot && loadError) {
    return (
      <StatusView
        title="Results unavailable"
        message={errorMessage(loadError)}
        action={<Button variant="secondary" onClick={() => setRetryCount((count) => count + 1)}>Try again</Button>}
      />
    );
  }
  if (!snapshot) return <StatusView label="Loading published results" />;

  const team = auth.user;
  const { results, teamState } = snapshot;
  const currentRound = teamState?.round;
  const currentRoundIsLive = currentRound?.status === 'ACTIVE' || currentRound?.status === 'PAUSED';
  if (results.length === 0 && currentRoundIsLive && currentRound?.roundId
    && teamState?.participation?.status === 'ELIGIBLE') {
    return <Navigate to="/team/competition" replace />;
  }
  if (results.length === 0 && currentRound?.status === 'READY') {
    return <Navigate to="/team" replace />;
  }

  const lastPublished = results[results.length - 1] ?? null;
  const qualificationResult = [...results].reverse().find((result) => result.qualification.status !== 'NOT_APPLICABLE') ?? null;
  const competitionComplete = results.some((result) => result.roundNumber === 4)
    || teamState?.competitionStatus === 'COMPLETED'
    || teamState?.competitionStatus === 'ARCHIVED';
  const nextRound = qualificationResult?.qualification.status === 'QUALIFIED'
    && teamState?.round
    && teamState.round.roundNumber > qualificationResult.roundNumber
    && teamState.participation?.status === 'ELIGIBLE'
    ? teamState.round
    : null;

  const publishedRoundNumbers = new Set(results.map((result) => result.roundNumber));
  const activeSelectedRound =
    selectedRoundNumber !== null && publishedRoundNumbers.has(selectedRoundNumber)
      ? selectedRoundNumber
      : lastPublished?.roundNumber ?? null;
  const selectedResult = activeSelectedRound !== null
    ? results.find((result) => result.roundNumber === activeSelectedRound) ?? null
    : null;
  const trackedRoundNumber = teamState?.participation?.status === 'ELIGIBLE'
    ? currentRound?.roundNumber ?? null
    : null;
  const roundProgress: RoundProgressItem[] = Array.from({ length: TOTAL_ROUNDS }, (_, index) => {
    const roundNumber = index + 1;
    const hasResult = publishedRoundNumbers.has(roundNumber);
    if (hasResult) return { roundNumber, state: 'completed', hasResult: true };
    if (roundNumber === trackedRoundNumber) return { roundNumber, state: 'active', hasResult: false };
    return { roundNumber, state: 'upcoming', hasResult: false };
  });

  return (
    <main className="team-room-shell team-results-shell">
      <CosmicBackdrop />
      <div className="team-room-content team-results-content">
        <header className="team-room-header team-results-header">
          <Link className="team-results-brand" to="/team" aria-label="MathVerse Team Portal">
            <span className="team-results-brand__logo-frame"><BrandLogo /></span>
            <span className="team-results-brand__name">MathVerse</span>
          </Link>
          <div className="team-room-session" aria-label="Team session status">
            <StatusPill label="Signed in" tone="positive" />
            <span className="team-results-header__team">{team.teamName}</span>
          </div>
        </header>

        <section className="team-results-intro" aria-labelledby="team-results-title">
          <div className="team-results-intro__copy">
            <p className="team-results-eyebrow">Team Portal · Published outcomes</p>
            <h1 id="team-results-title" className="team-results-title">
              Round <span>Results</span>
            </h1>
          </div>
        </section>

        {refreshError && (
          <div className="team-results-alert" role="status">
            <span>{errorMessage(refreshError)} Showing the latest available information.</span>
            <Button variant="ghost" onClick={() => setRetryCount((count) => count + 1)}>Retry sync</Button>
          </div>
        )}

        <RoundProgress
          items={roundProgress}
          selectedRoundNumber={activeSelectedRound}
          onSelectRound={setSelectedRoundNumber}
        />

        {competitionComplete && (
          <Card className="team-results-summary team-results-summary--complete" role="status">
            <span className="team-results-summary__emblem" aria-hidden="true"><TrophyGlyph /></span>
            <div className="team-results-summary__body">
              <StatusPill label="Round 4 published" tone="positive" />
              <h2>Competition Ended</h2>
              <p>The four-round competition has finished. Your final published results are below.</p>
              {qualificationResult && (
                <p>
                  Your latest qualification decision is {qualificationResult.qualification.status.toLowerCase()}
                  {' '}after Round {qualificationResult.roundNumber}.
                </p>
              )}
            </div>
          </Card>
        )}

        {!competitionComplete && qualificationResult?.qualification.status === 'ELIMINATED' && (
          <Card className="team-results-summary team-results-summary--eliminated" role="status">
            <span className="team-results-summary__emblem" aria-hidden="true"><MedalGlyph /></span>
            <div className="team-results-summary__body">
              <StatusPill label="Eliminated" tone="blocked" />
              <h2>Qualification ended after Round {qualificationResult.roundNumber}.</h2>
              {qualificationResult.qualification.threshold !== null && (
                <p>Backend qualification threshold: {qualificationResult.qualification.threshold} points.</p>
              )}
            </div>
          </Card>
        )}

        {!competitionComplete && qualificationResult?.qualification.status === 'QUALIFIED' && (
          <Card className="team-results-summary team-results-summary--qualified" role="status">
            <span className="team-results-summary__emblem" aria-hidden="true"><CheckGlyph /></span>
            <div className="team-results-summary__body">
              <StatusPill label="Qualified" tone="positive" />
              <h2>Qualification confirmed after Round {qualificationResult.roundNumber}.</h2>
              {qualificationResult.qualification.threshold !== null && (
                <p>Backend qualification threshold: {qualificationResult.qualification.threshold} points.</p>
              )}
              {nextRound ? (
                <p className="team-results-next-round">
                  {nextRound.status === 'ACTIVE' || nextRound.status === 'PAUSED' ? 'Current round' : 'Next round'}:
                  {' '}Round {nextRound.roundNumber} · {nextRound.name ?? 'Round name unavailable'}
                  {' '}<span>({nextRound.status})</span>
                </p>
              ) : (
                <p>The server has not provided next-round information yet.</p>
              )}
            </div>
          </Card>
        )}

        {!selectedResult ? (
          <Card className="team-results-empty" role="status">
            <span className="team-results-empty__scene" aria-hidden="true">
              <span className="team-results-empty__planet" />
              <span className="team-results-empty__orbit" />
            </span>
            <div className="team-results-empty__body">
              <StatusPill label={teamState?.round?.status ?? 'No published results'} />
              <h2>Results are not available yet.</h2>
              <p>Scores and qualification will appear here after the backend publishes this team’s round results.</p>
            </div>
          </Card>
        ) : (
          <section className="team-results-list" aria-label="Published round results">
            {(() => {
              const result = selectedResult;
              const badge = qualificationBadge(result.qualification.status);
              const titleId = `team-results-round-${result.roundNumber}-title`;
              return (
                <Card
                  as="article"
                  className={`team-results-card team-results-card--${badge.tone}`}
                  key={result.roundId}
                  aria-labelledby={titleId}
                >
                  <div className="team-results-card__heading">
                    <span className="team-results-card__trophy" aria-hidden="true"><TrophyGlyph /></span>
                    <div className="team-results-card__title">
                      <p className="team-results-card__eyebrow">Published round result</p>
                      <h2 id={titleId}>Round {result.roundNumber}</h2>
                      <p className="team-results-card__caption">{roundCaption(result.roundNumber)}</p>
                    </div>
                    <span className={`team-results-badge team-results-badge--${badge.tone}`}>
                      {badge.tone === 'qualified' && <CheckGlyph />}
                      {badge.tone === 'eliminated' && <MedalGlyph />}
                      {badge.tone === 'neutral' && <span className="team-results-badge__dot" aria-hidden="true" />}
                      {badge.label}
                    </span>
                  </div>
                  <dl className="team-results-scores">
                    <div className="team-results-metric team-results-metric--score">
                      <span className="team-results-metric__icon" aria-hidden="true"><StarGlyph /></span>
                      <div className="team-results-metric__body">
                        <dt>Round score</dt>
                        <dd>{result.totalPoints}</dd>
                      </div>
                    </div>
                    <div className="team-results-metric team-results-metric--cumulative">
                      <span className="team-results-metric__icon" aria-hidden="true"><ChartGlyph /></span>
                      <div className="team-results-metric__body">
                        <dt>Cumulative score</dt>
                        <dd>{result.cumulativePoints}</dd>
                      </div>
                    </div>
                    <div className="team-results-metric team-results-metric--qualification">
                      <span className="team-results-metric__icon" aria-hidden="true"><MedalGlyph /></span>
                      <div className="team-results-metric__body">
                        <dt>Qualification</dt>
                        <dd className={`team-results-metric__value team-results-metric__value--${result.qualification.status.toLowerCase()}`}>
                          {result.qualification.status}
                        </dd>
                      </div>
                    </div>
                    {result.qualification.threshold !== null && (
                      <div className="team-results-metric team-results-metric--threshold">
                        <span className="team-results-metric__icon" aria-hidden="true"><ClockGlyph /></span>
                        <div className="team-results-metric__body">
                          <dt>Threshold</dt>
                          <dd>{result.qualification.threshold}</dd>
                        </div>
                      </div>
                    )}
                  </dl>
                </Card>
              );
            })()}
          </section>
        )}

        <footer className="team-results-footer">
          <div className="team-results-footer__actions">
            <Link className="team-results-action team-results-action--secondary" to="/team">
              <span className="team-results-action__icon" aria-hidden="true"><ArrowLeftGlyph /></span>
              <span>Back to Awaiting Room</span>
            </Link>
            <Link
              className="team-results-action team-results-action--primary"
              to="/team/leaderboard"
              aria-label="View leaderboard"
            >
              <span className="team-results-action__icon" aria-hidden="true"><ChartGlyph /></span>
              <span>View Leaderboard</span>
            </Link>
          </div>
          {lastPublished && (
            <span className="team-results-footer__latest">Latest published result: Round {lastPublished.roundNumber}</span>
          )}
        </footer>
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
