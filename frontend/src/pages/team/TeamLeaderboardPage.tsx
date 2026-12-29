import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, Navigate } from 'react-router-dom';
import { getLeaderboard } from '../../api/leaderboardApi';
import { normalizeError, type ApiRequestError } from '../../api/httpClient';
import { BrandLogo } from '../../components/common/BrandLogo';
import { CosmicBackdrop } from '../../components/common/CosmicBackdrop';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { useAuth } from '../../hooks/useAuth';
import { computePollingDelayMs } from '../../utils/pollingBackoff';
import type { LeaderboardEntry } from '../../types/api';
import './teamLeaderboard.css';

const REFRESH_MS = 5_000;

function errorMessage(error: ApiRequestError): string {
  if (error.kind === 'network') return 'Unable to connect to competition services. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'This team cannot access the leaderboard.';
  if (error.status === 404) return 'The leaderboard is currently unavailable.';
  if (error.status === 503) return 'Leaderboard services are temporarily unavailable. Please retry.';
  return error.message || 'Leaderboard data could not be loaded. Please retry.';
}

function StatusPill({ label, tone = 'neutral' }: { label: string; tone?: 'neutral' | 'positive' | 'warning' | 'blocked' }) {
  return <span className={`team-status-pill team-status-pill--${tone}`}>{label}</span>;
}

/** Super Over winner badge displayed next to a team's name on the leaderboard. */
export function SuperOverWinnerBadge({ isWinner }: { isWinner: boolean }) {
  if (!isWinner) return null;
  return (
    <span className="team-super-over-winner-badge" title="SUPER OVER WINNER">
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
    </span>
  );
}

function qualificationLabel(status: LeaderboardEntry['qualificationStatus']): string {
  if (status === 'QUALIFIED') return 'Qualified';
  if (status === 'ELIMINATED') return 'Eliminated';
  return 'Not applicable';
}

function qualificationToneClass(status: LeaderboardEntry['qualificationStatus']): string {
  if (status === 'QUALIFIED') return ' is-qualified';
  if (status === 'ELIMINATED') return ' is-eliminated';
  return '';
}

/** Gold/silver/bronze treatment for ranks 1-3 (derived from the entry rank only). */
function podiumClass(rank: number): string {
  if (rank === 1) return ' is-podium is-podium--gold';
  if (rank === 2) return ' is-podium is-podium--silver';
  if (rank === 3) return ' is-podium is-podium--bronze';
  return '';
}

/** Decorative trophy for the leaderboard banner (brand palette only). */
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

