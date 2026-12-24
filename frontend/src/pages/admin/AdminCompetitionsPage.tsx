import { useCallback, useEffect, useRef, useState } from 'react';
import { getAdminMonitoring } from '../../api/monitoringApi';
import { CompetitionCreationWizard } from '../../components/admin/CompetitionCreationWizard';
import {
  archiveCompetition,
  cancelCompetition,
  deleteCompetition,
  endCompetition,
  getAdminRound,
  getCompetitionDeletionImpact,
  getCompetitionDetails,
  listAdminRounds,
  listCompetitions,
  startRound,
  updateCompetitionStatus,
} from '../../api/competitionApi';
import { adjustRoundTimer, pauseRound, resumeRound } from '../../api/timerApi';
import { ApiRequestError, normalizeError } from '../../api/httpClient';
import { QuestionText } from '../../components/common/QuestionText';
import { Button } from '../../components/ui/Button';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { TextField } from '../../components/ui/TextField';
import type {
  AdminMonitoringResponse,
  CompetitionDeletionImpactView,
  CompetitionDetailsView,
  CompetitionStatus,
  CompetitionSummaryView,
  RoundStatusDto,
  RoundTimerAdjustmentResponse,
} from '../../types/api';
import '../../styles/adminCompetitions.css';

type ActionKind = 'start' | 'pause' | 'resume' | 'adjust' | 'competition' | 'create';

