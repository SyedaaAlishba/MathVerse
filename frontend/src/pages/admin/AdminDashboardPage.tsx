import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { getAdminMonitoring } from '../../api/monitoringApi';
import { normalizeError, type ApiRequestError } from '../../api/httpClient';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import type { AdminMonitoringResponse } from '../../types/api';
import '../../styles/adminDashboard.css';

function isNoCompetitionAvailable(error: ApiRequestError | null): boolean {
  return error?.status === 404;
}

function monitoringErrorMessage(error: ApiRequestError): string {
  if (error.kind === 'network') {
    return 'Unable to connect to competition services. Check your connection and retry.';
  }
  if (error.status === 401) {
    return 'Your session has expired. Sign in again to continue.';
  }
  if (error.status === 403) {
    return 'You are not permitted to view admin dashboard data.';
  }
  if (error.status === 404) {
    return 'Dashboard data is not available yet.';
  }
  if (error.status === 503) {
    return 'Competition services are temporarily unavailable. Please retry.';
  }
  return error.message || 'Unable to load dashboard data. Please retry.';
}

function formatTimestamp(value: string | null | undefined): string {
  if (!value) return '—';
  return value;
}

export function AdminDashboardPage() {
  const [data, setData] = useState<AdminMonitoringResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<ApiRequestError | null>(null);

  const loadDashboard = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const response = await getAdminMonitoring();
      setData(response);
    } catch (err) {
      setError(normalizeError(err));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadDashboard();
  }, [loadDashboard]);

  const noCompetitionAvailable = !loading && (
    error?.status === 404
    || (error === null && data !== null && !data.competitionId)
  );

  return (
    <div className="admin-dashboard">
      <section className="admin-dashboard__intro" aria-labelledby="admin-dashboard-title">
        <div>
          <p className="admin-dashboard__eyebrow">Operations overview</p>
          <h1 id="admin-dashboard-title" className="admin-dashboard__title">Dashboard</h1>
          <p className="admin-dashboard__description">
            Current competition and operational status from verified backend monitoring data.
          </p>
        </div>
        <div className="admin-dashboard__intro-actions">
          <Button type="button" variant="secondary" onClick={() => void loadDashboard()} loading={loading} disabled={loading}>
            Refresh
          </Button>
        </div>
      </section>

      {loading ? (
        <Card className="admin-dashboard__panel">
          <LoadingIndicator label="Loading dashboard data" />
        </Card>
      ) : null}

      {noCompetitionAvailable ? (
        <Card className="admin-dashboard__panel" role="status">
          <h2 className="admin-dashboard__panel-title">No Competition Available</h2>
          <p className="admin-dashboard__panel-text">
            No competition has been created yet. Create a new competition to unlock dashboard monitoring data.
          </p>
          <div className="admin-dashboard__panel-actions">
            <Link className="mv-button mv-button--primary" to="/admin/competitions">
              Create Competition
            </Link>
          </div>
        </Card>
      ) : null}

      {!loading && error && !isNoCompetitionAvailable(error) ? (
        <Card className="admin-dashboard__panel" role="alert">
          <h2 className="admin-dashboard__panel-title">Dashboard unavailable</h2>
          <p className="admin-dashboard__panel-text">{monitoringErrorMessage(error)}</p>
          <div className="admin-dashboard__panel-actions">
            <Button type="button" variant="secondary" onClick={() => void loadDashboard()}>
              Try again
            </Button>
          </div>
        </Card>
      ) : null}

      {!loading && !error && !data ? (
        <Card className="admin-dashboard__panel">
          <h2 className="admin-dashboard__panel-title">No dashboard data</h2>
          <p className="admin-dashboard__panel-text">No monitoring data is available from the backend.</p>
        </Card>
      ) : null}

      {!loading && !error && data?.competitionId ? (
        <>
          <section className="admin-dashboard__grid" aria-label="Competition status overview">
            <Card className="admin-dashboard__panel">
              <p className="admin-dashboard__label">Competition</p>
              <h2 className="admin-dashboard__value">{data.competitionName || 'Unnamed competition'}</h2>
              <dl className="admin-dashboard__facts">
                <div>
                  <dt>Competition ID</dt>
                  <dd className="admin-dashboard__mono">{data.competitionId}</dd>
                </div>
                <div>
                  <dt>Status</dt>
                  <dd>{data.competitionStatus ?? '—'}</dd>
                </div>
                <div>
                  <dt>Global pause</dt>
                  <dd>{data.globalPaused ? 'Paused' : 'Not paused'}</dd>
                </div>
              </dl>
            </Card>

            <Card className="admin-dashboard__panel">
              <p className="admin-dashboard__label">Current round</p>
              {data.currentRound ? (
                <>
                  <h2 className="admin-dashboard__value">
                    {data.currentRound.roundName || `Round ${data.currentRound.roundNumber}`}
                  </h2>
                  <dl className="admin-dashboard__facts">
                    <div>
                      <dt>Round number</dt>
                      <dd>{data.currentRound.roundNumber}</dd>
                    </div>
                    <div>
                      <dt>Status</dt>
                      <dd>{data.currentRound.status}</dd>
                    </div>
                    <div>
                      <dt>Deadline</dt>
                      <dd className="admin-dashboard__mono">{formatTimestamp(data.currentRound.deadlineAt)}</dd>
                    </div>
                    <div>
                      <dt>Remaining seconds</dt>
                      <dd>{data.currentRound.remainingSeconds ?? '—'}</dd>
                    </div>
                  </dl>
                </>
              ) : (
                <>
                  <h2 className="admin-dashboard__value">No active or paused round</h2>
                  <p className="admin-dashboard__panel-text">
                    The monitoring snapshot does not report a current active or paused round.
                  </p>
                </>
              )}
            </Card>
          </section>

          <section className="admin-dashboard__grid admin-dashboard__grid--metrics" aria-label="Operational counts">
            <Card className="admin-dashboard__metric-card">
              <p className="admin-dashboard__label">Participating teams</p>
              <p className="admin-dashboard__metric-value">{data.participatingTeamCount}</p>
            </Card>
            <Card className="admin-dashboard__metric-card">
              <p className="admin-dashboard__label">Submission count</p>
              <p className="admin-dashboard__metric-value">{data.submissionCount}</p>
              <p className="admin-dashboard__metric-note">For the current monitored round, when available.</p>
            </Card>
            <Card className="admin-dashboard__metric-card">
              <p className="admin-dashboard__label">Pending verification</p>
              <p className="admin-dashboard__metric-value">{data.pendingVerificationCount}</p>
            </Card>
          </section>

          <section className="admin-dashboard__panel-wrap" aria-label="Health indicators">
            <Card className="admin-dashboard__panel">
              <div className="admin-dashboard__panel-head">
                <div>
                  <p className="admin-dashboard__label">Health indicators</p>
                  <h2 className="admin-dashboard__panel-title">Operational signals</h2>
                </div>
                <Link className="admin-dashboard__inline-link" to="/admin/super-over">
                  Open Super Over
                </Link>
              </div>

              {data.healthIndicators && data.healthIndicators.length > 0 ? (
                <ul className="admin-dashboard__health-list">
                  {data.healthIndicators.map((indicator) => (
                    <li key={`${indicator.code}-${indicator.status}`} className="admin-dashboard__health-item">
                      <span className="admin-dashboard__health-code">{indicator.code}</span>
                      <span className="admin-dashboard__health-status">{indicator.status}</span>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="admin-dashboard__panel-text">No health indicators were returned by the backend.</p>
              )}
            </Card>
          </section>
        </>
      ) : null}
    </div>
  );
}