export function TeamLeaderboardPage() {
  const auth = useAuth();
  const isTeamSession = auth.status === 'authenticated' && auth.user?.role === 'TEAM';
  const [entries, setEntries] = useState<LeaderboardEntry[] | null>(null);
  const [initialLoading, setInitialLoading] = useState(true);
  const [loadError, setLoadError] = useState<ApiRequestError | null>(null);
  const [refreshError, setRefreshError] = useState<ApiRequestError | null>(null);
  const [retryCount, setRetryCount] = useState(0);
  const hasEntriesRef = useRef(false);

  useEffect(() => {
    if (!isTeamSession) return undefined;
    let active = true;
    let timeoutId: number | undefined;
    let consecutiveFailures = 0;

    const refresh = async () => {
      try {
        const latest = await getLeaderboard();
        if (!active) return;
        setEntries(latest);
        hasEntriesRef.current = true;
        setLoadError(null);
        setRefreshError(null);
        consecutiveFailures = 0;
      } catch (error) {
        if (!active) return;
        const normalized = normalizeError(error);
        if (hasEntriesRef.current) setRefreshError(normalized);
        else setLoadError(normalized);
        consecutiveFailures += 1;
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

    setInitialLoading(!hasEntriesRef.current);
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

  if (initialLoading) return <StatusView label="Loading live leaderboard" />;
  if (!entries && loadError) {
    return (
      <StatusView
        title="Leaderboard unavailable"
        message={errorMessage(loadError)}
        action={<Button variant="secondary" onClick={() => setRetryCount((count) => count + 1)}>Try again</Button>}
      />
    );
  }
  if (!entries) return <StatusView label="Loading live leaderboard" />;

  const team = auth.user;
  const currentTeamEntry = entries.find((entry) => entry.teamId === team.teamId) ?? null;

  return (
    <main className="team-room-shell team-leaderboard-shell">
      <CosmicBackdrop />
      <div className="team-room-content team-leaderboard-content">
        <header className="team-room-header team-leaderboard-header">
          <Link className="team-leaderboard-brand" to="/team" aria-label="MathVerse Team Portal">
            <span className="team-leaderboard-brand__logo-frame"><BrandLogo /></span>
            <span className="team-leaderboard-brand__name">MathVerse</span>
          </Link>
          <div className="team-room-session" aria-label="Team session status">
            <StatusPill label="Signed in" tone="positive" />
            <span className="team-leaderboard-header__team">{team.teamName}</span>
          </div>
        </header>

        <section className="team-leaderboard-intro" aria-labelledby="team-leaderboard-title">
          <div className="team-leaderboard-intro__row">
            <span className="team-leaderboard-intro__trophy" aria-hidden="true"><TrophyGlyph /></span>
            <div className="team-leaderboard-intro__banner">
              <h1 id="team-leaderboard-title">Leaderboard</h1>
            </div>
          </div>
        </section>

        {refreshError && (
          <div className="team-leaderboard-alert" role="status">
            <span>{errorMessage(refreshError)} Showing the latest available information.</span>
            <Button variant="ghost" onClick={() => setRetryCount((count) => count + 1)}>Retry sync</Button>
          </div>
        )}

        <Card
          className={`team-leaderboard-position${currentTeamEntry ? '' : ' team-leaderboard-position--unlisted'}`}
          role="region"
          aria-label="Your team position"
        >
          <div className="team-leaderboard-position__identity">
            <p className="team-leaderboard-eyebrow">Your team position</p>
            <h2>{team.teamName}</h2>
          </div>
          {currentTeamEntry ? (
            <div className="team-leaderboard-position__values">
              <span>
                <small>Rank</small>
                <strong>{currentTeamEntry.rank}</strong>
              </span>
              <span>
                <small>Cumulative score</small>
                <strong>{currentTeamEntry.cumulativePoints}</strong>
              </span>
              <span>
                <small>Qualification</small>
                <strong>{qualificationLabel(currentTeamEntry.qualificationStatus)}</strong>
              </span>
            </div>
          ) : (
            <p className="team-leaderboard-position__note">Your team is not included in the leaderboard response yet.</p>
          )}
        </Card>

        {entries.length > 0 ? (
          <section className="team-leaderboard-list" aria-label="Team leaderboard standings" tabIndex={0}>
            <div className="team-leaderboard-list__heading" aria-hidden="true">
              <span>Rank</span>
              <span>Team Name</span>
              <span>Points</span>
            </div>
            <ol className="team-leaderboard-entries">
              {entries.map((entry) => {
                const isCurrentTeam = entry.teamId === team.teamId;
                return (
                  <li
                    key={entry.teamId}
                    className={`team-leaderboard-entry${isCurrentTeam ? ' is-current-team' : ''}${podiumClass(entry.rank)}`}
                  >
                    <span className="team-leaderboard-entry__rank">
                      {entry.rank === 1 && (
                        <svg
                          className="team-leaderboard-entry__laurel"
                          viewBox="0 0 72 44"
                          aria-hidden="true"
                          focusable="false"
                        >
                          <defs>
                            <linearGradient id="mv-laurel-gold" x1="0%" y1="0%" x2="100%" y2="100%">
                              <stop offset="0%" stopColor="#FFF3B0" />
                              <stop offset="50%" stopColor="#F5B841" />
                              <stop offset="100%" stopColor="#B86B14" />
                            </linearGradient>
                          </defs>
                          {/* Left laurel branch */}
                          <path
                            d="M21 35 C12 31, 9 21, 13 10"
                            fill="none"
                            stroke="url(#mv-laurel-gold)"
                            strokeWidth="1.4"
                            strokeLinecap="round"
                          />
                          <ellipse cx="10.5" cy="25" rx="3.2" ry="1.6" transform="rotate(-35 10.5 25)" fill="url(#mv-laurel-gold)" />
                          <ellipse cx="9.5" cy="19" rx="3.2" ry="1.6" transform="rotate(-15 9.5 19)" fill="url(#mv-laurel-gold)" />
                          <ellipse cx="11" cy="13" rx="3" ry="1.5" transform="rotate(15 11 13)" fill="url(#mv-laurel-gold)" />
                          <ellipse cx="14.5" cy="8.5" rx="2.8" ry="1.4" transform="rotate(42 14.5 8.5)" fill="url(#mv-laurel-gold)" />
                          <ellipse cx="15" cy="29.5" rx="3" ry="1.5" transform="rotate(-55 15 29.5)" fill="url(#mv-laurel-gold)" />
                          {/* Right laurel branch */}
                          <path
                            d="M51 35 C60 31, 63 21, 59 10"
                            fill="none"
                            stroke="url(#mv-laurel-gold)"
                            strokeWidth="1.4"
                            strokeLinecap="round"
                          />
                          <ellipse cx="61.5" cy="25" rx="3.2" ry="1.6" transform="rotate(35 61.5 25)" fill="url(#mv-laurel-gold)" />
                          <ellipse cx="62.5" cy="19" rx="3.2" ry="1.6" transform="rotate(15 62.5 19)" fill="url(#mv-laurel-gold)" />
                          <ellipse cx="61" cy="13" rx="3" ry="1.5" transform="rotate(-15 61 13)" fill="url(#mv-laurel-gold)" />
                          <ellipse cx="57.5" cy="8.5" rx="2.8" ry="1.4" transform="rotate(-42 57.5 8.5)" fill="url(#mv-laurel-gold)" />
                          <ellipse cx="57" cy="29.5" rx="3" ry="1.5" transform="rotate(55 57 29.5)" fill="url(#mv-laurel-gold)" />
                        </svg>
                      )}
                      <span className="team-leaderboard-entry__rank-circle">{entry.rank}</span>
                    </span>
                    <span className="team-leaderboard-entry__name">
                      <span>{entry.teamName}</span>
                      {isCurrentTeam && <span className="team-leaderboard-entry__you">Your team</span>}
                      <SuperOverWinnerBadge isWinner={entry.superOverWinner ?? false} />
                    </span>
                    <span className="team-leaderboard-entry__score">{entry.cumulativePoints}</span>
                    <span className={`team-leaderboard-entry__status${qualificationToneClass(entry.qualificationStatus)}`}>
                      {qualificationLabel(entry.qualificationStatus)}
                    </span>
                  </li>
                );
              })}
            </ol>
          </section>
        ) : (
          <Card className="team-leaderboard-empty" role="status">
            <h2>No leaderboard entries are available.</h2>
            <p>Standings will appear here when published by the backend.</p>
          </Card>
        )}

        <footer className="team-leaderboard-footer">
          <Link className="mv-button mv-button--primary team-leaderboard-back" to="/team">
            <span className="team-leaderboard-back__icon" aria-hidden="true"><ArrowLeftGlyph /></span>
            <span>Back to Awaiting Room</span>
          </Link>
        </footer>
      </div>
    </main>
  );
}
