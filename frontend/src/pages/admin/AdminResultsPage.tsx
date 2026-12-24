import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { listCompetitions, listHistoricalCompetitions } from '../../api/competitionApi';
import {
  getAdminCompetitionResults,
  getAdminRoundResults,
  getAdminTeamRoundDetail,
} from '../../api/resultsApi';
import { ApiRequestError, normalizeError } from '../../api/httpClient';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import type {
  AdminCompetitionResultsView,
  AdminQualificationStatus,
  AdminRoundResultsView,
  AdminTeamRoundDetailView,
  AdminTeamRoundOptionView,
  CompetitionSummaryView,
  RoundStatus,
} from '../../types/api';
import '../../styles/adminResults.css';

function formatTimestamp(value: string | null | undefined): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

function formatOption(option: AdminTeamRoundOptionView | null | undefined): string {
  if (!option) return '—';
  const label = option.optionLabel ? `${option.optionLabel}. ` : '';
  return `${label}${option.optionText ?? ''}`.trim() || '—';
}

function resultsStage(status: RoundStatus): string {
  switch (status) {
    case 'RESULTS_PENDING':
      return 'Awaiting automatic finalization';
    case 'RESULTS_VERIFIED':
      return 'Verified (automatic)';
    case 'RESULTS_PUBLISHED':
      return 'Published';
    case 'ROUND_CLOSED':
      return 'Closed; results finalizing';
    default:
      return 'Results not finalized/published';
  }
}

function roundStatusClass(status: RoundStatus): string {
  switch (status) {
    case 'RESULTS_PENDING':
      return 'admin-res__badge admin-res__badge--pending';
    case 'RESULTS_VERIFIED':
      return 'admin-res__badge admin-res__badge--verified';
    case 'RESULTS_PUBLISHED':
      return 'admin-res__badge admin-res__badge--published';
    case 'ACTIVE':
      return 'admin-res__badge admin-res__badge--active';
    case 'PAUSED':
      return 'admin-res__badge admin-res__badge--paused';
    case 'READY':
      return 'admin-res__badge admin-res__badge--ready';
    default:
      return 'admin-res__badge';
  }
}

function qualificationClass(status: AdminQualificationStatus): string {
  switch (status) {
    case 'QUALIFIED':
      return 'admin-res__badge admin-res__qualification--qualified';
    case 'ELIMINATED':
      return 'admin-res__badge admin-res__qualification--eliminated';
    default:
      return 'admin-res__badge admin-res__qualification--not-applicable';
  }
}

/**
 * Renders the shared ApiError contract. 401/403 keep the fixed session and
 * permission wording; conflicts keep the backend code so operators can see
 * which state the backend rejected.
 */
function errorMessage(error: ApiRequestError, fallback: string): string {
  if (error.kind === 'network') return 'Unable to connect to the server. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'You are not permitted to perform this admin action.';
  const body = error.message || fallback;
  if (error.status === 409 && error.code) return `${error.code}: ${body}`;
  return body;
}

function mergeCompetitions(
  current: CompetitionSummaryView[],
  historical: CompetitionSummaryView[],
): CompetitionSummaryView[] {
  const byId = new Map<string, CompetitionSummaryView>();
  for (const competition of [...current, ...historical]) {
    if (!competition || typeof competition.competitionId !== 'string') continue;
    const existing = byId.get(competition.competitionId);
    if (!existing) {
      byId.set(competition.competitionId, competition);
    } else if (competition.historical && !existing.historical) {
      byId.set(competition.competitionId, competition);
    }
  }
  return Array.from(byId.values());
}

