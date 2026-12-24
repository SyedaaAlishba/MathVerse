import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { getAdminMonitoring } from '../../api/monitoringApi';
import { getAuditLogs, type AuditLogParams } from '../../api/auditLogApi';
import { ApiRequestError, normalizeError } from '../../api/httpClient';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { useCountdown } from '../../hooks/useCountdown';
import type { ReactElement } from 'react';
import type {
  AdminMonitoringResponse,
  AuditLogDto,
  AuditLogPageResponse,
  PageInfo,
  RoundStatus,
} from '../../types/api';
import '../../styles/adminMonitoring.css';

const DEFAULT_PAGE_SIZE = 50;

const DEFAULT_PAGE_INFO: PageInfo = {
  number: 0,
  size: DEFAULT_PAGE_SIZE,
  totalElements: 0,
  totalPages: 1,
  first: true,
  last: true,
  empty: true,
};

type AuditLogFilter = {
  actorId: string;
  action: string;
  entityType: string;
  entityId: string;
  from: string;
  to: string;
};

const EMPTY_FILTER: AuditLogFilter = {
  actorId: '',
  action: '',
  entityType: '',
  entityId: '',
  from: '',
  to: '',
};

function formatTimestamp(value: string | null | undefined): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

function formatRemaining(seconds: number | null): string {
  if (seconds === null || seconds === undefined) return '—';
  const total = Math.max(0, Math.floor(seconds));
  const minutes = Math.floor(total / 60);
  const remainingSeconds = total % 60;
  return `${minutes}:${remainingSeconds.toString().padStart(2, '0')}`;
}

function roundStatusBadgeClass(status: RoundStatus): string {
  switch (status) {
    case 'RESULTS_PENDING':
      return 'admin-mon__badge admin-mon__badge--pending';
    case 'RESULTS_VERIFIED':
      return 'admin-mon__badge admin-mon__badge--verified';
    case 'RESULTS_PUBLISHED':
      return 'admin-mon__badge admin-mon__badge--published';
    case 'ACTIVE':
      return 'admin-mon__badge admin-mon__badge--active';
    case 'PAUSED':
      return 'admin-mon__badge admin-mon__badge--paused';
    case 'READY':
      return 'admin-mon__badge admin-mon__badge--ready';
    default:
      return 'admin-mon__badge';
  }
}

/**
 * Maps backend error contract to user-safe wording. 401/403 keep fixed
 * session and permission wording; other statuses surface the backend message.
 */
function serviceErrorMessage(error: ApiRequestError, kind: 'monitoring' | 'audit', fallback: string): string {
  if (error.kind === 'network') return 'Unable to connect to the server. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'You are not permitted to view this admin data.';
  const what = kind === 'monitoring' ? 'monitoring data' : 'audit records';
  return error.message || `Unable to load ${what}. ${fallback}`;
}

function actorLabel(log: AuditLogDto): string {
  if (log.actorAdminDisplayName) return log.actorAdminDisplayName;
  if (log.actorTeamLoginId) return log.actorTeamLoginId;
  if (log.actorAdminId) return log.actorAdminId;
  if (log.actorTeamId) return log.actorTeamId;
  return 'System';
}

function actorKind(log: AuditLogDto): string {
  if (log.actorAdminDisplayName || log.actorAdminId) return '(admin)';
  if (log.actorTeamLoginId || log.actorTeamId) return '(team)';
  return '(system)';
}

function renderEventDetails(details: Record<string, unknown> | null): ReactElement {
  if (!details || Object.keys(details).length === 0) {
    return <span className="admin-mon__muted">—</span>;
  }
  return (
    <ul className="admin-mon__detail-list">
      {Object.entries(details).map(([key, value]) => {
        const text = typeof value === 'object' ? JSON.stringify(value) : String(value);
        return (
          <li key={key} className="admin-mon__detail-item">
            <span className="admin-mon__detail-key">{key}:</span>{' '}
            <span title={text} className="admin-mon__detail-value">{text}</span>
          </li>
        );
      })}
    </ul>
  );
}

