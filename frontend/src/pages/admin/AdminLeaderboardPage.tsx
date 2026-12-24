import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { getAdminLeaderboard } from '../../api/leaderboardApi';
import { ApiRequestError, normalizeError } from '../../api/httpClient';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { SuperOverWinnerBadge } from '../../pages/team/TeamLeaderboardPage';
import type { AdminLeaderboardEntry, AdminQualificationStatus } from '../../types/api';
import './adminLeaderboard.css';

function isNoCompetitionAvailable(error: ApiRequestError | null): boolean {
  return error?.status === 404;
}

function errorMessage(error: ApiRequestError): string {
  if (error.kind === 'network') return 'Unable to connect to the server. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'You are not permitted to view the admin leaderboard.';
  if (error.status === 404) return 'Leaderboard data is currently unavailable.';
  if (error.status === 503) return 'Leaderboard services are temporarily unavailable. Please retry.';
  return error.message || 'Leaderboard data could not be loaded. Please retry.';
}

function qualificationLabel(status: AdminQualificationStatus | null | undefined): string {
  switch (status) {
    case 'QUALIFIED':
      return 'Qualified';
    case 'ELIMINATED':
      return 'Eliminated';
    case 'NOT_APPLICABLE':
      return 'Not applicable';
    default:
      return 'Not applicable';
  }
}

function qualificationClass(status: AdminQualificationStatus | null | undefined): string {
  switch (status) {
    case 'QUALIFIED':
      return 'admin-leaderboard__qualification admin-leaderboard__qualification--qualified';
    case 'ELIMINATED':
      return 'admin-leaderboard__qualification admin-leaderboard__qualification--eliminated';
    default:
      return 'admin-leaderboard__qualification admin-leaderboard__qualification--not-applicable';
  }
}

export function AdminLeaderboardPage() {
  const [entries, setEntries] = useState<AdminLeaderboardEntry[] | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<ApiRequestError | null>(null);

  const loadLeaderboard = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const latest = await getAdminLeaderboard();
      setEntries(Array.isArray(latest) ? latest : []);
    } catch (err) {
      setEntries(null);
      setError(normalizeError(err));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadLeaderboard();
  }, [loadLeaderboard]);

  return (
    <div className="admin-leaderboard">
      <section className="admin-leaderboard__intro" aria-labelledby="admin-leaderboard-title">
        <div>
          <p className="admin-leaderboard__eyebrow">Competition standings</p>
          <h1 id="admin-leaderboard-title" className="admin-leaderboard__title">Leaderboard</h1>
          <p className="admin-leaderboard__description">
            Team ranks, cumulative scores, and backend qualification status. Equal scores share equal ranks;
            Super Over points are not included.
          </p>
        </div>
        <div className="admin-leaderboard__actions">
          <Button type="button" variant="secondary" onClick={() => void loadLeaderboard()} loading={loading} disabled={loading}>
            Refresh
          </Button>
        </div>
      </section>

      {loading ? (
        <Card className="admin-leaderboard__panel">
          <LoadingIndicator label="Loading admin leaderboard" />
        </Card>
      ) : null}

      {!loading && error && isNoCompetitionAvailable(error) ? (
        <Card className="admin-leaderboard__panel" role="status">
          <h2 className="admin-leaderboard__panel-title">No Competition Available</h2>
          <p className="admin-leaderboard__muted">
            No competition has been created yet. Create a new competition to view leaderboard standings.
          </p>
          <div className="admin-leaderboard__actions">
            <Link className="mv-button mv-button--primary" to="/admin/competitions">Create Competition</Link>
          </div>
        </Card>
      ) : null}

      {!loading && error && !isNoCompetitionAvailable(error) ? (
        <Card className="admin-leaderboard__panel" role="alert">
          <h2 className="admin-leaderboard__panel-title">Leaderboard unavailable</h2>
          <p className="admin-leaderboard__muted">{errorMessage(error)}</p>
          <div className="admin-leaderboard__actions">
            <Button type="button" variant="secondary" onClick={() => void loadLeaderboard()}>Try again</Button>
          </div>
        </Card>
      ) : null}

      {!loading && !error && entries && entries.length === 0 ? (
        <Card className="admin-leaderboard__panel">
          <h2 className="admin-leaderboard__panel-title">No leaderboard entries are available.</h2>
          <p className="admin-leaderboard__muted">No active teams are in the current competition.</p>
        </Card>
      ) : null}

      {!loading && !error && entries && entries.length > 0 ? (
        <Card className="admin-leaderboard__panel">
          <div className="admin-leaderboard__table-wrap">
            <table className="admin-leaderboard__table">
              <thead>
                <tr>
                  <th scope="col">Rank</th>
                  <th scope="col">Team</th>
                  <th scope="col">Score</th>
                  <th scope="col">Qualification</th>
                </tr>
              </thead>
              <tbody>
                {entries.map((entry) => (
                  <tr key={entry.teamId}>
                    <td className="admin-leaderboard__rank" aria-label={`Rank ${entry.rank}`}>{entry.rank}</td>
                    <td className="admin-leaderboard__team">
                      {entry.teamName}{<SuperOverWinnerBadge isWinner={entry.superOverWinner ?? false} />}
                    </td>
                    <td className="admin-leaderboard__score" aria-label={`${entry.cumulativePoints} points`}>
                      {entry.cumulativePoints}
                    </td>
                    <td>
                      <span className={qualificationClass(entry.qualificationStatus)}>
                        {qualificationLabel(entry.qualificationStatus)}
                      </span>
                      {entry.qualificationThreshold != null ? (
                        <span className="admin-leaderboard__threshold">
                          Threshold: {entry.qualificationThreshold}
                        </span>
                      ) : null}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <p className="admin-leaderboard__muted admin-leaderboard__note">
            Ranking follows backend ordering: cumulative score descending, equal scores equal rank, no secondary
            tie-breaker. Qualification status comes from existing verified backend qualification records.
          </p>
        </Card>
      ) : null}
    </div>
  );
}