export function AdminResultsPage() {
  const [competitions, setCompetitions] = useState<CompetitionSummaryView[]>([]);
  const [competitionsLoading, setCompetitionsLoading] = useState(true);
  const [competitionsError, setCompetitionsError] = useState<ApiRequestError | null>(null);
  const [selectedCompetitionId, setSelectedCompetitionId] = useState('');
  const selectedCompetitionIdRef = useRef('');

  const [overview, setOverview] = useState<AdminCompetitionResultsView | null>(null);
  const [overviewLoading, setOverviewLoading] = useState(false);
  const [overviewError, setOverviewError] = useState<ApiRequestError | null>(null);
  const overviewRequestRef = useRef(0);

  const [selectedRoundId, setSelectedRoundId] = useState('');
  const selectedRoundIdRef = useRef('');
  const [roundResults, setRoundResults] = useState<AdminRoundResultsView | null>(null);
  const [roundLoading, setRoundLoading] = useState(false);
  const [roundError, setRoundError] = useState<ApiRequestError | null>(null);
  const roundRequestRef = useRef(0);

  const [selectedTeamId, setSelectedTeamId] = useState('');
  const selectedTeamIdRef = useRef('');
  const [selectedTeamName, setSelectedTeamName] = useState('');
  const [teamDetail, setTeamDetail] = useState<AdminTeamRoundDetailView | null>(null);
  const [teamDetailLoading, setTeamDetailLoading] = useState(false);
  const [teamDetailError, setTeamDetailError] = useState<ApiRequestError | null>(null);
  const teamRequestRef = useRef(0);

  const loadCompetitions = useCallback(async (): Promise<void> => {
    setCompetitionsLoading(true);
    setCompetitionsError(null);
    try {
      // listCompetitions includes historical competitions, but merge both
      // endpoints so completed/archived/cancelled competitions are always
      // available in the selector even if either endpoint is scoped differently.
      const results = await Promise.allSettled([listCompetitions(), listHistoricalCompetitions()]);
      const fulfilled = results.filter(
        (result): result is PromiseFulfilledResult<CompetitionSummaryView[]> => result.status === 'fulfilled',
      );
      if (fulfilled.length === 0) {
        const rejected = results.find(
          (result): result is PromiseRejectedResult => result.status === 'rejected',
        );
        throw rejected?.reason ?? new Error('Unable to load competitions');
      }
      const current = results[0].status === 'fulfilled' && Array.isArray(results[0].value)
        ? results[0].value
        : [];
      const historical = results[1].status === 'fulfilled' && Array.isArray(results[1].value)
        ? results[1].value
        : [];
      const merged = mergeCompetitions(current, historical);
      setCompetitions(merged);

      const previous = selectedCompetitionIdRef.current;
      const next = merged.some((competition) => competition.competitionId === previous)
        ? previous
        : merged[0]?.competitionId ?? '';
      if (next !== previous) {
        selectedCompetitionIdRef.current = next;
        setSelectedCompetitionId(next);
      }
    } catch (err) {
      setCompetitionsError(normalizeError(err));
    } finally {
      setCompetitionsLoading(false);
    }
  }, []);

  const loadOverview = useCallback(async (competitionId: string): Promise<void> => {
    const requestId = ++overviewRequestRef.current;
    setOverviewLoading(true);
    setOverviewError(null);
    try {
      const data = await getAdminCompetitionResults(competitionId);
      if (
        overviewRequestRef.current !== requestId
        || selectedCompetitionIdRef.current !== competitionId
      ) {
        return;
      }
      setOverview(data);
      const rounds = Array.isArray(data.rounds) ? data.rounds : [];
      const previousRound = selectedRoundIdRef.current;
      const nextRound = rounds.some((round) => round.roundId === previousRound)
        ? previousRound
        : rounds[0]?.roundId ?? '';
      if (nextRound !== previousRound) {
        selectedRoundIdRef.current = nextRound;
        selectedTeamIdRef.current = '';
        teamRequestRef.current += 1;
        setSelectedRoundId(nextRound);
        setSelectedTeamId('');
        setSelectedTeamName('');
        setTeamDetail(null);
        setTeamDetailError(null);
        setTeamDetailLoading(false);
      }
    } catch (err) {
      if (
        overviewRequestRef.current !== requestId
        || selectedCompetitionIdRef.current !== competitionId
      ) {
        return;
      }
      setOverview(null);
      setOverviewError(normalizeError(err));
    } finally {
      if (overviewRequestRef.current === requestId) {
        setOverviewLoading(false);
      }
    }
  }, []);

  const loadRoundResults = useCallback(async (competitionId: string, roundId: string): Promise<void> => {
    const requestId = ++roundRequestRef.current;
    setRoundLoading(true);
    setRoundError(null);
    try {
      const data = await getAdminRoundResults(competitionId, roundId);
      if (
        roundRequestRef.current !== requestId
        || selectedCompetitionIdRef.current !== competitionId
        || selectedRoundIdRef.current !== roundId
      ) {
        return;
      }
      setRoundResults(data);
      if (!data.questionsUnlocked && selectedTeamIdRef.current) {
        selectedTeamIdRef.current = '';
        teamRequestRef.current += 1;
        setSelectedTeamId('');
        setSelectedTeamName('');
        setTeamDetail(null);
        setTeamDetailError(null);
        setTeamDetailLoading(false);
      }
    } catch (err) {
      if (
        roundRequestRef.current !== requestId
        || selectedCompetitionIdRef.current !== competitionId
        || selectedRoundIdRef.current !== roundId
      ) {
        return;
      }
      setRoundResults(null);
      setRoundError(normalizeError(err));
    } finally {
      if (roundRequestRef.current === requestId) {
        setRoundLoading(false);
      }
    }
  }, []);

  const loadTeamDetail = useCallback(
    async (competitionId: string, roundId: string, teamId: string): Promise<void> => {
      const requestId = ++teamRequestRef.current;
      setTeamDetailLoading(true);
      setTeamDetailError(null);
      try {
        const data = await getAdminTeamRoundDetail(competitionId, roundId, teamId);
        if (
          teamRequestRef.current !== requestId
          || selectedCompetitionIdRef.current !== competitionId
          || selectedRoundIdRef.current !== roundId
          || selectedTeamIdRef.current !== teamId
        ) {
          return;
        }
        setTeamDetail(data);
        setSelectedTeamName(data.teamName);
      } catch (err) {
        if (
          teamRequestRef.current !== requestId
          || selectedCompetitionIdRef.current !== competitionId
          || selectedRoundIdRef.current !== roundId
          || selectedTeamIdRef.current !== teamId
        ) {
          return;
        }
        setTeamDetail(null);
        setTeamDetailError(normalizeError(err));
      } finally {
        if (teamRequestRef.current === requestId) {
          setTeamDetailLoading(false);
        }
      }
    },
    [],
  );

  useEffect(() => {
    void loadCompetitions();
  }, [loadCompetitions]);

  useEffect(() => {
    overviewRequestRef.current += 1;
    roundRequestRef.current += 1;
    teamRequestRef.current += 1;
    setOverview(null);
    setOverviewError(null);
    setRoundResults(null);
    setRoundError(null);
    setRoundLoading(false);
    setSelectedRoundId('');
    selectedRoundIdRef.current = '';
    setSelectedTeamId('');
    selectedTeamIdRef.current = '';
    setSelectedTeamName('');
    setTeamDetail(null);
    setTeamDetailError(null);
    setTeamDetailLoading(false);
    if (selectedCompetitionId) {
      void loadOverview(selectedCompetitionId);
    } else {
      setOverviewLoading(false);
    }
  }, [selectedCompetitionId, loadOverview]);

  useEffect(() => {
    if (
      !selectedCompetitionId
      || !selectedRoundId
      || overview?.competitionId !== selectedCompetitionId
    ) {
      return;
    }
    void loadRoundResults(selectedCompetitionId, selectedRoundId);
  }, [selectedCompetitionId, selectedRoundId, overview?.competitionId, loadRoundResults]);

  function selectCompetition(competitionId: string): void {
    if (!competitionId || competitionId === selectedCompetitionIdRef.current) return;
    selectedCompetitionIdRef.current = competitionId;
    setSelectedCompetitionId(competitionId);
  }

  function selectRound(roundId: string): void {
    if (!roundId || roundId === selectedRoundIdRef.current) return;
    selectedRoundIdRef.current = roundId;
    roundRequestRef.current += 1;
    teamRequestRef.current += 1;
    setSelectedRoundId(roundId);
    setRoundResults(null);
    setRoundError(null);
    setRoundLoading(true);
    setSelectedTeamId('');
    selectedTeamIdRef.current = '';
    setSelectedTeamName('');
    setTeamDetail(null);
    setTeamDetailError(null);
    setTeamDetailLoading(false);
  }

  function selectTeam(teamId: string, teamName: string): void {
    if (!teamId || !selectedCompetitionIdRef.current || !selectedRoundIdRef.current) return;
    // Backend enforces the lock; never even request question-wise data while
    // the round is still running/paused/ready.
    if (roundResults?.questionsUnlocked !== true) return;
    selectedTeamIdRef.current = teamId;
    setSelectedTeamId(teamId);
    setSelectedTeamName(teamName);
    setTeamDetail(null);
    setTeamDetailError(null);
    void loadTeamDetail(selectedCompetitionIdRef.current, selectedRoundIdRef.current, teamId);
  }

  async function refreshAll(): Promise<void> {
    await loadCompetitions();
    const competitionId = selectedCompetitionIdRef.current;
    if (!competitionId) return;
    await loadOverview(competitionId);
    const roundId = selectedRoundIdRef.current;
    if (!roundId) return;
    await loadRoundResults(competitionId, roundId);
    const teamId = selectedTeamIdRef.current;
    if (teamId && roundResults?.questionsUnlocked) {
      await loadTeamDetail(competitionId, roundId, teamId);
    }
  }

  const selectedCompetition = competitions.find(
    (competition) => competition.competitionId === selectedCompetitionId,
  ) ?? null;
  const selectedRoundSummary = overview?.rounds.find((round) => round.roundId === selectedRoundId) ?? null;
  const roundUnlocked = roundResults?.questionsUnlocked === true;
  const refreshBusy = competitionsLoading || overviewLoading;

  return (
    <div className="admin-res">
      <section className="admin-res__intro" aria-labelledby="admin-res-title">
        <div>
          <p className="admin-res__eyebrow">Results operations</p>
          <h1 id="admin-res-title" className="admin-res__title">Results Management</h1>
          <p className="admin-res__description">
            Review round-wise team scores, cumulative standings, qualification status and Super Over
            outcomes for current and historical competitions. Question-wise breakdowns and correct
            answers unlock only after the backend closes the round.
          </p>
        </div>
        <div className="admin-res__intro-actions">
          <Button
            type="button"
            variant="secondary"
            onClick={() => void refreshAll()}
            loading={refreshBusy}
            disabled={refreshBusy}
          >
            Refresh
          </Button>
        </div>
      </section>

      {competitionsLoading ? (
        <Card className="admin-res__panel">
          <LoadingIndicator label="Loading competitions" />
        </Card>
      ) : null}

      {!competitionsLoading && competitionsError && competitions.length === 0 ? (
        <Card className="admin-res__panel" role="alert">
          <h2 className="admin-res__panel-title">Competitions unavailable</h2>
          <p className="admin-res__muted">
            {errorMessage(competitionsError, 'Unable to load competitions.')}
          </p>
          <div className="admin-res__actions">
            <Button type="button" variant="secondary" onClick={() => void loadCompetitions()}>
              Try again
            </Button>
          </div>
        </Card>
      ) : null}

      {!competitionsLoading && !competitionsError && competitions.length === 0 ? (
        <Card className="admin-res__panel" role="status">
          <h2 className="admin-res__panel-title">No Competition Available</h2>
          <p className="admin-res__muted">
            No competition has been created yet. Create a new competition to review results.
          </p>
          <div className="admin-res__actions">
            <Link className="mv-button mv-button--primary" to="/admin/competitions">Create Competition</Link>
          </div>
        </Card>
      ) : null}

      {!competitionsLoading && competitionsError && competitions.length > 0 ? (
        <div className="admin-res__alert admin-res__alert--error" role="alert">
          <p className="admin-res__alert-title">Competition list could not be refreshed</p>
          <p className="admin-res__alert-text">{errorMessage(competitionsError, 'Unable to load competitions.')}</p>
        </div>
      ) : null}

      {competitions.length > 0 ? (
        <Card className="admin-res__panel">
          <div className="admin-res__panel-head">
            <div>
              <p className="admin-res__label">Competition selector</p>
              <h2 className="admin-res__panel-title">Choose a competition</h2>
            </div>
            <p className="admin-res__muted">Current and historical competitions are available here.</p>
          </div>
          <div className="admin-res__field">
            <label className="admin-res__field-label" htmlFor="admin-res-competition">Competition</label>
            <select
              id="admin-res-competition"
              className="admin-res__select"
              value={selectedCompetitionId}
              onChange={(event) => selectCompetition(event.target.value)}
            >
              {competitions.map((competition) => (
                <option key={competition.competitionId} value={competition.competitionId}>
                  {`${competition.name || 'Unnamed competition'} — ${competition.status}${competition.historical ? ' (Historical)' : ''}`}
                </option>
              ))}
            </select>
            {selectedCompetition ? (
              <p className="admin-res__muted">
                {selectedCompetition.historical
                  ? 'Historical competition: results are read-only and preserved.'
                  : 'Current competition: results are calculated and finalized automatically by the backend.'}
              </p>
            ) : null}
          </div>
        </Card>
      ) : null}

      {selectedCompetitionId && overviewLoading ? (
        <Card className="admin-res__panel">
          <LoadingIndicator label="Loading competition results" />
        </Card>
      ) : null}

      {selectedCompetitionId && !overviewLoading && overviewError ? (
        <Card className="admin-res__panel" role="alert">
          <h2 className="admin-res__panel-title">Competition results unavailable</h2>
          <p className="admin-res__muted">
            {errorMessage(overviewError, 'Unable to load competition results.')}
          </p>
          <div className="admin-res__actions">
            <Button
              type="button"
              variant="secondary"
              onClick={() => void loadOverview(selectedCompetitionId)}
            >
              Try again
            </Button>
          </div>
        </Card>
      ) : null}

      {selectedCompetitionId && !overviewLoading && !overviewError && overview ? (
        <>
          <Card className="admin-res__panel" aria-labelledby="admin-res-overview-title">
            <div className="admin-res__panel-head">
              <div>
                <p className="admin-res__label">Competition overview</p>
                <h2 id="admin-res-overview-title" className="admin-res__panel-title">
                  {overview.competitionName || 'Unnamed competition'}
                </h2>
              </div>
              <Button
                type="button"
                variant="ghost"
                onClick={() => void loadOverview(selectedCompetitionId)}
                disabled={overviewLoading}
              >
                Refresh overview
              </Button>
            </div>
            <dl className="admin-res__facts">
              <div><dt>Competition status</dt><dd>{overview.status}</dd></div>
              <div><dt>Global pause</dt><dd>{overview.globalPaused ? 'Paused' : 'Not paused'}</dd></div>
              <div><dt>Rounds</dt><dd>{overview.rounds.length}</dd></div>
              <div><dt>Teams in standings</dt><dd>{overview.standings.length}</dd></div>
            </dl>
          </Card>

          <Card className="admin-res__panel" aria-labelledby="admin-res-rounds-title">
            <div className="admin-res__panel-head">
              <div>
                <p className="admin-res__label">Round-wise results</p>
                <h2 id="admin-res-rounds-title" className="admin-res__panel-title">
                  Round team scores and breakdown
                </h2>
              </div>
              {selectedRoundId ? (
                <Button
                  type="button"
                  variant="ghost"
                  onClick={() => {
                    if (selectedCompetitionIdRef.current && selectedRoundIdRef.current) {
                      void loadRoundResults(selectedCompetitionIdRef.current, selectedRoundIdRef.current);
                    }
                  }}
                  disabled={roundLoading}
                >
                  Refresh round results
                </Button>
              ) : null}
            </div>

            {overview.rounds.length === 0 ? (
              <p className="admin-res__muted">No rounds have been scheduled for this competition.</p>
            ) : (
              <>
                <div className="admin-res__field">
                  <label className="admin-res__field-label" htmlFor="admin-res-round">Round</label>
                  <select
                    id="admin-res-round"
                    className="admin-res__select"
                    value={selectedRoundId}
                    onChange={(event) => selectRound(event.target.value)}
                  >
                    {overview.rounds.map((round) => (
                      <option key={round.roundId} value={round.roundId}>
                        {`Round ${round.roundNumber}: ${round.roundName || 'Unnamed round'} — ${round.status}`}
                      </option>
                    ))}
                  </select>
                </div>

                {selectedRoundSummary ? (
                  <div className="admin-res__round-summary">
                    <div>
                      <p className="admin-res__label">Selected round</p>
                      <h3 className="admin-res__subheading">
                        {selectedRoundSummary.roundName || `Round ${selectedRoundSummary.roundNumber}`}
                      </h3>
                    </div>
                    <div className="admin-res__round-meta">
                      <span className={roundStatusClass(selectedRoundSummary.status)}>
                        {selectedRoundSummary.status}
                      </span>
                      <span className="admin-res__muted">{resultsStage(selectedRoundSummary.status)}</span>
                    </div>
                    <dl className="admin-res__facts admin-res__facts--wide">
                      <div><dt>Closed at</dt><dd className="admin-res__mono">{formatTimestamp(selectedRoundSummary.closedAt)}</dd></div>
                      <div><dt>Results verified at</dt><dd className="admin-res__mono">{formatTimestamp(selectedRoundSummary.resultsVerifiedAt)}</dd></div>
                      <div><dt>Results published at</dt><dd className="admin-res__mono">{formatTimestamp(selectedRoundSummary.resultsPublishedAt)}</dd></div>
                    </dl>
                  </div>
                ) : null}

                {roundLoading ? <LoadingIndicator label="Loading round results" /> : null}

                {!roundLoading && roundError ? (
                  <div className="admin-res__alert admin-res__alert--error" role="alert">
                    <p className="admin-res__alert-title">Round results unavailable</p>
                    <p className="admin-res__alert-text">
                      {errorMessage(roundError, 'Unable to load round results.')}
                    </p>
                    <div className="admin-res__actions">
                      <Button
                        type="button"
                        variant="secondary"
                        onClick={() => {
                          if (selectedCompetitionIdRef.current && selectedRoundIdRef.current) {
                            void loadRoundResults(selectedCompetitionIdRef.current, selectedRoundIdRef.current);
                          }
                        }}
                      >
                        Try again
                      </Button>
                    </div>
                  </div>
                ) : null}

                {!roundLoading && !roundError && roundResults ? (
                  <div className="admin-res__detail">
                    {roundResults.questionsUnlocked ? (
                      <p className="admin-res__muted">
                        This round is closed. Select a team name below to view its question-wise breakdown.
                      </p>
                    ) : (
                      <div className="admin-res__alert admin-res__alert--info" role="status">
                        <p className="admin-res__alert-title">Question-wise breakdown locked</p>
                        <p className="admin-res__alert-text">
                          Question-wise breakdown and correct answers are unavailable until the round is
                          closed. The backend rejects these requests with HTTP 409 before that point.
                        </p>
                      </div>
                    )}

                    {roundResults.teams.length === 0 ? (
                      <p className="admin-res__muted">No team scores are available for this round.</p>
                    ) : (
                      <div className="admin-res__table-wrap">
                        <table className="admin-res__table" aria-label="Round team results">
                          <thead>
                            <tr>
                              <th scope="col">Round rank</th>
                              <th scope="col">Team</th>
                              <th scope="col">Round points</th>
                              <th scope="col">Correct</th>
                              <th scope="col">Submitted</th>
                              <th scope="col">Cumulative points</th>
                              <th scope="col">Overall rank</th>
                              <th scope="col">Qualification</th>
                            </tr>
                          </thead>
                          <tbody>
                            {roundResults.teams.map((team, index) => {
                              const teamId = team.teamId;
                              const teamName = team.teamName ?? '—';
                              const isSelected = teamId !== null && teamId === selectedTeamId;
                              return (
                                <tr
                                  key={teamId ?? `no-team-${index}`}
                                  className={isSelected ? 'admin-res__row admin-res__row--selected' : 'admin-res__row'}
                                >
                                  <td>{team.roundRank}</td>
                                  <td>
                                    {teamId ? (
                                      <button
                                        type="button"
                                        className={isSelected
                                          ? 'admin-res__team-button admin-res__team-button--selected'
                                          : 'admin-res__team-button'}
                                        onClick={() => selectTeam(teamId, teamName)}
                                        disabled={!roundResults.questionsUnlocked}
                                        title={roundResults.questionsUnlocked
                                          ? `View ${teamName} question breakdown`
                                          : 'Question-wise breakdown unlocks after the round is closed'}
                                      >
                                        {teamName}
                                      </button>
                                    ) : teamName}
                                  </td>
                                  <td>{team.roundPoints}</td>
                                  <td>{team.correctAnswers}</td>
                                  <td>{team.submittedAnswers}</td>
                                  <td>{team.cumulativePoints ?? '—'}</td>
                                  <td>{team.overallRank ?? '—'}</td>
                                  <td>
                                    <span className={qualificationClass(team.qualificationStatus)}>
                                      {team.qualificationStatus}
                                    </span>
                                    {team.qualificationThreshold != null ? (
                                      <span className="admin-res__threshold">
                                        {`Threshold: ${team.qualificationThreshold}`}
                                      </span>
                                    ) : null}
                                  </td>
                                </tr>
                              );
                            })}
                          </tbody>
                        </table>
                      </div>
                    )}

                    <div className="admin-res__breakdown" aria-labelledby="admin-res-breakdown-title">
                      <div className="admin-res__panel-head">
                        <div>
                          <p className="admin-res__label">Team breakdown</p>
                          <h3 id="admin-res-breakdown-title" className="admin-res__subheading">
                            {selectedTeamName
                              ? `${selectedTeamName} — question-wise breakdown`
                              : 'Question-wise breakdown'}
                          </h3>
                        </div>
                        {selectedTeamId && roundUnlocked ? (
                          <Button
                            type="button"
                            variant="ghost"
                            onClick={() => {
                              if (
                                selectedCompetitionIdRef.current
                                && selectedRoundIdRef.current
                                && selectedTeamIdRef.current
                              ) {
                                void loadTeamDetail(
                                  selectedCompetitionIdRef.current,
                                  selectedRoundIdRef.current,
                                  selectedTeamIdRef.current,
                                );
                              }
                            }}
                            disabled={teamDetailLoading}
                          >
                            Refresh breakdown
                          </Button>
                        ) : null}
                      </div>

                      {!roundUnlocked ? (
                        <p className="admin-res__muted">
                          Question-wise breakdown is locked for this round.
                        </p>
                      ) : !selectedTeamId ? (
                        <p className="admin-res__muted">
                          Select a team to view all questions, selected and correct options, status,
                          points earned and submission times.
                        </p>
                      ) : null}

                      {teamDetailLoading ? <LoadingIndicator label="Loading team breakdown" /> : null}

                      {!teamDetailLoading && teamDetailError ? (
                        <div className="admin-res__alert admin-res__alert--error" role="alert">
                          <p className="admin-res__alert-title">Team breakdown unavailable</p>
                          <p className="admin-res__alert-text">
                            {errorMessage(teamDetailError, 'Unable to load team breakdown.')}
                          </p>
                          <div className="admin-res__actions">
                            <Button
                              type="button"
                              variant="secondary"
                              onClick={() => {
                                if (
                                  selectedCompetitionIdRef.current
                                  && selectedRoundIdRef.current
                                  && selectedTeamIdRef.current
                                ) {
                                  void loadTeamDetail(
                                    selectedCompetitionIdRef.current,
                                    selectedRoundIdRef.current,
                                    selectedTeamIdRef.current,
                                  );
                                }
                              }}
                            >
                              Try again
                            </Button>
                          </div>
                        </div>
                      ) : null}

                      {!teamDetailLoading && !teamDetailError && teamDetail && selectedTeamId ? (
                        <div className="admin-res__detail">
                          <dl className="admin-res__facts admin-res__facts--wide">
                            <div><dt>Team</dt><dd>{teamDetail.teamName}</dd></div>
                            <div><dt>Round</dt><dd>{`${teamDetail.roundName || `Round ${teamDetail.roundNumber}`} (${teamDetail.roundNumber})`}</dd></div>
                            <div><dt>Round status</dt><dd>{teamDetail.roundStatus}</dd></div>
                            <div><dt>Round points</dt><dd>{teamDetail.roundPoints}</dd></div>
                            <div><dt>Correct answers</dt><dd>{teamDetail.correctAnswers}</dd></div>
                            <div><dt>Submitted answers</dt><dd>{teamDetail.submittedAnswers}</dd></div>
                            <div><dt>Round rank</dt><dd>{teamDetail.roundRank ?? '—'}</dd></div>
                          </dl>

                          <div className="admin-res__table-wrap">
                            <table
                              className="admin-res__table admin-res__table--questions"
                              aria-label={`${teamDetail.teamName} question breakdown`}
                            >
                              <thead>
                                <tr>
                                  <th scope="col">#</th>
                                  <th scope="col">Question</th>
                                  <th scope="col">Difficulty</th>
                                  <th scope="col">Selected option</th>
                                  <th scope="col">Correct option</th>
                                  <th scope="col">Status</th>
                                  <th scope="col">Points earned</th>
                                  <th scope="col">Submitted at</th>
                                </tr>
                              </thead>
                              <tbody>
                                {teamDetail.questions.map((question, index) => (
                                  <tr key={question.questionId} className="admin-res__row">
                                    <td>{index + 1}</td>
                                    <td className="admin-res__question-text">
                                      <span>{question.questionText || '—'}</span>
                                      <span className="admin-res__muted">
                                        {`Points: ${question.points}`}
                                      </span>
                                    </td>
                                    <td>{question.difficulty ?? '—'}</td>
                                    <td>{formatOption(question.selectedOption)}</td>
                                    <td>{formatOption(question.correctOption)}</td>
                                    <td>
                                      <span className={question.status === 'CORRECT'
                                        ? 'admin-res__badge admin-res__status--correct'
                                        : question.status === 'INCORRECT'
                                          ? 'admin-res__badge admin-res__status--incorrect'
                                          : 'admin-res__badge'}>
                                        {question.status}
                                      </span>
                                    </td>
                                    <td>{question.pointsEarned}</td>
                                    <td className="admin-res__mono">{formatTimestamp(question.submittedAt)}</td>
                                  </tr>
                                ))}
                              </tbody>
                            </table>
                          </div>
                          {teamDetail.questions.length === 0 ? (
                            <p className="admin-res__muted">No questions are assigned to this round.</p>
                          ) : null}
                        </div>
                      ) : null}
                    </div>
                  </div>
                ) : null}
              </>
            )}
          </Card>

          <Card className="admin-res__panel" aria-labelledby="admin-res-standings-title">
            <div className="admin-res__panel-head">
              <div>
                <p className="admin-res__label">Cumulative scores</p>
                <h2 id="admin-res-standings-title" className="admin-res__panel-title">
                  Overall standings and qualification
                </h2>
              </div>
            </div>
            <p className="admin-res__muted">
              Cumulative points, overall ranks and qualification status come from the existing admin
              leaderboard rules. Super Over points are never included in these totals.
            </p>
            {overview.standings.length === 0 ? (
              <p className="admin-res__muted">No cumulative standings are available for this competition yet.</p>
            ) : (
              <div className="admin-res__table-wrap">
                <table className="admin-res__table" aria-label="Cumulative standings">
                  <thead>
                    <tr>
                      <th scope="col">Overall rank</th>
                      <th scope="col">Team</th>
                      <th scope="col">Cumulative points</th>
                      <th scope="col">Qualification</th>
                      <th scope="col">Threshold</th>
                    </tr>
                  </thead>
                  <tbody>
                    {overview.standings.map((standing) => (
                      <tr key={standing.teamId} className="admin-res__row">
                        <td>{standing.overallRank}</td>
                        <td>{standing.teamName}</td>
                        <td>{standing.cumulativePoints}</td>
                        <td>
                          <span className={qualificationClass(standing.qualificationStatus)}>
                            {standing.qualificationStatus}
                          </span>
                        </td>
                        <td>{standing.qualificationThreshold ?? '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Card>

          <Card className="admin-res__panel" aria-labelledby="admin-res-super-over-title">
            <div className="admin-res__panel-head">
              <div>
                <p className="admin-res__label">Separate tie-breaker</p>
                <h2 id="admin-res-super-over-title" className="admin-res__panel-title">
                  Super Over results
                </h2>
              </div>
            </div>
            <p className="admin-res__muted">
              Super Over results are shown separately and are never mixed into round scores or
              cumulative standings.
            </p>
            {overview.superOver.length === 0 ? (
              <p className="admin-res__muted">No Super Over has been recorded for this competition.</p>
            ) : (
              <div className="admin-res__table-wrap">
                <table className="admin-res__table" aria-label="Super Over results">
                  <thead>
                    <tr>
                      <th scope="col">Tie-break</th>
                      <th scope="col">Status</th>
                      <th scope="col">Winner</th>
                      <th scope="col">Participants</th>
                      <th scope="col">Questions</th>
                      <th scope="col">Closed at</th>
                      <th scope="col">Resolution note</th>
                    </tr>
                  </thead>
                  <tbody>
                    {overview.superOver.map((tieBreak) => (
                      <tr key={tieBreak.tieBreakId} className="admin-res__row">
                        <td className="admin-res__mono">{tieBreak.tieBreakId}</td>
                        <td>{tieBreak.status ?? '—'}</td>
                        <td>{tieBreak.winnerTeamName ?? '—'}</td>
                        <td>{tieBreak.participantCount}</td>
                        <td>{tieBreak.questionCount}</td>
                        <td className="admin-res__mono">{formatTimestamp(tieBreak.closedAt)}</td>
                        <td>{tieBreak.resolutionNote ?? '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Card>
        </>
      ) : null}
    </div>
  );
}