export function AdminMonitoringPage() {
  const [monitoring, setMonitoring] = useState<AdminMonitoringResponse | null>(null);
  const [monitoringLoading, setMonitoringLoading] = useState(true);
  const [monitoringError, setMonitoringError] = useState<ApiRequestError | null>(null);

  const [auditLogs, setAuditLogs] = useState<AuditLogPageResponse | null>(null);
  const [auditLogsLoading, setAuditLogsLoading] = useState(true);
  const [auditLogsError, setAuditLogsError] = useState<ApiRequestError | null>(null);
  const [auditPage, setAuditPage] = useState(0);

  const [filters, setFilters] = useState<AuditLogFilter>({ ...EMPTY_FILTER });
  const filtersRef = useRef(filters);
  filtersRef.current = filters;

  // Server-authoritative countdown for Admin Monitoring.
  // The hook handles second-by-second clock-based recalculation anchored to
  // the server-provided remainingSeconds snapshot, with re-anchoring on new
  // snapshots and protection against background-tab drift.
  const { remainingSeconds: countdownRemaining } = useCountdown({
    deadlineAt: monitoring?.currentRound?.deadlineAt ?? null,
    serverTime: null, // fallback to deadlineAt - now on each tick
    paused: monitoring?.currentRound?.status !== 'ACTIVE',
    pausedSnapshot:
      monitoring?.currentRound?.status === 'PAUSED' && monitoring?.currentRound?.remainingSeconds != null
        ? monitoring.currentRound.remainingSeconds
        : null,
    startWhenReady: false,
  });

  const loadMonitoring = useCallback(async () => {
    setMonitoringLoading(true);
    setMonitoringError(null);
    try {
      setMonitoring(await getAdminMonitoring());
    } catch (err) {
      setMonitoring(null);
      setMonitoringError(normalizeError(err));
    } finally {
      setMonitoringLoading(false);
    }
  }, []);

  const loadAuditLogs = useCallback(async () => {
    setAuditLogsLoading(true);
    setAuditLogsError(null);
    try {
      const params: AuditLogParams = { page: auditPage, size: DEFAULT_PAGE_SIZE };
      const current = filtersRef.current;
      if (current.actorId) params.actorId = current.actorId;
      if (current.action) params.action = current.action;
      if (current.entityType) params.entityType = current.entityType;
      if (current.entityId) params.entityId = current.entityId;
      if (current.from) params.from = current.from;
      if (current.to) params.to = current.to;
      setAuditLogs(await getAuditLogs(params));
    } catch (err) {
      setAuditLogs(null);
      setAuditLogsError(normalizeError(err));
    } finally {
      setAuditLogsLoading(false);
    }
  }, [auditPage]);

  async function handleRefresh() {
    await Promise.allSettled([loadMonitoring(), loadAuditLogs()]);
  }

  function handleFilterChange(key: keyof AuditLogFilter) {
    return (event: React.ChangeEvent<HTMLInputElement>): void => {
      setFilters((current) => ({ ...current, [key]: event.target.value }));
    };
  }

  function handleClearFilters() {
    setFilters({ ...EMPTY_FILTER });
    filtersRef.current = { ...EMPTY_FILTER };
    setAuditPage(0);
    void loadAuditLogs();
  }

  async function handleApplyFilters() {
    setAuditPage(0);
    await loadAuditLogs();
  }

  function handlePreviousPage() {
    setAuditPage((current) => Math.max(0, current - 1));
  }

  function handleNextPage() {
    setAuditPage((current) => current + 1);
  }

  useEffect(() => {
    void loadMonitoring();
    void loadAuditLogs();
  }, [loadMonitoring, loadAuditLogs]);

  const currentRound = monitoring?.currentRound ?? null;
  const timerRunning = Boolean(currentRound?.status === 'ACTIVE' && currentRound?.deadlineAt);
  const pageInfo = auditLogs?.page ?? DEFAULT_PAGE_INFO;
  const logs = auditLogs?.content ?? [];
  const hasAnyFilter = Object.values(filters).some((value) => value !== '');
  const noCompetitionAvailable = !monitoringLoading && (
    monitoringError?.status === 404
    || (monitoringError === null && monitoring !== null && !monitoring.competitionId)
  );

  return (
    <div className="admin-mon">
      <section className="admin-mon__intro" aria-labelledby="admin-mon-title">
        <div>
          <p className="admin-mon__eyebrow">Admin monitoring &amp; audit logs</p>
          <h1 id="admin-mon-title" className="admin-mon__title">Monitoring</h1>
          <p className="admin-mon__description">
            Live competition and round status from the admin monitoring snapshot, plus the paginated audit log of
            admin and team actions. All data comes from existing admin APIs; no secrets or answer keys are displayed.
          </p>
        </div>
        <div className="admin-mon__intro-actions">
          <Button
            type="button"
            variant="secondary"
            onClick={() => void handleRefresh()}
            loading={monitoringLoading || auditLogsLoading}
            disabled={monitoringLoading || auditLogsLoading}
          >
            Refresh
          </Button>
        </div>
      </section>

      {monitoringLoading ? (
        <Card className="admin-mon__panel">
          <LoadingIndicator label="Loading competition monitoring data" />
        </Card>
      ) : null}

      {noCompetitionAvailable ? (
        <Card className="admin-mon__panel" role="status">
          <h2 className="admin-mon__panel-title">No Competition Available</h2>
          <p className="admin-mon__alert-text">
            No competition has been created yet. Create a new competition to start monitoring.
          </p>
          <div className="admin-mon__panel-actions">
            <Link className="mv-button mv-button--primary" to="/admin/competitions">
              Create Competition
            </Link>
          </div>
        </Card>
      ) : null}

      {!monitoringLoading && monitoringError && !noCompetitionAvailable ? (
        <Card className="admin-mon__panel" role="alert">
          <h2 className="admin-mon__panel-title">Monitoring unavailable</h2>
          <p className="admin-mon__alert-text">
            {serviceErrorMessage(monitoringError, 'monitoring', 'Please check your connection and retry.')}
          </p>
          <div className="admin-mon__panel-actions">
            <Button type="button" variant="secondary" onClick={() => void loadMonitoring()}>
              Try again
            </Button>
          </div>
        </Card>
      ) : null}

      {!monitoringLoading && !monitoringError && monitoring?.competitionId ? (
        <>
          <Card className="admin-mon__panel">
            <div className="admin-mon__panel-head">
              <div>
                <p className="admin-mon__label">Competition context</p>
                <h2 className="admin-mon__panel-title">
                  {monitoring.competitionName || 'Unnamed competition'}
                </h2>
              </div>
              <p className="admin-mon__muted">Source: admin monitoring API</p>
            </div>
            <dl className="admin-mon__facts">
              <div>
                <dt>Competition ID</dt>
                <dd className="admin-mon__mono">{monitoring.competitionId}</dd>
              </div>
              <div>
                <dt>Competition status</dt>
                <dd>{monitoring.competitionStatus ?? '—'}</dd>
              </div>
              <div>
                <dt>Global pause</dt>
                <dd>{monitoring.globalPaused ? 'Paused' : 'Not paused'}</dd>
              </div>
              <div>
                <dt>Pending verification</dt>
                <dd>{`${monitoring.pendingVerificationCount} round(s) awaiting verification`}</dd>
              </div>
              <div>
                <dt>Participating teams</dt>
                <dd>{monitoring.participatingTeamCount}</dd>
              </div>
              <div>
                <dt>Submissions (current round)</dt>
                <dd>{monitoring.submissionCount}</dd>
              </div>
            </dl>
            <p className="admin-mon__note">
              Team counts and submission counts are aggregate monitoring data. Per-team activity is visible to each
              team on its own dashboard; this page shows competition-level operational indicators only.
            </p>
          </Card>

          <Card className="admin-mon__panel">
            <div className="admin-mon__panel-head">
              <div>
                <p className="admin-mon__label">Current round</p>
                <h2 className="admin-mon__panel-title">Live status &amp; timer</h2>
              </div>
            </div>

            {!currentRound ? (
              <>
                <p className="admin-mon__muted">No active or paused round.</p>
                <p className="admin-mon__muted">
                  No countdown is shown when no round is active or paused.
                </p>
              </>
            ) : (
              <>
                <dl className="admin-mon__facts admin-mon__facts--wide">
                  <div>
                    <dt>Round</dt>
                    <dd>{currentRound.roundName || `Round ${currentRound.roundNumber}`}</dd>
                  </div>
                  <div>
                    <dt>Round number</dt>
                    <dd>{currentRound.roundNumber}</dd>
                  </div>
                  <div>
                    <dt>Status</dt>
                    <dd>
                      <span className={roundStatusBadgeClass(currentRound.status)}>
                        {currentRound.status}
                      </span>
                    </dd>
                  </div>
                  <div>
                    <dt>Deadline</dt>
                    <dd className="admin-mon__mono">{formatTimestamp(currentRound.deadlineAt)}</dd>
                  </div>
                  <div>
                    <dt>Time remaining</dt>
                    <dd className="admin-mon__mono admin-mon__timer">
                      {formatRemaining(countdownRemaining)}{timerRunning ? ' — live' : ' — frozen'}
                    </dd>
                  </div>
                </dl>
                <p className="admin-mon__muted">
                  {currentRound.status === 'PAUSED'
                    ? 'The round is paused; the remaining time is frozen at the value reported by the backend.'
                    : currentRound.status === 'ACTIVE'
                    ? 'The timer counts down locally from the monitoring snapshot deadline; refresh to resync with the server.'
                    : 'The round is not active, so no countdown is shown.'}
                </p>
              </>
            )}
          </Card>

          <Card className="admin-mon__panel">
            <div className="admin-mon__panel-head">
              <div>
                <p className="admin-mon__label">Operational indicators</p>
                <h2 className="admin-mon__panel-title">Health indicators</h2>
              </div>
            </div>
            {monitoring.healthIndicators && monitoring.healthIndicators.length > 0 ? (
              <ul className="admin-mon__health-list">
                {monitoring.healthIndicators.map((indicator) => (
                  <li key={indicator.code} className="admin-mon__health-item">
                    <span className="admin-mon__health-code">{indicator.code}</span>
                    <span className="admin-mon__health-status">{indicator.status}</span>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="admin-mon__muted">No health indicators were returned by the backend.</p>
            )}
          </Card>
        </>
      ) : null}

      <Card className="admin-mon__panel admin-mon__panel--audit" aria-labelledby="admin-mon-audit-title">
        <div className="admin-mon__panel-head">
          <div>
            <p className="admin-mon__label">Audit log</p>
            <h2 id="admin-mon-audit-title" className="admin-mon__panel-title">Admin audit log</h2>
          </div>
          <p className="admin-mon__muted">
            Paginated records of admin and team actions with actor, action, entity, timestamp, and event details.
          </p>
        </div>

        <form className="admin-mon__filters" onSubmit={(event) => { event.preventDefault(); void handleApplyFilters(); }}>
          <div className="admin-mon__filter">
            <label className="admin-mon__filter-label" htmlFor="filter-actor-id">
              Actor ID
            </label>
            <input
              id="filter-actor-id"
              className="admin-mon__filter-input"
              type="text"
              value={filters.actorId}
              onChange={handleFilterChange('actorId')}
              placeholder="admin or team id"
            />
          </div>
          <div className="admin-mon__filter">
            <label className="admin-mon__filter-label" htmlFor="filter-action">
              Action
            </label>
            <input
              id="filter-action"
              className="admin-mon__filter-input"
              type="text"
              value={filters.action}
              onChange={handleFilterChange('action')}
              placeholder="e.g. ROUND_PAUSED"
            />
          </div>
          <div className="admin-mon__filter">
            <label className="admin-mon__filter-label" htmlFor="filter-entity-type">
              Entity type
            </label>
            <input
              id="filter-entity-type"
              className="admin-mon__filter-input"
              type="text"
              value={filters.entityType}
              onChange={handleFilterChange('entityType')}
              placeholder="e.g. ROUND"
            />
          </div>
          <div className="admin-mon__filter">
            <label className="admin-mon__filter-label" htmlFor="filter-entity-id">
              Entity ID
            </label>
            <input
              id="filter-entity-id"
              className="admin-mon__filter-input"
              type="text"
              value={filters.entityId}
              onChange={handleFilterChange('entityId')}
              placeholder="e.g. round-1"
            />
          </div>
          <div className="admin-mon__filter">
            <label className="admin-mon__filter-label" htmlFor="filter-from">
              From (ISO-8601)
            </label>
            <input
              id="filter-from"
              className="admin-mon__filter-input"
              type="text"
              value={filters.from}
              onChange={handleFilterChange('from')}
              placeholder="2026-12-01T00:00:00Z"
            />
          </div>
          <div className="admin-mon__filter">
            <label className="admin-mon__filter-label" htmlFor="filter-to">
              To (ISO-8601)
            </label>
            <input
              id="filter-to"
              className="admin-mon__filter-input"
              type="text"
              value={filters.to}
              onChange={handleFilterChange('to')}
              placeholder="2026-12-02T00:00:00Z"
            />
          </div>
          <div className="admin-mon__filter-actions">
            <Button type="submit" variant="secondary" disabled={auditLogsLoading}>
              Apply filters
            </Button>
            <Button
              type="button"
              variant="ghost"
              onClick={() => { handleClearFilters(); }}
              disabled={auditLogsLoading || !hasAnyFilter}
            >
              Clear filters
            </Button>
          </div>
        </form>

        {auditLogsLoading ? (
          <div className="admin-mon__state">
            <LoadingIndicator label="Loading audit records" />
          </div>
        ) : null}

        {!auditLogsLoading && auditLogsError ? (
          <div className="admin-mon__alert admin-mon__alert--error" role="alert">
            <p className="admin-mon__alert-title">Audit records unavailable</p>
            <p className="admin-mon__alert-text">
              {serviceErrorMessage(auditLogsError, 'audit', 'Please check your connection and retry.')}
            </p>
            <div className="admin-mon__alert-actions">
              <Button type="button" variant="secondary" onClick={() => void loadAuditLogs()}>
                Try again
              </Button>
            </div>
          </div>
        ) : null}

        {!auditLogsLoading && !auditLogsError && auditLogs ? (
          <>
            {logs.length === 0 ? (
              <div className="admin-mon__empty" role="status">
                <p className="admin-mon__empty-title">
                  {hasAnyFilter ? 'No audit records match the current filters.' : 'No audit records have been recorded yet.'}
                </p>
                <p className="admin-mon__empty-text">Adjust the filters or clear them to see more records.</p>
              </div>
            ) : null}

            {logs.length > 0 ? (
              <>
                <div className="admin-mon__table-wrap">
                  <table className="admin-mon__table" aria-label="Audit records">
                    <thead>
                      <tr>
                        <th scope="col">Time</th>
                        <th scope="col">Actor</th>
                        <th scope="col">Action</th>
                        <th scope="col">Entity type</th>
                        <th scope="col">Entity ID</th>
                        <th scope="col">Event details</th>
                      </tr>
                    </thead>
                    <tbody>
                      {logs.map((log) => (
                        <tr key={log.id} className="admin-mon__row">
                          <td className="admin-mon__mono">{formatTimestamp(log.createdAt)}</td>
                          <td>
                            <span className="admin-mon__actor">{actorLabel(log)}</span>
                            <span className="admin-mon__actor-kind">{actorKind(log)}</span>
                          </td>
                          <td className="admin-mon__mono">{log.action}</td>
                          <td>{log.entityType}</td>
                          <td className="admin-mon__mono">{log.entityId ?? '—'}</td>
                          <td>{renderEventDetails(log.details)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>

                <div className="admin-mon__pagination" aria-label="Audit log pagination">
                  <p className="admin-mon__pagination-text">
                    Page {(pageInfo.number ?? 0) + 1} of {Math.max(pageInfo.totalPages, 1)}{' '}
                    ({pageInfo.totalElements} record(s) total)
                  </p>
                  <div className="admin-mon__pagination-actions">
                    <Button
                      type="button"
                      variant="secondary"
                      onClick={() => void handlePreviousPage()}
                      disabled={auditLogsLoading || pageInfo.first || (pageInfo.number ?? 0) <= 0}
                    >
                      Previous
                    </Button>
                    <Button
                      type="button"
                      variant="secondary"
                      onClick={() => void handleNextPage()}
                      disabled={auditLogsLoading || pageInfo.last}
                    >
                      Next
                    </Button>
                  </div>
                </div>

                <p className="admin-mon__note">
                  Event details show the sanitized operational details recorded by the backend. Credentials, tokens,
                  session material, and answer keys are never stored in audit details and are never displayed here.
                </p>
              </>
            ) : null}
          </>
        ) : null}
      </Card>
    </div>
  );
}