function formatTimestamp(value: string | null | undefined): string {
  if (!value) return '�';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

function errorMessage(error: ApiRequestError, fallback: string): string {
  if (error.kind === 'network') return 'Unable to connect to the server. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'You are not permitted to perform this admin action.';
  if (error.status === 404) return error.message || 'The requested resource was not found.';
  if (error.status === 409) {
    const details = (error.details ?? [])
      .map((detail) => `${detail.field}: ${detail.message}`)
      .filter(Boolean)
      .join('; ');
    const base = error.message || 'The action conflicts with the current backend state.';
    return details ? `${base}: ${details}` : base;
  }
  if (error.status === 400) return error.message || 'The request was invalid.';
  if (error.status === 415) return error.message || 'This action is not supported by the backend.';
  if (error.status === 503) return 'The service is temporarily unavailable. Please retry.';
  return error.message || fallback;
}

function roundStatusClass(status: RoundStatusDto['status']): string {
  switch (status) {
    case 'ACTIVE': return 'admin-comp__badge admin-comp__badge--active';
    case 'PAUSED': return 'admin-comp__badge admin-comp__badge--paused';
    case 'READY': return 'admin-comp__badge admin-comp__badge--ready';
    case 'ROUND_CLOSED': return 'admin-comp__badge admin-comp__badge--closed';
    case 'RESULTS_PENDING': return 'admin-comp__badge admin-comp__badge--pending';
    case 'RESULTS_VERIFIED': return 'admin-comp__badge admin-comp__badge--verified';
    case 'RESULTS_PUBLISHED': return 'admin-comp__badge admin-comp__badge--published';
    default: return 'admin-comp__badge';
  }
}

function competitionStatusClass(status: CompetitionStatus | null | undefined): string {
  if (status === 'ACTIVE') return 'admin-comp__badge admin-comp__badge--active';
  if (status === 'COMPLETED') return 'admin-comp__badge admin-comp__badge--published';
  if (status === 'ARCHIVED') return 'admin-comp__badge admin-comp__badge--closed';
  if (status === 'CANCELLED') return 'admin-comp__badge admin-comp__badge--cancelled';
  return 'admin-comp__badge admin-comp__badge--ready';
}

export function AdminCompetitionsPage() {
  const [monitoring, setMonitoring] = useState<AdminMonitoringResponse | null>(null);
  const [monitoringLoading, setMonitoringLoading] = useState(true);
  const [monitoringError, setMonitoringError] = useState<ApiRequestError | null>(null);

  const [rounds, setRounds] = useState<RoundStatusDto[]>([]);
  const [roundsLoading, setRoundsLoading] = useState(false);
  const [roundsError, setRoundsError] = useState<ApiRequestError | null>(null);

  const [selectedRoundId, setSelectedRoundId] = useState<string | null>(null);
  const [selectedRound, setSelectedRound] = useState<RoundStatusDto | null>(null);
  const [roundDetailLoading, setRoundDetailLoading] = useState(false);
  const [roundDetailError, setRoundDetailError] = useState<ApiRequestError | null>(null);
  const selectedRoundIdRef = useRef<string | null>(null);

  const [actionLoading, setActionLoading] = useState<ActionKind | null>(null);
  const [actionError, setActionError] = useState<ApiRequestError | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const [adjustSeconds, setAdjustSeconds] = useState('');
  const [adjustReason, setAdjustReason] = useState('');
  const [lastAdjustment, setLastAdjustment] = useState<RoundTimerAdjustmentResponse | null>(null);

  const [confirmEndOpen, setConfirmEndOpen] = useState(false);

  // Cancel competition confirmation.
  const [confirmCancelOpen, setConfirmCancelOpen] = useState(false);
  const [cancelTarget, setCancelTarget] = useState<{ id: string; name: string } | null>(null);
  const [cancelConfirmationName, setCancelConfirmationName] = useState('');

  // Full competition list and competition-specific details.
  const [competitions, setCompetitions] = useState<CompetitionSummaryView[]>([]);
  const [historyLoading, setHistoryLoading] = useState(false);
  const [historyError, setHistoryError] = useState<ApiRequestError | null>(null);
  const [selectedHistory, setSelectedHistory] = useState<CompetitionDetailsView | null>(null);
  const [historyDetailLoading, setHistoryDetailLoading] = useState(false);
  const [showCreateWizard, setShowCreateWizard] = useState(false);
  const effectiveCompetitions = competitions;

  // Permanent delete confirmation.
  const [deleteTarget, setDeleteTarget] = useState<{ id: string; name: string } | null>(null);
  const [deleteConfirmationName, setDeleteConfirmationName] = useState('');
  const [deletionImpact, setDeletionImpact] = useState<CompetitionDeletionImpactView | null>(null);
  const [deletionImpactLoading, setDeletionImpactLoading] = useState(false);

  const loadMonitoring = useCallback(async (): Promise<AdminMonitoringResponse | null> => {
    setMonitoringLoading(true);
    setMonitoringError(null);
    try {
      const data = await getAdminMonitoring();
      setMonitoring(data);
      return data;
    } catch (err) {
      setMonitoringError(normalizeError(err));
      setMonitoring(null);
      return null;
    } finally {
      setMonitoringLoading(false);
    }
  }, []);

  const loadRounds = useCallback(async (competitionId: string) => {
    setRoundsLoading(true);
    setRoundsError(null);
    try {
      const data = await listAdminRounds(competitionId);
      setRounds(data);
      setSelectedRoundId((current) => {
        if (current && !data.some((round) => round.roundId === current)) {
          selectedRoundIdRef.current = null;
          setSelectedRound(null);
          return null;
        }
        return current;
      });
    } catch (err) {
      setRoundsError(normalizeError(err));
      setRounds([]);
    } finally {
      setRoundsLoading(false);
    }
  }, []);

  const loadCompetitions = useCallback(async (): Promise<void> => {
    setHistoryLoading(true);
    setHistoryError(null);
    try {
      const data = await listCompetitions();
      setCompetitions(data);
    } catch (err) {
      setHistoryError(normalizeError(err));
      setCompetitions([]);
    } finally {
      setHistoryLoading(false);
    }
  }, []);

  const loadRoundDetail = useCallback(async (roundId: string) => {
    setRoundDetailLoading(true);
    setRoundDetailError(null);
    try {
      const data = await getAdminRound(roundId);
      if (selectedRoundIdRef.current === roundId) {
        setSelectedRound(data);
      }
    } catch (err) {
      if (selectedRoundIdRef.current === roundId) {
        setSelectedRound(null);
        setRoundDetailError(normalizeError(err));
      }
    } finally {
      setRoundDetailLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadMonitoring().then((data) => {
      if (data?.competitionId) void loadRounds(data.competitionId);
    });
    void loadCompetitions();
  }, [loadMonitoring, loadRounds, loadCompetitions]);

  function selectRound(roundId: string) {
    selectedRoundIdRef.current = roundId;
    setSelectedRoundId(roundId);
    setSelectedRound(null);
    setActionError(null);
    setActionSuccess(null);
    setLastAdjustment(null);
    void loadRoundDetail(roundId);
  }

  function clearSelectedRound() {
    selectedRoundIdRef.current = null;
    setSelectedRoundId(null);
    setSelectedRound(null);
    setRoundDetailError(null);
  }

  async function refreshCompetition() {
    const data = await loadMonitoring();
    if (data?.competitionId) await loadRounds(data.competitionId);
    await loadCompetitions();
  }

  async function refreshRound(roundId: string) {
    await refreshCompetition();
    if (selectedRoundIdRef.current === roundId) {
      await loadRoundDetail(roundId);
    }
  }

  async function runAction(kind: ActionKind, fn: () => Promise<void>) {
    setActionLoading(kind);
    setActionError(null);
    setActionSuccess(null);
    try {
      await fn();
    } catch (err) {
      setActionError(normalizeError(err));
    } finally {
      setActionLoading(null);
    }
  }

  async function handleActivateCompetition() {
    await runAction('competition', async () => {
      const res = await updateCompetitionStatus('ACTIVE');
      setActionSuccess(`Competition activated (status: ${res.status}).`);
      await refreshCompetition();
    });
  }

  async function handleEndCompetition() {
    const competitionId = monitoring?.competitionId;
    if (!competitionId) return;
    setActionLoading('competition');
    setActionError(null);
    setActionSuccess(null);
    try {
      const res = await endCompetition(competitionId);
      setConfirmEndOpen(false);
      clearSelectedRound();
      setActionSuccess(`Competition completed (status: ${res.status}). Results and leaderboard are preserved.`);
    } catch (err) {
      setActionError(normalizeError(err));
    } finally {
      setActionLoading(null);
      await refreshCompetition();
    }
  }

  function isCompetitionPaused() {
    return Boolean(monitoring?.globalPaused);
  }

  async function openCancelCompetition() {
    const competitionId = monitoring?.competitionId;
    const name = monitoring?.competitionName;
    if (!competitionId || !name) return;
    setCancelTarget({ id: competitionId, name });
    setCancelConfirmationName('');
    setActionError(null);
    setConfirmCancelOpen(true);
  }

  async function handleCancelCompetition() {
    if (!cancelTarget) return;
    setActionLoading('competition');
    setActionError(null);
    setActionSuccess(null);
    try {
      const res = await cancelCompetition(cancelTarget.id);
      setConfirmCancelOpen(false);
      setCancelTarget(null);
      setCancelConfirmationName('');
      clearSelectedRound();
      setActionSuccess(`Competition cancelled (status: ${res.status}). It cannot be resumed. All records are preserved; create a fresh competition if needed.`);
    } catch (err) {
      setActionError(normalizeError(err));
    } finally {
      setActionLoading(null);
      await refreshCompetition();
    }
  }

  async function handleCreateCompetitionCreated(createdName: string, roundCount: number) {
    clearSelectedRound();
    setLastAdjustment(null);
    setShowCreateWizard(false);
    setActionSuccess(`Competition "${createdName}" created with ${roundCount} rounds.`);
    await refreshCompetition();
  }

  async function handleArchiveCompetition(competitionId: string) {
    setActionLoading('competition');
    setActionError(null);
    setActionSuccess(null);
    try {
      const res = await archiveCompetition(competitionId);
      setActionSuccess(`Competition archived (status: ${res.status}); historical data is preserved.`);
    } catch (err) {
      setActionError(normalizeError(err));
    } finally {
      setActionLoading(null);
      await refreshCompetition();
    }
  }

  async function openDeleteCompetition(competitionId: string, name: string) {
    setDeleteTarget({ id: competitionId, name });
    setDeleteConfirmationName('');
    setDeletionImpact(null);
    setActionError(null);
    setDeletionImpactLoading(true);
    try {
      setDeletionImpact(await getCompetitionDeletionImpact(competitionId));
    } catch (err) {
      // On 404, the competition no longer exists; reset stale delete target
      setActionError(normalizeError(err));
      if ((err as ApiRequestError).status === 404) {
        setDeleteTarget(null);
        setDeletionImpact(null);
      }
    } finally {
      setDeletionImpactLoading(false);
    }
  }

  async function handleDeleteCompetition() {
    if (!deleteTarget) return;
    setActionLoading('competition');
    setActionError(null);
    setActionSuccess(null);
    try {
      await deleteCompetition(deleteTarget.id, deleteConfirmationName);
      const removedName = deleteTarget.name;
      setDeleteTarget(null);
      setDeleteConfirmationName('');
      setDeletionImpact(null);
      setSelectedHistory(null);
      clearSelectedRound();
      setActionSuccess(`Competition "${removedName}" was permanently deleted. Shared teams and questions are untouched.`);
    } catch (err) {
      setActionError(normalizeError(err));
      // On 404, the competition no longer exists; reset stale delete target
      if ((err as ApiRequestError).status === 404) {
        setDeleteTarget(null);
        setDeletionImpact(null);
      }
    } finally {
      setActionLoading(null);
      await refreshCompetition();
    }
  }

  async function openHistory(competitionId: string) {
    setHistoryDetailLoading(true);
    setHistoryError(null);
    try {
      setSelectedHistory(await getCompetitionDetails(competitionId));
    } catch (err) {
      setHistoryError(normalizeError(err));
      setSelectedHistory(null);
    } finally {
      setHistoryDetailLoading(false);
    }
  }

  async function handleStartRound(roundId: string) {
    await runAction('start', async () => {
      const res = await startRound(roundId);
      setActionSuccess(`Round started (status: ${res.status}).`);
      await refreshRound(roundId);
    });
  }

  async function handlePauseRound(roundId: string) {
    await runAction('pause', async () => {
      const res = await pauseRound(roundId);
      setActionSuccess(`Round paused (status: ${res.status}).`);
      await refreshRound(roundId);
    });
  }

  async function handleResumeRound(roundId: string) {
    await runAction('resume', async () => {
      const res = await resumeRound(roundId);
      setActionSuccess(`Round resumed (status: ${res.status}).`);
      await refreshRound(roundId);
    });
  }

  async function handleAdjustTimer(roundId: string) {
    const parsed = Number.parseInt(adjustSeconds, 10);
    if (!Number.isInteger(parsed) || adjustSeconds.trim() === '') {
      setActionError(new ApiRequestError({
        status: 400,
        code: 'INVALID_REQUEST',
        message: 'Adjustment seconds must be a valid integer.',
        kind: 'http',
      }));
      return;
    }
    await runAction('adjust', async () => {
      const res = await adjustRoundTimer(roundId, {
        adjustmentSeconds: parsed,
        reason: adjustReason.trim() || undefined,
      });
      setLastAdjustment(res);
      setActionSuccess(`Timer adjusted (${res.adjustmentSeconds > 0 ? '+' : ''}${res.adjustmentSeconds}s).`);
      await refreshRound(roundId);
    });
  }

  const activeRound = selectedRound && selectedRound.roundId === selectedRoundId ? selectedRound : null;
  const currentStatus = monitoring?.competitionStatus ?? null;
  const actionBlocked = actionLoading !== null;
  const noCompetitionAvailable = !monitoringLoading && (
    monitoringError?.status === 404
    || (monitoringError === null && monitoring !== null && !monitoring.competitionId)
  );

  const competitionNotExists = !monitoringLoading && monitoringError?.status === 404;

  return (
    <div className="admin-comp">
      <section className="admin-comp__intro" aria-labelledby="admin-comp-title">
        <div>
          <h1 id="admin-comp-title" className="admin-comp__title">Competition Operations</h1>
          <p className="admin-comp__subtitle">Rounds, timers, and competition lifecycle.</p>
        </div>
        <Button
          type="button"
          variant="secondary"
          onClick={() => void refreshCompetition()}
          loading={monitoringLoading}
          disabled={monitoringLoading || actionBlocked}
        >
          Refresh
        </Button>
      </section>

      {actionError ? (
        <div className="admin-comp__alert admin-comp__alert--error" role="alert">
          <p className="admin-comp__alert-title">Action failed</p>
          <p className="admin-comp__alert-text">{errorMessage(actionError, 'The admin action failed.')}</p>
        </div>
      ) : null}
      {actionSuccess ? (
        <div className="admin-comp__alert admin-comp__alert--success" role="status">
          <p className="admin-comp__alert-text">{actionSuccess}</p>
        </div>
      ) : null}

      {monitoringLoading && !monitoring ? <LoadingIndicator label="Loading competition data" /> : null}

      {competitionNotExists ? (
        <div className="admin-comp__alert admin-comp__alert--error" role="alert">
          <p className="admin-comp__alert-title">Competition no longer exists</p>
          <p className="admin-comp__alert-text">
            The competition is no longer available. It may have been deleted or archived. Return to the
            competition list to create a new one.
          </p>
        </div>
      ) : !monitoringLoading && monitoringError ? (
        <div className="admin-comp__alert admin-comp__alert--error" role="alert">
          <p className="admin-comp__alert-title">Competition unavailable</p>
          <p className="admin-comp__alert-text">{errorMessage(monitoringError, 'Unable to load competition data.')}</p>
          <Button type="button" variant="secondary" onClick={() => void refreshCompetition()}>Try again</Button>
        </div>
      ) : null}

      {noCompetitionAvailable ? (
        <section className="admin-comp__block" aria-labelledby="no-competition-title">
          <div className="admin-comp__block-head">
            <h2 id="no-competition-title" className="admin-comp__heading">No Competition Available</h2>
          </div>
          <p className="admin-comp__muted">
            No competition has been created yet. Use the existing creation workflow below to set up your first
            competition. Nothing existing will be overwritten.
          </p>
          <CompetitionCreationWizard onCreated={handleCreateCompetitionCreated} />
        </section>
      ) : null}

      {!noCompetitionAvailable && monitoring?.competitionId ? (
        <>
          <section className="admin-comp__block" aria-labelledby="current-competition-title">
            <div className="admin-comp__block-head">
              <h2 id="current-competition-title" className="admin-comp__heading">Current competition</h2>
              <span className={competitionStatusClass(currentStatus)}>{currentStatus ?? '�'}</span>
            </div>

            <div className="admin-comp__table-wrap">
              <table className="admin-comp__table">
                <thead>
                  <tr>
                    <th scope="col">Name</th>
                    <th scope="col">Status</th>
                    <th scope="col">Teams</th>
                    <th scope="col">Submissions</th>
                  </tr>
                </thead>
                <tbody>
                  <tr>
                    <td>{monitoring.competitionName || 'Unnamed competition'}</td>
                    <td>{currentStatus ?? '�'}</td>
                    <td>{monitoring.participatingTeamCount}</td>
                    <td>{monitoring.submissionCount}</td>
                  </tr>
                </tbody>
              </table>
            </div>

            <div className="admin-comp__actions">
              {currentStatus === 'NOT_STARTED' ? (
                <Button
                  type="button"
                  onClick={() => void handleActivateCompetition()}
                  loading={actionLoading === 'competition'}
                  disabled={actionBlocked}
                >
                  Start competition
                </Button>
              ) : null}
              {currentStatus === 'ACTIVE' ? (
                <>
                  <Button
                    type="button"
                    onClick={() => setConfirmEndOpen(true)}
                    loading={actionLoading === 'competition'}
                    disabled={actionBlocked}
                  >
                    End Competition
                  </Button>
                  {isCompetitionPaused() ? (
                    <Button
                      type="button"
                      variant="secondary"
                      onClick={() => void openCancelCompetition()}
                      loading={actionLoading === 'competition'}
                      disabled={actionBlocked}
                    >
                      Cancel Competition
                    </Button>
                  ) : null}
                </>
              ) : null}
              {currentStatus === 'NOT_STARTED' ? (
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() => void openCancelCompetition()}
                  loading={actionLoading === 'competition'}
                  disabled={actionBlocked}
                >
                  Cancel Competition
                </Button>
              ) : null}
              {currentStatus === 'COMPLETED' || currentStatus === 'ARCHIVED' || currentStatus === 'CANCELLED' ? (
                <p className="admin-comp__muted">
                  {currentStatus === 'ARCHIVED'
                    ? 'Competition archived. Historical results, teams, questions, rounds and scores remain available.'
                    : currentStatus === 'CANCELLED'
                    ? 'Competition cancelled. It cannot be resumed. All results, teams, questions, rounds, scores and audit history are preserved.'
                    : 'Competition completed. Results and leaderboard remain available.'}
                </p>
              ) : null}
              {currentStatus === 'COMPLETED' ? (
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() => { if (monitoring.competitionId) void handleArchiveCompetition(monitoring.competitionId); }}
                  disabled={actionBlocked}
                >
                  Archive Competition
                </Button>
              ) : null}
              {currentStatus !== null ? (
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() => { if (monitoring.competitionId) void openDeleteCompetition(monitoring.competitionId, monitoring.competitionName || ''); }}
                  disabled={actionBlocked}
                >
                  Delete Competition
                </Button>
              ) : null}
              {currentStatus === 'COMPLETED' || currentStatus === 'ARCHIVED' || currentStatus === 'CANCELLED' ? (
                <Button
                  type="button"
                  onClick={() => setShowCreateWizard((v) => !v)}
                  disabled={actionBlocked}
                >
                  Create New Competition
                </Button>
              ) : null}
            </div>

            {(currentStatus === 'COMPLETED' || currentStatus === 'ARCHIVED') && showCreateWizard ? (
              <CompetitionCreationWizard
                onCreated={handleCreateCompetitionCreated}
                onCancel={() => setShowCreateWizard(false)}
              />
            ) : null}
          </section>

          <div className="admin-comp__layout">
            <section className="admin-comp__block" aria-labelledby="rounds-title">
              <div className="admin-comp__block-head">
                <h2 id="rounds-title" className="admin-comp__heading">Rounds</h2>
                <Button
                  type="button"
                  variant="ghost"
                  onClick={() => {
                    if (monitoring.competitionId) void loadRounds(monitoring.competitionId);
                  }}
                  disabled={roundsLoading}
                >
                  Refresh rounds
                </Button>
              </div>

              {roundsLoading ? <LoadingIndicator label="Loading rounds" /> : null}

              {!roundsLoading && roundsError ? (
                <div className="admin-comp__alert admin-comp__alert--error" role="alert">
                  <p className="admin-comp__alert-text">{errorMessage(roundsError, 'Unable to load rounds.')}</p>
                </div>
              ) : null}

              {!roundsLoading && !roundsError && rounds.length === 0 ? (
                <p className="admin-comp__muted">No rounds were returned for this competition.</p>
              ) : null}

              {!roundsLoading && !roundsError && rounds.length > 0 ? (
                <div className="admin-comp__table-wrap">
                  <table className="admin-comp__table">
                    <thead>
                      <tr>
                        <th scope="col">#</th>
                        <th scope="col">Round</th>
                        <th scope="col">Status</th>
                        <th scope="col">Deadline</th>
                        <th scope="col">Action</th>
                      </tr>
                    </thead>
                    <tbody>
                      {rounds.map((round) => (
                        <tr
                          key={round.roundId}
                          className={selectedRoundId === round.roundId ? 'admin-comp__row--selected' : undefined}
                        >
                          <td>{round.roundNumber}</td>
                          <td>{round.roundName || `Round ${round.roundNumber}`}</td>
                          <td><span className={roundStatusClass(round.status)}>{round.status}</span></td>
                          <td className="admin-comp__mono">{formatTimestamp(round.deadlineAt)}</td>
                          <td>
                            <Button
                              type="button"
                              variant="ghost"
                              onClick={() => selectRound(round.roundId)}
                              disabled={actionBlocked}
                            >
                              {selectedRoundId === round.roundId ? 'Selected' : 'Select'}
                            </Button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              ) : null}
            </section>

            <section className="admin-comp__block" aria-labelledby="round-detail-title">
              <div className="admin-comp__block-head">
                <h2 id="round-detail-title" className="admin-comp__heading">Selected round</h2>
                {selectedRoundId ? (
                  <Button
                    type="button"
                    variant="ghost"
                    onClick={() => void loadRoundDetail(selectedRoundId)}
                    disabled={roundDetailLoading}
                  >
                    Refresh round
                  </Button>
                ) : null}
              </div>

              {!selectedRoundId ? <p className="admin-comp__muted">Select a round to view its details.</p> : null}
              {roundDetailLoading ? <LoadingIndicator label="Loading round details" /> : null}
              {!roundDetailLoading && roundDetailError ? (
                <div className="admin-comp__alert admin-comp__alert--error" role="alert">
                  <p className="admin-comp__alert-text">{errorMessage(roundDetailError, 'Unable to load round details.')}</p>
                </div>
              ) : null}

              {!roundDetailLoading && !roundDetailError && activeRound ? (
                <div className="admin-comp__round-detail">
                  <dl className="admin-comp__facts">
                    <div><dt>Round</dt><dd>{activeRound.roundName || `Round ${activeRound.roundNumber}`}</dd></div>
                    <div><dt>Status</dt><dd><span className={roundStatusClass(activeRound.status)}>{activeRound.status}</span></dd></div>
                    <div><dt>Duration</dt><dd>{activeRound.durationSeconds ?? '�'}s</dd></div>
                    <div><dt>Started at</dt><dd className="admin-comp__mono">{formatTimestamp(activeRound.startedAt)}</dd></div>
                    <div><dt>Deadline at</dt><dd className="admin-comp__mono">{formatTimestamp(activeRound.deadlineAt)}</dd></div>
                    <div><dt>Paused at</dt><dd className="admin-comp__mono">{formatTimestamp(activeRound.pausedAt)}</dd></div>
                    <div><dt>Remaining at pause</dt><dd>{activeRound.remainingSecondsAtPause ?? '�'}</dd></div>
                    <div><dt>Results published</dt><dd className="admin-comp__mono">{formatTimestamp(activeRound.resultsPublishedAt)}</dd></div>
                  </dl>

                  <div className="admin-comp__actions">
                    {activeRound.status === 'READY' ? (
                      <Button
                        type="button"
                        onClick={() => void handleStartRound(activeRound.roundId)}
                        loading={actionLoading === 'start'}
                        disabled={actionBlocked}
                      >
                        Start Round
                      </Button>
                    ) : null}
                    {activeRound.status === 'ACTIVE' ? (
                      <Button
                        type="button"
                        variant="secondary"
                        onClick={() => void handlePauseRound(activeRound.roundId)}
                        loading={actionLoading === 'pause'}
                        disabled={actionBlocked}
                      >
                        Pause Round
                      </Button>
                    ) : null}
                    {activeRound.status === 'PAUSED' ? (
                      <Button
                        type="button"
                        variant="secondary"
                        onClick={() => void handleResumeRound(activeRound.roundId)}
                        loading={actionLoading === 'resume'}
                        disabled={actionBlocked}
                      >
                        Resume Round
                      </Button>
                    ) : null}
                  </div>

                  <div className="admin-comp__timer">
                    <h3 className="admin-comp__subheading">Timer adjustment</h3>
                    <div className="admin-comp__adjust-grid">
                      <TextField
                        label="Adjustment seconds"
                        name="adjust-seconds"
                        value={adjustSeconds}
                        onChange={(event) => setAdjustSeconds(event.target.value)}
                        placeholder="e.g. 60 or -30"
                      />
                      <TextField
                        label="Reason (optional)"
                        name="adjust-reason"
                        value={adjustReason}
                        onChange={(event) => setAdjustReason(event.target.value)}
                      />
                    </div>
                    <div className="admin-comp__actions">
                      <Button
                        type="button"
                        variant="secondary"
                        onClick={() => void handleAdjustTimer(activeRound.roundId)}
                        loading={actionLoading === 'adjust'}
                        disabled={actionBlocked}
                      >
                        Adjust timer
                      </Button>
                    </div>
                    {lastAdjustment ? (
                      <dl className="admin-comp__facts">
                        <div><dt>Previous deadline</dt><dd className="admin-comp__mono">{formatTimestamp(lastAdjustment.previousDeadlineAt)}</dd></div>
                        <div><dt>New deadline</dt><dd className="admin-comp__mono">{formatTimestamp(lastAdjustment.newDeadlineAt)}</dd></div>
                        <div><dt>Adjustment</dt><dd>{lastAdjustment.adjustmentSeconds}s</dd></div>
                      </dl>
                    ) : null}
                  </div>
                </div>
              ) : null}
            </section>
          </div>

          {/* ------------------------- All competitions ------------------------- */}
          <section className="admin-comp__block" aria-labelledby="history-title">
            <div className="admin-comp__block-head">
              <h2 id="history-title" className="admin-comp__heading">All Competitions</h2>
              <Button type="button" variant="ghost" onClick={() => void loadCompetitions()} disabled={historyLoading}>
                Refresh competitions
              </Button>
            </div>
            {historyLoading ? <LoadingIndicator label="Loading competition history" /> : null}
            {historyError ? (
              <div className="admin-comp__alert admin-comp__alert--error" role="alert">
                <p className="admin-comp__alert-text">{errorMessage(historyError, 'Unable to load history.')}</p>
              </div>
            ) : null}

            {effectiveCompetitions.length === 0 ? (
              <p className="admin-comp__muted">No competitions found.</p>
            ) : (
              <div className="admin-comp__table-wrap">
                <table className="admin-comp__table">
                  <thead><tr><th scope="col">Name</th><th scope="col">Status</th><th scope="col">Created</th><th scope="col">Actions</th></tr></thead>
                  <tbody>
                    {effectiveCompetitions.map((competition) => (
                        <tr key={competition.competitionId}>
                          <td>{competition.name}</td>
                          <td>{competition.status}</td>
                          <td className="admin-comp__mono">{formatTimestamp(competition.createdAt)}</td>
                          <td>
                            <Button type="button" variant="ghost" onClick={() => void openHistory(competition.competitionId)}>
                              Details
                            </Button>
                            {competition.status === 'COMPLETED' ? (
                              <Button type="button" variant="secondary" onClick={() => void handleArchiveCompetition(competition.competitionId)} disabled={actionBlocked}>
                                Archive
                              </Button>
                            ) : null}
                            <Button type="button" variant="secondary" onClick={() => void openDeleteCompetition(competition.competitionId, competition.name)} disabled={actionBlocked}>
                              Delete
                            </Button>
                          </td>
                        </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>

          {/* ------------------------- Historical detail ------------------------- */}
          {historyDetailLoading ? <LoadingIndicator label="Loading competition history" /> : null}
          {selectedHistory ? (
            <section className="admin-comp__block" aria-labelledby="history-detail-title">
              <div className="admin-comp__block-head">
                <h2 id="history-detail-title" className="admin-comp__heading">{selectedHistory.name}</h2>
                <span className={competitionStatusClass(selectedHistory.status)}>{selectedHistory.status}</span>
              </div>
              <p className="admin-comp__muted">
                Competition-specific details only. This read-only view does not change the competition or any other
                competition’s records.
              </p>
              <dl className="admin-comp__facts">
                <div><dt>Created</dt><dd>{formatTimestamp(selectedHistory.createdAt)}</dd></div>
                <div><dt>Teams</dt><dd>{selectedHistory.selectedTeamCount}</dd></div>
                <div><dt>Assigned questions</dt><dd>{selectedHistory.assignedQuestionCount}</dd></div>
                <div><dt>Submissions</dt><dd>{selectedHistory.submissions.length}</dd></div>
                <div><dt>Super Over</dt><dd>{selectedHistory.superOver.length}</dd></div>
              </dl>

              <h3 className="admin-comp__subheading">Rounds</h3>
              <ul>
                {selectedHistory.rounds.map((round) => (
                  <li key={round.roundId}>
                    <strong>{round.roundNumber}. {round.roundName}</strong> � {round.status}; {round.questions.length} questions;
                    {' '}duration {round.durationSeconds}s
                  </li>
                ))}
              </ul>

              <h3 className="admin-comp__subheading">Teams</h3>
              <ul>{selectedHistory.teams.map((t) => <li key={t.teamId}>{t.teamName}</li>)}</ul>

              <h3 className="admin-comp__subheading">Leaderboard</h3>
              <div className="admin-comp__table-wrap">
                <table className="admin-comp__table">
                  <thead><tr><th scope="col">Rank</th><th scope="col">Team</th><th scope="col">Points</th></tr></thead>
                  <tbody>{selectedHistory.leaderboard.map((entry) => (
                    <tr key={entry.teamId}><td>{entry.rank}</td><td>{entry.teamName}</td><td>{entry.cumulativePoints}</td></tr>
                  ))}</tbody>
                </table>
              </div>

              <h3 className="admin-comp__subheading">Scores</h3>
              <ul>
                {selectedHistory.scores.map((s, i) => (
                  <li key={`${s.roundId}-${s.teamId ?? i}`}>
                    Round {s.roundNumber} {s.teamName ?? s.teamId}: {s.totalPoints} pts ({s.correctAnswers} correct, {s.submittedAnswers} answered)
                  </li>
                ))}
              </ul>

              <h3 className="admin-comp__subheading">Questions</h3>
              <ul>
                {selectedHistory.questions.map((q) => (
                  <li key={`${q.roundId}-${q.questionId}`}>
                    {q.roundNumber ? `R${q.roundNumber} ` : ''}
                    <QuestionText text={q.questionText} />
                  </li>
                ))}
              </ul>

              <h3 className="admin-comp__subheading">Submissions</h3>
              <ul>
                {selectedHistory.submissions.map((s) => (
                  <li key={s.submissionId}>{s.teamName ?? s.teamId} � {s.context} � {s.correct ? 'correct' : 'incorrect'}</li>
                ))}
              </ul>
              {selectedHistory.qualifications.length > 0 ? (
                <>
                  <h3 className="admin-comp__subheading">Qualifications &amp; eliminations</h3>
                  <ul>{selectedHistory.qualifications.map((q, i) => (
                    <li key={`${q.roundId}-${q.teamId ?? i}`}>{q.teamName}: {q.qualified ? 'QUALIFIED' : 'ELIMINATED'}</li>
                  ))}</ul>
                </>
              ) : null}
            </section>
          ) : null}
        </>
      ) : null}

      {confirmEndOpen ? (
        <div className="admin-comp__modal-backdrop">
          <div
            className="admin-comp__modal"
            role="dialog"
            aria-modal="true"
            aria-labelledby="end-competition-title"
          >
            <h2 id="end-competition-title" className="admin-comp__heading">End competition?</h2>
            <p className="admin-comp__muted">
              This marks {monitoring?.competitionName || 'the current competition'} as COMPLETED. Teams cannot
              participate further, and all results and leaderboard data are preserved.
            </p>
            {actionError ? (
              <div className="admin-comp__alert admin-comp__alert--error" role="alert">
                <p className="admin-comp__alert-text">{errorMessage(actionError, 'The competition could not be ended.')}</p>
              </div>
            ) : null}
            <div className="admin-comp__actions">
              <Button
                type="button"
                variant="secondary"
                onClick={() => setConfirmEndOpen(false)}
                disabled={actionLoading === 'competition'}
              >
                Cancel
              </Button>
              <Button
                type="button"
                onClick={() => void handleEndCompetition()}
                loading={actionLoading === 'competition'}
                disabled={actionBlocked}
              >
                End Competition
              </Button>
            </div>
          </div>
        </div>
      ) : null}
      {confirmCancelOpen ? (
        <div className="admin-comp__modal-backdrop">
          <div
            className="admin-comp__modal"
            role="dialog"
            aria-modal="true"
            aria-labelledby="cancel-competition-title"
          >
            <h2 id="cancel-competition-title" className="admin-comp__heading">
              Cancel competition?
            </h2>
            <p className="admin-comp__muted">
              This will cancel <strong>{cancelTarget?.name || 'the current competition'}</strong>. A cancelled competition
              <strong>cannot be resumed or started again</strong>. All results, submissions, scores, teams, questions, rounds
              and audit history are preserved. You can create a fresh competition afterward if needed.
            </p>
            {actionError ? (
              <div className="admin-comp__alert admin-comp__alert--error" role="alert">
                <p className="admin-comp__alert-text">{errorMessage(actionError, 'The competition could not be cancelled.')}</p>
              </div>
            ) : null}
            <label className="admin-comp__muted" htmlFor="cancel-confirmation-name">
              Type the exact competition name <strong>{cancelTarget?.name}</strong> to confirm:
            </label>
            <input
              id="cancel-confirmation-name"
              value={cancelConfirmationName}
              onChange={(e) => setCancelConfirmationName(e.target.value)}
              autoComplete="off"
            />
            <div className="admin-comp__actions">
              <Button
                type="button"
                variant="secondary"
                onClick={() => setConfirmCancelOpen(false)}
                disabled={actionLoading === 'competition'}
              >
                Keep competition
              </Button>
              <Button
                type="button"
                variant="secondary"
                onClick={() => void handleCancelCompetition()}
                loading={actionLoading === 'competition'}
                disabled={
                  actionBlocked
                  || cancelTarget === null
                  || cancelConfirmationName !== cancelTarget.name
                }
              >
                Cancel Competition
              </Button>
            </div>
          </div>
        </div>
      ) : null}
      {deleteTarget ? (
        <div className="admin-comp__modal-backdrop">
          <div
            className="admin-comp__modal"
            role="dialog"
            aria-modal="true"
            aria-labelledby="delete-competition-title"
          >
            <h2 id="delete-competition-title" className="admin-comp__heading">
              Permanently delete �{deleteTarget.name}�?
            </h2>
            <p className="admin-comp__muted">
              This permanently deletes the competition <strong>{deleteTarget.name}</strong> and every
              competition-specific record. Deletion cannot be undone. Shared team master records and shared
              question master records are NOT deleted. No other competition or its results are affected.
              Append-only audit history referencing this competition is retained.
            </p>

            <h3 className="admin-comp__subheading">Associated records that will be removed</h3>
            {deletionImpactLoading ? <LoadingIndicator label="Loading deletion impact" /> : null}
            {deletionImpact ? (
              <ul>
                <li>Rounds: {deletionImpact.rounds}</li>
                <li>Competition memberships (teams remain): {deletionImpact.teams}</li>
                <li>Round question assignments (questions remain): {deletionImpact.assignedQuestions}</li>
                <li>Round participation: {deletionImpact.roundParticipation}</li>
                <li>Submissions (including accepted answers): {deletionImpact.submissions}</li>
                <li>Score events: {deletionImpact.scoreEvents}</li>
                <li>Round scores: {deletionImpact.roundScores}</li>
                <li>Qualifications / eliminations: {deletionImpact.qualifications}</li>
                <li>Super Over tie-breaks: {deletionImpact.superOverTieBreaks}</li>
                <li>Super Over questions (slots; shared question masters remain): {deletionImpact.superOverQuestions}</li>
                <li>Super Over participants: {deletionImpact.superOverParticipants}</li>
                <li>Leaderboards / final results: recomputed from this competition�s removed scores; no other competition is touched</li>
              </ul>
            ) : null}
            {deletionImpact && deletionImpact.blockers.length > 0 ? (
              <div className="admin-comp__alert admin-comp__alert--error" role="alert">
                <p className="admin-comp__alert-title">Deletion blocked</p>
                <ul>{deletionImpact.blockers.map((b) => <li key={b}>{b}</li>)}</ul>
              </div>
            ) : null}

            <label className="admin-comp__muted" htmlFor="delete-confirmation-name">
              Type the exact competition name <strong>{deleteTarget.name}</strong> to confirm:
            </label>
            <input
              id="delete-confirmation-name"
              value={deleteConfirmationName}
              onChange={(e) => setDeleteConfirmationName(e.target.value)}
              autoComplete="off"
            />

            {actionError ? (
              <div className="admin-comp__alert admin-comp__alert--error" role="alert">
                <p className="admin-comp__alert-text">{errorMessage(actionError, 'The competition could not be deleted.')}</p>
              </div>
            ) : null}
            <div className="admin-comp__actions">
              <Button type="button" variant="secondary" onClick={() => setDeleteTarget(null)} disabled={actionLoading === 'competition'}>
                Cancel
              </Button>
              <Button
                type="button"
                variant="secondary"
                onClick={() => void handleDeleteCompetition()}
                loading={actionLoading === 'competition'}
                disabled={
                  actionBlocked
                  || deletionImpactLoading
                  || deletionImpact === null
                  || deleteConfirmationName !== deleteTarget.name
                  || (deletionImpact?.blockers.length ?? 0) > 0
                }
              >
                Permanently delete
              </Button>
            </div>
          </div>
        </div>
      ) : null}
    </div>
  );
}
