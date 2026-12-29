import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react';
import { getAuditLogs } from '../../api/auditLogApi';
import { normalizeError, type ApiRequestError } from '../../api/httpClient';
import { computePollingDelayMs } from '../../utils/pollingBackoff';
import { getAdminMonitoring } from '../../api/monitoringApi';
import {
  createAdminQuestion,
  getPreparedSuperOverQuestions,
  listAdminQuestions,
  markAdminQuestionPublishedBackToReady,
  markAdminQuestionReady,
  publishSuperOverQuestions,
} from '../../api/questionApi';
import {
  createSuperOver,
  getAdminSuperOver,
  getSuperOverEligibility,
  pauseSuperOver,
  recoverSuperOverPauseCause,
  resolveSuperOver,
  resumeSuperOver,
  startSuperOverQuestion,
} from '../../api/superOverApi';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { QuestionImage } from '../../components/common/QuestionImage';
import { QuestionText } from '../../components/common/QuestionText';
import { SuperOverQuestionForm } from '../../components/admin/SuperOverQuestionForm';
import { SuperOverQuestionImportPanel } from '../../components/admin/SuperOverQuestionImportPanel';
import { useAuth } from '../../hooks/useAuth';
import type {
  AdminQuestionView,
  AuditLogDto,
  QuestionInput,
  SuperOverAdminView,
  SuperOverEligibilityView,
  SuperOverIneligibleTeamView,
  SuperOverPreparedQuestionView,
  SuperOverQuestionSlotView,
  TieBreakStatus,
} from '../../types/api';
import type { AdminIdentity } from '../../types/auth';
import './adminSuperOver.css';

const MONITOR_REFRESH_MS = 5_000;
const MAX_SUPER_OVER_QUESTIONS = 2;
const MIN_PARTICIPANTS = 2;
const SUPER_OVER_RESOLVED_AUDIT = 'SUPER_OVER_RESOLVED';
const TIE_BREAK_ENTITY = 'TIE_BREAK';

const STATUS_LABELS: Record<TieBreakStatus, string> = {
  READY: 'READY · awaiting start',
  ACTIVE: 'ACTIVE · timer running',
  PAUSED: 'PAUSED - Super Over paused',
  COMPLETED: 'COMPLETED',
  UNRESOLVED: 'UNRESOLVED · admin resolution required',
};

function apiErrorMessage(error: ApiRequestError, context: string): string {
  if (error.kind === 'network') return 'Unable to connect to competition services. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) {
    return 'You are not permitted to manage Super Over. An authorized ACTIVE Admin is required.';
  }
  if (error.status === 404) return error.message || `${context} not found.`;
  if (error.status === 400) return error.message || `${context} request was invalid. Check the form and retry.`;
  if (error.status === 409) return error.message || `${context} conflicts with the current state. Refresh and retry.`;
  if (error.status === 503) return 'Competition services are temporarily unavailable. Please retry.';
  return error.message || `${context} failed. Please retry.`;
}

function parseDurationSeconds(value: string): number | null {
  const trimmed = value.trim();
  if (trimmed === '') return null;
  const parsed = Number(trimmed);
  if (!Number.isInteger(parsed) || parsed <= 0) return null;
  return parsed;
}

function formatTimestamp(value: string | null): string {
  if (value === null || value === '') return '—';
  return value;
}

function StatusPill({ status }: { status: TieBreakStatus }) {
  return (
    <span className={`admin-so-pill admin-so-pill--${status.toLowerCase()}`}>
      {STATUS_LABELS[status] ?? status}
    </span>
  );
}

function ErrorNotice({
  error,
  context,
  retry,
}: {
  error: ApiRequestError;
  context: string;
  retry?: () => void;
}) {
  const isNotFound = error.status === 404;
  const isForbidden = error.status === 403;
  const title = isNotFound ? `${context} not found` : isForbidden ? `${context} forbidden` : `${context} unavailable`;
  return (
    <div className="admin-so-error" role="alert">
      <strong>{title}</strong>
      <p>{apiErrorMessage(error, context)}</p>
      {retry && (
        <Button type="button" variant="secondary" onClick={retry}>
          Try again
        </Button>
      )}
    </div>
  );
}

function findTeamName(participants: { teamId: string; teamName: string }[], teamId: string | null): string | null {
  if (teamId === null) return null;
  return participants.find((participant) => participant.teamId === teamId)?.teamName ?? null;
}

function QuestionSlots({ questions }: { questions: SuperOverQuestionSlotView[] }) {
  if (questions.length === 0) {
    return <p className="admin-so-empty">No question slots are attached to this Super Over.</p>;
  }
  return (
    <div className="admin-so-table-wrap">
      <table className="admin-so-table" aria-label="Super Over question slots">
        <thead>
          <tr>
            <th scope="col">Question no.</th>
            <th scope="col">Question ID</th>
            <th scope="col">Slot ID</th>
            <th scope="col">Duration (seconds)</th>
            <th scope="col">Started at</th>
            <th scope="col">Deadline</th>
            <th scope="col">Closed at</th>
          </tr>
        </thead>
        <tbody>
          {questions.map((slot) => (
            <tr key={slot.tieBreakQuestionId}>
              <td data-label="Question no.">{slot.questionNumber}</td>
              <td data-label="Question ID" className="admin-so-mono">{slot.questionId}</td>
              <td data-label="Slot ID" className="admin-so-mono">{slot.tieBreakQuestionId}</td>
              <td data-label="Duration (seconds)" className="admin-so-num">{slot.durationSeconds}</td>
              <td data-label="Started at" className="admin-so-mono">{formatTimestamp(slot.startedAt)}</td>
              <td data-label="Deadline" className="admin-so-mono">{formatTimestamp(slot.deadlineAt)}</td>
              <td data-label="Closed at" className="admin-so-mono">{formatTimestamp(slot.closedAt)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function AdminSuperOverPage() {
  const auth = useAuth();
  const isAdminSession = auth.status === 'authenticated' && auth.user?.role === 'ADMIN';

  // Step 1 — competition selection.
  const [competitionId, setCompetitionId] = useState('');
  const [competitionValidationError, setCompetitionValidationError] = useState('');
  const [discoveredCompetitions, setDiscoveredCompetitions] = useState<{ id: string; name: string }[]>([]);

  // Step 2/3 — admin-only eligibility preview + manual team selection.
  const [eligibility, setEligibility] = useState<SuperOverEligibilityView | null>(null);
  const [eligibilityLoading, setEligibilityLoading] = useState(false);
  const [eligibilityError, setEligibilityError] = useState<ApiRequestError | null>(null);
  const [selectedTeamIds, setSelectedTeamIds] = useState<string[]>([]);
  const [teamSelectionError, setTeamSelectionError] = useState('');

  // Step 3 — prepare questions (create individually or import CSV, then mark READY).
  const [formMode, setFormMode] = useState<'closed' | 'creating'>('closed');
  const [formSubmitting, setFormSubmitting] = useState(false);
  const [formServerError, setFormServerError] = useState<string | null>(null);
  const [draftSuperOverQuestions, setDraftSuperOverQuestions] = useState<AdminQuestionView[]>([]);
  const [draftsLoading, setDraftsLoading] = useState(false);
  const [draftsError, setDraftsError] = useState<ApiRequestError | null>(null);

  // Step 4/5 — prepared questions + publish one or two.
  const [preparedQuestions, setPreparedQuestions] = useState<SuperOverPreparedQuestionView[] | null>(null);
  const [questionsLoading, setQuestionsLoading] = useState(false);
  const [questionsError, setQuestionsError] = useState<ApiRequestError | null>(null);
  const [selectedQuestionIds, setSelectedQuestionIds] = useState<string[]>([]);
  const [questionSelectionError, setQuestionSelectionError] = useState('');
  const [publishing, setPublishing] = useState(false);
  const [publishError, setPublishError] = useState<ApiRequestError | null>(null);
  const [publishValidationError, setPublishValidationError] = useState('');
  const [publishSuccessMessage, setPublishSuccessMessage] = useState('');

  // Step 6/7 — duration + create + shared timer.
  const [durationSeconds, setDurationSeconds] = useState('');
  const [durationError, setDurationError] = useState('');
  const [creating, setCreating] = useState(false);
  const [createError, setCreateError] = useState<ApiRequestError | null>(null);
  const [createValidationErrors, setCreateValidationErrors] = useState<string[]>([]);
  const [createSuccessMessage, setCreateSuccessMessage] = useState('');

  // Step 8/9 — created Super Over monitoring.
  const [superOver, setSuperOver] = useState<SuperOverAdminView | null>(null);
  const [monitorError, setMonitorError] = useState<ApiRequestError | null>(null);
  const [monitorRefreshing, setMonitorRefreshing] = useState(false);
  const [starting, setStarting] = useState(false);
  const [startError, setStartError] = useState<ApiRequestError | null>(null);
  const [startValidationError, setStartValidationError] = useState('');
  const [startSuccessMessage, setStartSuccessMessage] = useState('');
  const [pausing, setPausing] = useState(false);
  const [pauseError, setPauseError] = useState<ApiRequestError | null>(null);
  const [pauseSuccessMessage, setPauseSuccessMessage] = useState('');
  const [resuming, setResuming] = useState(false);
  const [resumeError, setResumeError] = useState<ApiRequestError | null>(null);
  const [resumeSuccessMessage, setResumeSuccessMessage] = useState('');
  const [recoveryPauseCause, setRecoveryPauseCause] = useState<'' | 'INDEPENDENT' | 'GLOBAL'>('');
  const [recoveringPauseCause, setRecoveringPauseCause] = useState(false);
  const [recoveryValidationError, setRecoveryValidationError] = useState('');
  const [recoveryError, setRecoveryError] = useState<ApiRequestError | null>(null);
  const [recoverySuccessMessage, setRecoverySuccessMessage] = useState('');

  // Step 10 - UNRESOLVED resolution.
  const [winnerTeamId, setWinnerTeamId] = useState('');
  const [resolutionNote, setResolutionNote] = useState('');
  const [resolutionErrors, setResolutionErrors] = useState<{ winnerTeamId?: string; resolutionNote?: string }>({});
  const [resolveValidationError, setResolveValidationError] = useState('');
  const [resolveSubmitError, setResolveSubmitError] = useState<ApiRequestError | null>(null);
  const [resolving, setResolving] = useState(false);
  const [resolveSuccessMessage, setResolveSuccessMessage] = useState('');
  const [resolutionAudit, setResolutionAudit] = useState<AuditLogDto | null>(null);
  const [resolutionAuditError, setResolutionAuditError] = useState<ApiRequestError | null>(null);

  const eligibleTeams = useMemo(() => eligibility?.eligibleTeams ?? [], [eligibility]);
  const eligibleTeamIds = useMemo(() => new Set(eligibleTeams.map((team) => team.teamId)), [eligibleTeams]);
  const ineligibleTeams = useMemo(() => eligibility?.ineligibleTeams ?? [], [eligibility]);
  const preparedQuestionIds = useMemo(
    () => new Set((preparedQuestions ?? []).map((question) => question.id)),
    [preparedQuestions],
  );
  const participants = superOver?.participants ?? [];
  const participatingTeamIds = useMemo(() => participants.map((participant) => participant.teamId), [participants]);
  const questions = superOver?.questions ?? [];
  const superOverStatus = superOver?.status ?? null;
  const sharedTimerStarted = superOverStatus === 'ACTIVE' || superOverStatus === 'PAUSED'
    || superOverStatus === 'COMPLETED' || superOverStatus === 'UNRESOLVED';

  const loadEligibility = useCallback(async (id: string): Promise<void> => {
    const trimmedId = id.trim();
    if (trimmedId === '') return;
    setEligibilityLoading(true);
    setEligibilityError(null);
    setTeamSelectionError('');
    try {
      const view = await getSuperOverEligibility(trimmedId);
      setEligibility(view);
      const returnedEligibleIds = new Set((view.eligibleTeams ?? []).map((team) => team.teamId));
      setSelectedTeamIds((current) => current.filter((teamId) => returnedEligibleIds.has(teamId)));
    } catch (error) {
      setEligibilityError(normalizeError(error));
    } finally {
      setEligibilityLoading(false);
    }
  }, []);

  const loadPreparedQuestions = useCallback(async (): Promise<void> => {
    setQuestionsLoading(true);
    setQuestionsError(null);
    try {
      const list = await getPreparedSuperOverQuestions();
      const items = list ?? [];
      setPreparedQuestions(items);
      const availableIds = new Set(items.map((question) => question.id));
      setSelectedQuestionIds((current) => current.filter((id) => availableIds.has(id)));
    } catch (error) {
      setQuestionsError(normalizeError(error));
    } finally {
      setQuestionsLoading(false);
    }
  }, []);

  // Discover the configured competition (read-only); manual entry always remains possible.
  useEffect(() => {
    if (!isAdminSession) return undefined;
    let active = true;
    void (async () => {
      try {
        const monitoring = await getAdminMonitoring();
        if (!active || !monitoring) return;
        if (monitoring.competitionId) {
          const cid = monitoring.competitionId;
          setDiscoveredCompetitions([
            { id: cid, name: monitoring.competitionName || cid },
          ]);
          setCompetitionId((current) => (current.trim() === '' ? cid : current));
        }
      } catch {
        // Discovery is optional; the Admin can enter the competition ID manually.
      }
    })();
    return () => { active = false; };
  }, [isAdminSession]);

  useEffect(() => {
    if (!isAdminSession) return;
    void loadPreparedQuestions();
  }, [isAdminSession, loadPreparedQuestions]);

  const refreshSuperOver = useCallback(async (tieBreakId: string): Promise<void> => {
    try {
      const view = await getAdminSuperOver(tieBreakId);
      setSuperOver(view);
      setMonitorError(null);
    } catch (error) {
      setMonitorError(normalizeError(error));
    }
  }, []);

  const tieBreakId = superOver?.tieBreakId ?? null;
  useEffect(() => {
    if (tieBreakId === null) return undefined;
    let active = true;
    let timeoutId: number | undefined;
    let consecutiveFailures = 0;

    const poll = async () => {
      try {
        const view = await getAdminSuperOver(tieBreakId);
        if (!active) return;
        setSuperOver(view);
        setMonitorError(null);
        consecutiveFailures = 0;
      } catch (error) {
        if (!active) return;
        setMonitorError(normalizeError(error));
        consecutiveFailures += 1;
      } finally {
        if (active) {
          timeoutId = window.setTimeout(
            () => { void poll(); },
            computePollingDelayMs(MONITOR_REFRESH_MS, consecutiveFailures),
          );
        }
      }
    };

    timeoutId = window.setTimeout(
      () => { void poll(); },
      computePollingDelayMs(MONITOR_REFRESH_MS, consecutiveFailures),
    );
    return () => {
      active = false;
      if (timeoutId !== undefined) window.clearTimeout(timeoutId);
    };
  }, [tieBreakId]);

  function handleCompetitionChange(value: string) {
    setCompetitionId(value);
    setCompetitionValidationError('');
    setEligibilityError(null);
    setEligibility(null); // eligibility preview is per-competition; require re-check
    setSelectedTeamIds([]); // only backend-returned eligible teams for this competition
    setTeamSelectionError('');
  }

  async function handleCheckEligibility(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const id = competitionId.trim();
    if (id === '') {
      setCompetitionValidationError('Select a competition. Enter or choose a competition ID.');
      return;
    }
    setCompetitionValidationError('');
    await loadEligibility(id);
  }

  function handleToggleTeam(teamId: string) {
    // Only backend-reported eligible teams can ever be selected.
    if (!eligibleTeamIds.has(teamId)) return;
    setSelectedTeamIds((current) =>
      current.includes(teamId) ? current.filter((id) => id !== teamId) : [...current, teamId]);
    setTeamSelectionError('');
    setCreateValidationErrors([]);
    setCreateError(null);
  }

  function handleToggleQuestion(questionId: string) {
    // Only backend-reported prepared questions can be selected; at most two distinct IDs.
    if (!preparedQuestionIds.has(questionId)) return;
    const currentlyChecked = selectedQuestionIds.includes(questionId);
    if (currentlyChecked) {
      setSelectedQuestionIds(selectedQuestionIds.filter((id) => id !== questionId));
    } else {
      if (selectedQuestionIds.length >= MAX_SUPER_OVER_QUESTIONS) {
        setQuestionSelectionError('Select one or two prepared Super Over questions; no more than two.');
        return;
      }
      setSelectedQuestionIds([...selectedQuestionIds, questionId]);
    }
    setQuestionSelectionError('');
    setPublishError(null);
    setPublishValidationError('');
    setPublishSuccessMessage('');
  }

  async function handlePublishQuestions(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (publishing) return;
    setPublishError(null);
    setPublishSuccessMessage('');
    setPublishValidationError('');

    const count = selectedQuestionIds.length;
    if (count < 1 || count > MAX_SUPER_OVER_QUESTIONS) {
      setPublishValidationError('Select one or two prepared Super Over questions to publish.');
      return;
    }
    if (new Set(selectedQuestionIds).size !== count) {
      setPublishValidationError('Selected questions must be distinct.');
      return;
    }
    if (!selectedQuestionIds.every((id) => preparedQuestionIds.has(id))) {
      setPublishValidationError('Only prepared Super Over questions can be published.');
      return;
    }

    setPublishing(true);
    try {
      // Published response contains admin projections; nothing correctness-related is rendered.
      await publishSuperOverQuestions([...selectedQuestionIds]);
      setPublishSuccessMessage(
        count === 1
          ? 'One Super Over question was published.'
          : `${count} Super Over questions were published. They will run simultaneously under one shared timer.`,
      );
      setSelectedQuestionIds([]);
      await loadPreparedQuestions(); // refresh; just-published questions leave the prepared list
    } catch (error) {
      setPublishError(normalizeError(error)); // keep form state; backend remains authoritative
    } finally {
      setPublishing(false);
    }
  }

  const loadDraftSuperOverQuestions = useCallback(async (): Promise<void> => {
    setDraftsLoading(true);
    setDraftsError(null);
    try {
      const drafts = (await listAdminQuestions('SUPER_OVER')) ?? [];
      setDraftSuperOverQuestions(
        drafts.filter((q) => q.status === 'DRAFT').sort((a, b) => {
          const ac = new Date(a.createdAt ?? 0).getTime();
          const bc = new Date(b.createdAt ?? 0).getTime();
          return bc - ac;
        }),
      );
    } catch (err) {
      setDraftsError(normalizeError(err));
      setDraftSuperOverQuestions([]);
    } finally {
      setDraftsLoading(false);
    }
  }, []);

  useEffect(() => {
    if (!isAdminSession) return;
    void loadPreparedQuestions();
    void loadDraftSuperOverQuestions();
  }, [isAdminSession, loadPreparedQuestions, loadDraftSuperOverQuestions]);

  async function handleSuperOverQuestionCreated(input: QuestionInput) {
    if (formSubmitting) return;
    setFormSubmitting(true);
    setFormServerError(null);
    try {
      await createAdminQuestion(input);
      setFormMode('closed');
      setFormServerError(null);
      await loadDraftSuperOverQuestions();
    } catch (err) {
      setFormServerError(normalizeError(err).message);
    } finally {
      setFormSubmitting(false);
    }
  }

  async function handleMarkDraftReady(questionId: string) {
    if (draftsLoading) return;
    setDraftsError(null);
    try {
      await markAdminQuestionReady(questionId);
      await loadDraftSuperOverQuestions();
      await loadPreparedQuestions();
    } catch (err) {
      setDraftsError(normalizeError(err));
    }
  }

  async function handleMarkPublishedBackToReady(questionId: string) {
    if (questionsLoading || publishing) return;
    setQuestionsError(null);
    try {
      await markAdminQuestionPublishedBackToReady(questionId);
      await loadPreparedQuestions();
    } catch (err) {
      setQuestionsError(normalizeError(err));
    }
  }

  async function handleCreateSuperOver(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (creating) return;

    const id = competitionId.trim();
    const errors: string[] = [];

    if (id === '') errors.push('Select a competition.');
    if (selectedTeamIds.length < MIN_PARTICIPANTS) {
      errors.push(`Select at least two eligible teams.`);
      setTeamSelectionError('Select at least two eligible teams.');
    } else if (new Set(selectedTeamIds).size !== selectedTeamIds.length) {
      errors.push('Selected teams must be distinct.');
      setTeamSelectionError('Selected teams must be distinct.');
    } else if (!selectedTeamIds.every((teamId) => eligibleTeamIds.has(teamId))) {
      errors.push('Only eligible teams can be selected.');
      setTeamSelectionError('Only eligible teams can be selected.');
    }

    const duration = parseDurationSeconds(durationSeconds);
    if (duration === null) {
      errors.push('Duration must be a positive whole number of seconds.');
      setDurationError('Duration must be a positive whole number of seconds.');
    } else {
      setDurationError('');
    }

    setCreateValidationErrors(errors);
    if (errors.length > 0) return;
    if (id === '' || duration === null) return; // narrowing; validation above already returned

    setCreating(true);
    setCreateError(null);
    setCreateSuccessMessage('');
    setStartError(null);
    setStartSuccessMessage('');
    setMonitorError(null);
    setResolveSubmitError(null);
    setResolveSuccessMessage('');
    setResolutionAudit(null);
    setResolutionAuditError(null);
    try {
      const created = await createSuperOver({
        competitionId: id,
        participantTeamIds: [...selectedTeamIds],
        durationSeconds: duration,
      });
      setSuperOver(created);
      setCreateSuccessMessage(`Super Over created. Current status: ${created.status}.`);
      // Required: refresh admin view after create success.
      await refreshSuperOver(created.tieBreakId);
    } catch (error) {
      setCreateError(normalizeError(error)); // keep form state; do not assume success
    } finally {
      setCreating(false);
    }
  }

  async function handleStartSharedTimer() {
    if (!superOver || starting) return;
    setStartError(null);
    setStartSuccessMessage('');
    if (superOver.status !== 'READY') {
      setStartValidationError('Super Over can only be started from READY.');
      return;
    }
    setStartValidationError('');
    setStarting(true);
    try {
      const updated = await startSuperOverQuestion(superOver.tieBreakId);
      setSuperOver(updated);
      setStartSuccessMessage(
        'Shared timer started. All selected questions are available simultaneously until the shared server deadline.',
      );
      // Required: refresh admin view after start success.
      await refreshSuperOver(updated.tieBreakId);
    } catch (error) {
      setStartError(normalizeError(error)); // backend states/timing remain authoritative
    } finally {
      setStarting(false);
    }
  }

  async function handlePauseSuperOver() {
    if (!superOver || pausing || superOver.status !== 'ACTIVE') return;
    setPausing(true);
    setPauseError(null);
    setPauseSuccessMessage('');
    setResumeError(null);
    setResumeSuccessMessage('');
    try {
      const updated = await pauseSuperOver(superOver.tieBreakId);
      setSuperOver(updated);
      setPauseSuccessMessage('Super Over paused. The shared timer is frozen; Team submissions are disabled.');
      await refreshSuperOver(updated.tieBreakId);
    } catch (error) {
      setPauseError(normalizeError(error));
    } finally {
      setPausing(false);
    }
  }

  async function handleResumeSuperOver() {
    if (!superOver || resuming || superOver.status !== 'PAUSED') return;
    setResuming(true);
    setResumeError(null);
    setResumeSuccessMessage('');
    setPauseError(null);
    setPauseSuccessMessage('');
    try {
      const updated = await resumeSuperOver(superOver.tieBreakId);
      setSuperOver(updated);
      setResumeSuccessMessage('Super Over resumed. The preserved shared timer was restored; other server checks still apply.');
      await refreshSuperOver(updated.tieBreakId);
    } catch (error) {
      setResumeError(normalizeError(error));
    } finally {
      setResuming(false);
    }
  }

  async function handleRecoverPauseCause() {
    if (!superOver || recoveringPauseCause) return;
    if (superOver.status !== 'PAUSED' || superOver.pauseCause !== null) {
      setRecoveryValidationError('Recovery is only available for a PAUSED Super Over with an unresolved legacy pause cause.');
      return;
    }
    if (recoveryPauseCause === '') {
      setRecoveryValidationError('Select Independent Pause or Global Pause.');
      return;
    }

    setRecoveringPauseCause(true);
    setRecoveryValidationError('');
    setRecoveryError(null);
    setRecoverySuccessMessage('');
    try {
      const updated = await recoverSuperOverPauseCause(superOver.tieBreakId, recoveryPauseCause);
      setSuperOver(updated);
      const autoResumed = recoveryPauseCause === 'GLOBAL' && updated.status === 'ACTIVE';
      setRecoverySuccessMessage(
        recoveryPauseCause === 'INDEPENDENT'
          ? 'Legacy pause classified as Independent Pause. The Super Over remains paused and can now be resumed normally when allowed.'
          : autoResumed
            ? 'Legacy pause classified as Global Pause. The competition was already globally resumed, so the Super Over was resumed automatically with its preserved timer.'
            : 'Legacy pause classified as Global Pause. The Super Over remains paused because the competition is still globally paused; it follows the existing global resume rules.',
      );
      setRecoveryPauseCause('');
      await refreshSuperOver(updated.tieBreakId);
    } catch (error) {
      setRecoveryError(normalizeError(error));
    } finally {
      setRecoveringPauseCause(false);
    }
  }

  async function handleManualRefresh() {
    if (tieBreakId === null || monitorRefreshing) return;
    setMonitorRefreshing(true);
    await refreshSuperOver(tieBreakId);
    setMonitorRefreshing(false);
  }

  async function loadResolutionAudit(resolvedTieBreakId: string): Promise<void> {
    try {
      const page = await getAuditLogs({
        page: 0,
        size: 5,
        entityType: TIE_BREAK_ENTITY,
        entityId: resolvedTieBreakId,
        action: SUPER_OVER_RESOLVED_AUDIT,
      });
      const entries = page?.content ?? [];
      setResolutionAudit(entries[0] ?? null);
      setResolutionAuditError(null);
    } catch (error) {
      setResolutionAudit(null);
      setResolutionAuditError(normalizeError(error));
    }
  }

  async function handleResolveSuperOver(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (resolving) return;
    if (!superOver) return;

    const errors: { winnerTeamId?: string; resolutionNote?: string } = {};
    if (winnerTeamId === '') {
      errors.winnerTeamId = 'Select a winning team.';
    } else if (!participatingTeamIds.includes(winnerTeamId)) {
      errors.winnerTeamId = 'Winner must be a team participating in this Super Over.';
    }
    if (resolutionNote.trim() === '') {
      errors.resolutionNote = 'A resolution note is required.';
    }
    setResolutionErrors(errors);
    setResolveSubmitError(null);
    setResolveValidationError('');
    if (Object.keys(errors).length > 0) return;

    // Only UNRESOLVED Super Overs can be resolved; backend remains authoritative.
    if (superOver.status !== 'UNRESOLVED') {
      setResolveValidationError('Super Over can only be resolved when its status is UNRESOLVED.');
      return;
    }

    setResolving(true);
    setResolveSuccessMessage('');
    try {
      const updated = await resolveSuperOver(superOver.tieBreakId, { winnerTeamId, resolutionNote });
      setSuperOver(updated);
      setResolveSuccessMessage('Super Over resolution recorded by the backend.');
      // Required: refresh admin view after resolve success.
      await refreshSuperOver(updated.tieBreakId);
      await loadResolutionAudit(updated.tieBreakId);
    } catch (error) {
      setResolveSubmitError(normalizeError(error)); // keep winner + note; nothing assumed
    } finally {
      setResolving(false);
    }
  }

  const admin = auth.user as AdminIdentity;
  const winnerName = findTeamName(participants, superOver?.winnerTeamId ?? null);
  const actingAdminName = admin.displayName || admin.username;

  return (
    <div className="admin-so-page">
      <section className="admin-so-page__intro" aria-labelledby="admin-so-title">
        <div>
          <p className="admin-so-eyebrow">Super Over</p>
          <h1 id="admin-so-title" className="admin-so-page__title">Super Over Management</h1>
          <p className="admin-so-subtitle">
            Resolve a verified Round 4 maximum-score tie. Backend eligibility, published questions, timing, status,
            winner, resolution and audit remain authoritative. Super Over is separate from Rounds 1–4, awards no
            competition points, and never changes normal scores.
          </p>
        </div>
      </section>

      <div className="admin-so-grid">
        {/* ---------------- Step 1: Competition ---------------- */}
        <Card className="admin-so-card admin-so-section" aria-labelledby="admin-so-competition-title">
          <h2 id="admin-so-competition-title">1 · Competition</h2>
          <p className="admin-so-help">
            Select a competition. Super Over may be created only after Round 4 results are verified or published and
            the backend confirms teams still tied at maximum cumulative score after Round 4 correct-answer comparison.
          </p>
          <form className="admin-so-form" onSubmit={handleCheckEligibility} noValidate>
            <div className="mv-input-wrap">
              <label className="mv-input-label" htmlFor="admin-so-competition">Competition</label>
              <input
                id="admin-so-competition"
                className="mv-input"
                list="admin-so-competition-options"
                value={competitionId}
                placeholder="Select or enter a competition ID"
                onChange={(event) => handleCompetitionChange(event.target.value)}
                aria-invalid={competitionValidationError ? true : undefined}
                aria-describedby={competitionValidationError ? 'admin-so-competition-error' : undefined}
              />
              <datalist id="admin-so-competition-options">
                {discoveredCompetitions.map((competition) => (
                  <option key={competition.id} value={competition.id}>{competition.name}</option>
                ))}
              </datalist>
              {competitionValidationError && (
                <p className="mv-field-message mv-field-message--error" id="admin-so-competition-error" role="alert">
                  {competitionValidationError}
                </p>
              )}
            </div>
            <Button type="submit" variant="secondary" disabled={eligibilityLoading}>
              {eligibilityLoading ? 'Checking…' : 'Check eligibility'}
            </Button>
          </form>
        </Card>

        {/* ---------------- Steps 2/3: Eligibility + teams ---------------- */}
        <Card className="admin-so-card admin-so-section admin-so-section--wide" aria-labelledby="admin-so-eligibility-title">
          <h2 id="admin-so-eligibility-title">2 · Eligible teams</h2>
          <p className="admin-so-help">
            Admin-only eligibility preview. Eligible teams are tied at the maximum cumulative score across Rounds 1–4
            and remain tied after Round 4 correct-answer comparison. Correct-answer counts appear only here.
            No teams are enrolled automatically; select at least two eligible teams manually.
          </p>

          {eligibilityLoading ? (
            <LoadingIndicator label="Loading Super Over eligibility" />
          ) : eligibilityError ? (
            <ErrorNotice
              error={eligibilityError}
              context="Super Over eligibility"
              retry={competitionId.trim() === '' ? undefined : () => void loadEligibility(competitionId)}
            />
          ) : !eligibility ? (
            <p className="admin-so-empty">
              {competitionId.trim() === ''
                ? 'Select a competition, then check eligibility.'
                : 'No eligibility preview loaded yet. Check eligibility.'}
            </p>
          ) : (
            <>
              <dl className="admin-so-facts">
                <div><dt>Competition ID</dt><dd className="admin-so-mono">{eligibility.competitionId}</dd></div>
                <div><dt>Round 4 status</dt><dd>{eligibility.round4Status}</dd></div>
                <div><dt>Maximum cumulative score</dt><dd className="admin-so-num">{eligibility.maxCumulativeScore}</dd></div>
                <div><dt>Round 4 correct answers</dt><dd className="admin-so-num">{eligibility.round4CorrectAnswers}</dd></div>
              </dl>

              {eligibleTeams.length === 0 ? (
                <p className="admin-so-empty" role="status">
                  No eligible teams. Either no maximum-score tie exists, or Round 4 correct-answer comparison already
                  resolved it. No Super Over is needed; no teams are enrolled automatically.
                </p>
              ) : (
                <>
                  <div className="admin-so-table-wrap">
                    <table className="admin-so-table" aria-label="Super Over eligible teams">
                      <thead>
                        <tr>
                          <th scope="col">Select</th>
                          <th scope="col">Team</th>
                          <th scope="col">Cumulative score</th>
                          <th scope="col">Round 4 correct answers</th>
                        </tr>
                      </thead>
                      <tbody>
                        {eligibleTeams.map((team) => (
                          <tr key={team.teamId}>
                            <td data-label="Select">
                              <input
                                type="checkbox"
                                aria-label={`Select ${team.teamName}`}
                                checked={selectedTeamIds.includes(team.teamId)}
                                onChange={() => handleToggleTeam(team.teamId)}
                              />
                            </td>
                            <td data-label="Team">{team.teamName}</td>
                            <td data-label="Cumulative score" className="admin-so-num">{team.cumulativeScore}</td>
                            <td data-label="Round 4 correct answers" className="admin-so-num">{team.round4CorrectAnswers}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>

                  {ineligibleTeams.length > 0 && (
                    <>
                      <h3 className="admin-so-ineligible-title">Not eligible</h3>
                      <p className="admin-so-help" role="status">
                        The following teams participated in Round 4 but did not remain tied after
                        correct-answer comparison:
                      </p>
                      <div className="admin-so-table-wrap">
                        <table className="admin-so-table" aria-label="Super Over ineligible teams">
                          <thead>
                            <tr>
                              <th scope="col">Team</th>
                              <th scope="col">Cumulative score</th>
                              <th scope="col">Round 4 correct answers</th>
                              <th scope="col">Reason</th>
                            </tr>
                          </thead>
                          <tbody>
                            {ineligibleTeams.map((team) => (
                              <tr key={team.teamId}>
                                <td data-label="Team">{team.teamName}</td>
                                <td data-label="Cumulative score" className="admin-so-num">{team.cumulativeScore}</td>
                                <td data-label="Round 4 correct answers" className="admin-so-num">{team.round4CorrectAnswers}</td>
                                <td data-label="Reason">{team.reason}</td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      </div>
                    </>
                  )}

                  {teamSelectionError && <p className="mv-field-message mv-field-message--error" role="alert">{teamSelectionError}</p>}
                  <p className="admin-so-help" role="status">
                    {selectedTeamIds.length} selected · at least {MIN_PARTICIPANTS} eligible teams required.
                    {eligibleTeams.length < MIN_PARTICIPANTS && ' Fewer than two eligible teams were returned; creation cannot proceed.'}
                  </p>
                </>
              )}
            </>
          )}
        </Card>

        {/* ---------------- Step 3: Prepare questions (individually or CSV import) ---------------- */}
        <Card className="admin-so-card admin-so-section admin-so-section--wide" aria-labelledby="admin-so-prepare-title">
          <h2 id="admin-so-prepare-title">3 · Prepare questions</h2>
          <p className="admin-so__help">
            Add Super Over questions to the bank. Every Super Over question is HARD, zero-points, has four options
            (A-D) with exactly one correct answer, and is not assigned to any round. The bank may hold at most five
            active Super Over questions. Imported and created questions start as DRAFT; mark them READY so they appear
            in the prepared bank below, where one or two can be published.
          </p>

          <div className="admin-so__prepare-toolbar">
            <Button
              type="button"
              variant="secondary"
              onClick={() => setFormMode('creating')}
              disabled={formMode === 'creating' || formSubmitting}
            >
              Add question individually
            </Button>
            <p className="admin-so__muted" role="separator">or</p>
            <SuperOverQuestionImportPanel onImported={() => { void loadDraftSuperOverQuestions(); void loadPreparedQuestions(); }} />
          </div>

          {formMode === 'creating' && (
            <div className="admin-so__form-wrap" role="region" aria-label="Create Super Over question form">
              <SuperOverQuestionForm
                submitting={formSubmitting}
                serverError={formServerError}
                onCancel={() => { setFormMode('closed'); setFormServerError(null); }}
                onSubmit={handleSuperOverQuestionCreated}
              />
            </div>
          )}

          {draftsLoading ? (
            <LoadingIndicator label="Loading Super Over draft questions" />
          ) : draftsError ? (
            <ErrorNotice error={draftsError} context="Super Over draft questions" retry={() => void loadDraftSuperOverQuestions()} />
          ) : draftSuperOverQuestions.length === 0 ? (
            <p className="admin-so__empty" role="status">
              No DRAFT Super Over questions yet. Add one individually or import a CSV of five.
            </p>
          ) : (
            <>
              <p className="admin-so__help">
                {draftSuperOverQuestions.length} DRAFT Super Over question{draftSuperOverQuestions.length === 1 ? '' : 's'}
                &middot; mark READY to move into the prepared bank (max 5 active).
              </p>
              <ul className="admin-so__draft-list" aria-label="DRAFT Super Over questions">
                {draftSuperOverQuestions.map((question) => (
                  <li key={question.id} className="admin-so__draft-item">
                    <div className="admin-so__draft-body">
                      <p className="admin-so__draft-text"><QuestionText text={question.questionText} /></p>
                      <p className="admin-so__draft-meta">
                        {question.difficulty} &middot; points {question.points ?? 0} &middot; scope {question.questionScope}
                        &middot; status {question.status}
                      </p>
                    </div>
                    <Button
                      type="button"
                      variant="secondary"
                      onClick={() => void handleMarkDraftReady(question.id)}
                      disabled={draftsLoading}
                    >
                      Mark READY
                    </Button>
                  </li>
                ))}
              </ul>
            </>
          )}
        </Card>

        {/* ---------------- Steps 4/5: Prepared questions + publish ---------------- */}
        <Card className="admin-so-card admin-so-section admin-so-section--wide" aria-labelledby="admin-so-questions-title">
          <h2 id="admin-so-questions-title">4 · Prepared questions</h2>
          <p className="admin-so-help">
            Prepared Super Over questions are HARD, zero-point, four-option questions; exactly one or two distinct
            questions are published. No correct answers or answer keys are shown. All published questions run
            simultaneously under one shared timer; there is no per-question timer or sequential launch.
          </p>

          <div className="admin-so-section__toolbar">
            <Button type="button" variant="ghost" onClick={() => void loadPreparedQuestions()} disabled={questionsLoading}>
              Refresh prepared questions
            </Button>
          </div>

          {questionsLoading ? (
            <LoadingIndicator label="Loading prepared Super Over questions" />
          ) : questionsError ? (
            <ErrorNotice error={questionsError} context="Prepared questions" retry={() => void loadPreparedQuestions()} />
          ) : !preparedQuestions || preparedQuestions.length === 0 ? (
            <p className="admin-so-empty" role="status">
              No prepared Super Over questions are available. An authorized Admin must prepare five HARD zero-point
              Super Over questions; one or two can then be published.
            </p>
          ) : (
            <form className="admin-so-form" onSubmit={handlePublishQuestions} noValidate>
              <ul className="admin-so-question-list" aria-label="Prepared Super Over questions">
                {preparedQuestions.map((question, index) => {
                  const checked = selectedQuestionIds.includes(question.id);
                  const atLimit = selectedQuestionIds.length >= MAX_SUPER_OVER_QUESTIONS && !checked;
                  const isPublished = question.status === 'PUBLISHED';
                  return (
                    <li key={question.id} className="admin-so-question">
                      <label className="admin-so-question__select">
                        <input
                          type="checkbox"
                          aria-label={`Select prepared question ${index + 1}`}
                          checked={checked}
                          disabled={atLimit || publishing}
                          onChange={() => handleToggleQuestion(question.id)}
                        />
                        <span className="admin-so-question__number">Question {index + 1}</span>
                      </label>
                      <div className="admin-so-question__body">
                        <p className="admin-so-question__text"><QuestionText text={question.questionText} /></p>
                        {question.mediaUrl && (
                          <QuestionImage
                            className="admin-so-question__media"
                            src={question.mediaUrl}
                            alt={question.mediaAltText ?? ''}
                          />
                        )}
                        <p className="admin-so-question__meta">
                          <span>{question.difficulty}</span>
                          <span>Scope: {question.questionScope}</span>
                          <span>Status: {question.status}</span>
                          <span>Created: {formatTimestamp(question.createdAt)}</span>
                        </p>
                        {isPublished && (
                          <Button
                            type="button"
                            variant="secondary"
                            onClick={() => void handleMarkPublishedBackToReady(question.id)}
                            disabled={questionsLoading || publishing}
                          >
                            Move to READY
                          </Button>
                        )}
                        <ul className="admin-so-options" aria-label={`Options for prepared question ${index + 1}`}>
                          {(question.options ?? []).map((option) => (
                            <li key={option.id}>
                              <span className="admin-so-option__letter">{option.optionLabel}</span>
                              <span className="admin-so-option__text"><QuestionText text={option.optionText} /></span>
                              {option.mediaUrl && (
                                <QuestionImage
                                  className="admin-so-option__media"
                                  src={option.mediaUrl}
                                  alt={option.mediaAltText ?? ''}
                                />
                              )}
                            </li>
                          ))}
                        </ul>
                      </div>
                    </li>
                  );
                })}
              </ul>

              {questionSelectionError && <p className="mv-field-message mv-field-message--error" role="alert">{questionSelectionError}</p>}
              {publishValidationError && <p className="mv-field-message mv-field-message--error" role="alert">{publishValidationError}</p>}
              {publishError && <ErrorNotice error={publishError} context="Question publication" />}
              {publishSuccessMessage && <p className="admin-so-success" role="status">{publishSuccessMessage}</p>}

              <div className="admin-so-form__actions">
                <span className="admin-so-help">
                  {selectedQuestionIds.length} of {MAX_SUPER_OVER_QUESTIONS} selected · one or two required.
                </span>
                <Button type="submit" loading={publishing} disabled={publishing || selectedQuestionIds.length < 1}>
                  Publish selected question{selectedQuestionIds.length === 2 ? 's' : ''}
                </Button>
              </div>
            </form>
          )}
          {/* publish validation must surface even when list empty? handled above when form shown */}
        </Card>

        {/* ---------------- Steps 5/6: Duration + create ---------------- */}
        <Card className="admin-so-card admin-so-section" aria-labelledby="admin-so-create-title">
          <h2 id="admin-so-create-title">5 · Duration &amp; create</h2>
          <p className="admin-so-help">
            One positive overall duration in whole seconds. Both selected questions share a single server-authoritative
            timer; the Admin starts it manually and the server ends it automatically at the shared deadline.
            Independent Super Over pause/resume is available while this Super Over is ACTIVE/PAUSED; Rounds 1–4 are unaffected.
          </p>
          <form className="admin-so-form" onSubmit={handleCreateSuperOver} noValidate>
            <div className="mv-input-wrap">
              <label className="mv-input-label" htmlFor="admin-so-duration">Duration (seconds)</label>
              <input
                id="admin-so-duration"
                className="mv-input"
                type="number"
                min={1}
                step={1}
                inputMode="numeric"
                value={durationSeconds}
                placeholder="e.g. 300"
                onChange={(event) => { setDurationSeconds(event.target.value); setDurationError(''); setCreateValidationErrors([]); }}
                aria-invalid={durationError ? true : undefined}
                aria-describedby={durationError ? 'admin-so-duration-error' : undefined}
                disabled={creating}
              />
              {durationError && <p className="mv-field-message mv-field-message--error" id="admin-so-duration-error">{durationError}</p>}
            </div>

            {createValidationErrors.length > 0 && (
              <ul className="admin-so-validation" role="alert">
                {createValidationErrors.map((message) => <li key={message}>{message}</li>)}
              </ul>
            )}
            {createError && <ErrorNotice error={createError} context="Super Over creation" />}
            {createSuccessMessage && <p className="admin-so-success" role="status">{createSuccessMessage}</p>}

            <Button type="submit" loading={creating} disabled={creating || eligibleTeams.length < MIN_PARTICIPANTS}>
              Create Super Over
            </Button>
          </form>
        </Card>

        {/* ---------------- Steps 7/8: Created + monitoring ---------------- */}
        <Card className="admin-so-card admin-so-section admin-so-section--wide" aria-labelledby="admin-so-monitor-title">
          <h2 id="admin-so-monitor-title">6 · Super Over status</h2>
          {!superOver ? (
            <p className="admin-so-empty" role="status">
              No Super Over has been created in this session. Create one above; created details, shared timer,
              participants and question slots appear here.
            </p>
          ) : (
            <>
              <div className="admin-so-monitor__toolbar">
                <StatusPill status={superOver.status} />
                <span className="admin-so-mono admin-so-muted">{superOver.tieBreakId}</span>
                <Button type="button" variant="secondary" onClick={() => void handleManualRefresh()} disabled={monitorRefreshing}>
                  {monitorRefreshing ? 'Refreshing…' : 'Refresh'}
                </Button>
              </div>

              {monitorError && <ErrorNotice error={monitorError} context="Super Over status" retry={() => void refreshSuperOver(superOver.tieBreakId)} />}

              <dl className="admin-so-facts">
                <div><dt>Tie break ID</dt><dd className="admin-so-mono">{superOver.tieBreakId}</dd></div>
                <div><dt>Competition ID</dt><dd className="admin-so-mono">{superOver.competitionId}</dd></div>
                <div><dt>Status</dt><dd>{superOver.status}</dd></div>
                <div><dt>Current question number</dt><dd className="admin-so-num">{superOver.currentQuestionNumber}</dd></div>
                <div><dt>Shared started at</dt><dd className="admin-so-mono">{formatTimestamp(superOver.startedAt)}</dd></div>
                <div><dt>Shared deadline</dt><dd className="admin-so-mono">{formatTimestamp(superOver.deadlineAt)}</dd></div>
                <div><dt>Remaining seconds at pause</dt><dd className="admin-so-num">{superOver.remainingSecondsAtPause ?? '—'}</dd></div>
                <div>
                  <dt>Pause cause</dt>
                  <dd>{superOver.pauseCause ?? 'Unresolved (legacy record)'}</dd>
                </div>
                <div><dt>Closed at</dt><dd className="admin-so-mono">{formatTimestamp(superOver.closedAt)}</dd></div>
                <div><dt>Winner team ID</dt><dd className="admin-so-mono">{superOver.winnerTeamId ?? '—'}</dd></div>
                <div><dt>Winner</dt><dd>{winnerName ?? '—'}</dd></div>
                <div><dt>Resolution note</dt><dd>{superOver.resolutionNote ?? '—'}</dd></div>
              </dl>

              <p className="admin-so-help">
                {superOver.status === 'PAUSED'
                  ? `Super Over paused. Timer is frozen; ${superOver.remainingSecondsAtPause ?? '—'} seconds remained at pause. `
                  : 'Timing, status and winner are supplied by the backend. '}
                {superOver.status === 'READY' && 'The shared timer has not started. '}
                {superOver.status === 'ACTIVE' && 'The shared timer is running; both selected questions are available simultaneously. '}
                {superOver.status === 'COMPLETED' && 'Super Over completed; winner and any resolution note come from the backend. '}
                {superOver.status === 'UNRESOLVED' && 'Super Over ended without a unique winner; an authorized ACTIVE Admin must resolve it. '}
                Super Over pause/resume is independent of Rounds 1–4 global pause/resume.
              </p>

              {/* Shared timer start */}
              <section className="admin-so-subsection" aria-labelledby="admin-so-start-title">
                <h3 id="admin-so-start-title">Shared timer</h3>
                {startValidationError && <p className="mv-field-message mv-field-message--error" role="alert">{startValidationError}</p>}
                {startError && <ErrorNotice error={startError} context="Super Over start" />}
                {startSuccessMessage && <p className="admin-so-success" role="status">{startSuccessMessage}</p>}
                <Button
                  type="button"
                  onClick={() => void handleStartSharedTimer()}
                  disabled={starting || superOver.status !== 'READY'}
                  loading={starting}
                >
                  Start shared timer
                </Button>
                {superOver.status === 'ACTIVE' && (
                  <Button
                    type="button"
                    variant="secondary"
                    onClick={() => void handlePauseSuperOver()}
                    disabled={pausing}
                    loading={pausing}
                  >
                    Pause Super Over
                  </Button>
                )}
                {superOver.status === 'PAUSED' && superOver.pauseCause === 'INDEPENDENT' && (
                  <Button
                    type="button"
                    onClick={() => void handleResumeSuperOver()}
                    disabled={resuming}
                    loading={resuming}
                  >
                    Resume Super Over
                  </Button>
                )}
                {superOver.status === 'PAUSED' && superOver.pauseCause === 'GLOBAL' && (
                  <p className="admin-so-help" role="status">
                    This pause is competition-wide. It resumes through the existing global pause/resume rules, not an
                    independent resume.
                  </p>
                )}
                {pauseError && <ErrorNotice error={pauseError} context="Super Over pause" />}
                {pauseSuccessMessage && <p className="admin-so-success" role="status">{pauseSuccessMessage}</p>}
                {resumeError && <ErrorNotice error={resumeError} context="Super Over resume" />}
                {resumeSuccessMessage && <p className="admin-so-success" role="status">{resumeSuccessMessage}</p>}
                {superOver.status === 'PAUSED' && superOver.pauseCause === null && (
                  <p className="admin-so-help" role="status">
                    This Super Over was paused before pause-cause tracking existed. It cannot be resumed until an
                    authorized Admin classifies the pause. No written reason is required.
                  </p>
                )}
                {recoverySuccessMessage && <p className="admin-so-success" role="status">{recoverySuccessMessage}</p>}

                {/* Option 4 — legacy NULL pause-cause recovery */}
                {superOver.status === 'PAUSED' && superOver.pauseCause === null && (
                  <section className="admin-so-subsection" aria-labelledby="admin-so-pause-recovery-title">
                    <h4 id="admin-so-pause-recovery-title">Legacy pause cause recovery</h4>
                    <p className="admin-so-help">
                      Select whether this pause was independent of Rounds 1–4 or part of the competition-wide pause.
                      The backend saves the selected cause, records the Admin and selection in the audit log, and keeps
                      the Super Over paused unless a Global Pause is classified after the competition pause was already
                      lifted, in which case it resumes automatically with its preserved timer. Existing pause/resume
                      rules apply afterwards.
                    </p>
                    <div role="radiogroup" aria-label="Legacy pause cause">
                      <label>
                        <input
                          type="radio"
                          name="admin-so-legacy-pause-cause"
                          value="INDEPENDENT"
                          checked={recoveryPauseCause === 'INDEPENDENT'}
                          onChange={() => { setRecoveryPauseCause('INDEPENDENT'); setRecoveryValidationError(''); }}
                          disabled={recoveringPauseCause}
                        />
                        {' '}Independent Pause
                      </label>
                      <label>
                        <input
                          type="radio"
                          name="admin-so-legacy-pause-cause"
                          value="GLOBAL"
                          checked={recoveryPauseCause === 'GLOBAL'}
                          onChange={() => { setRecoveryPauseCause('GLOBAL'); setRecoveryValidationError(''); }}
                          disabled={recoveringPauseCause}
                        />
                        {' '}Global Pause
                      </label>
                    </div>
                    {recoveryValidationError && (
                      <p className="mv-field-message mv-field-message--error" role="alert">{recoveryValidationError}</p>
                    )}
                    {recoveryError && <ErrorNotice error={recoveryError} context="Pause cause recovery" />}
                    <Button
                      type="button"
                      onClick={() => void handleRecoverPauseCause()}
                      disabled={recoveringPauseCause || recoveryPauseCause === ''}
                      loading={recoveringPauseCause}
                    >
                      Save pause cause
                    </Button>
                  </section>
                )}
                {superOver.status !== 'READY' && (
                  <p className="admin-so-help">
                    {sharedTimerStarted
                      ? 'Super Over can only be started once from READY.'
                      : `Super Over can only be started from READY. Current status: ${superOver.status}.`}
                  </p>
                )}
              </section>

              {/* Participants */}
              <section className="admin-so-subsection" aria-labelledby="admin-so-participants-title">
                <h3 id="admin-so-participants-title">Participants</h3>
                {participants.length === 0 ? (
                  <p className="admin-so-empty">No participants are registered for this Super Over.</p>
                ) : (
                  <ul className="admin-so-participants" aria-label="Super Over participants">
                    {participants.map((participant) => (
                      <li key={participant.teamId}>
                        <span className="admin-so-participant__name">{participant.teamName}</span>
                        <span className="admin-so-mono admin-so-muted">{participant.teamId}</span>
                        {superOver.winnerTeamId === participant.teamId && <span className="admin-so-pill admin-so-pill--completed">Winner</span>}
                      </li>
                    ))}
                  </ul>
                )}
                <p className="admin-so-help">Participants were manually selected from backend-eligible teams; nothing is enrolled automatically.</p>
              </section>

              {/* Question slots */}
              <section className="admin-so-subsection" aria-labelledby="admin-so-slots-title">
                <h3 id="admin-so-slots-title">Question slots</h3>
                <QuestionSlots questions={questions} />
              </section>

              {/* Step 10 — UNRESOLVED resolution */}
              {superOver.status === 'UNRESOLVED' && (
                <section className="admin-so-subsection admin-so-resolution" aria-labelledby="admin-so-resolve-title">
                  <h3 id="admin-so-resolve-title">Resolve UNRESOLVED Super Over</h3>
                  <p className="admin-so-help">
                    Select one winning team from the registered participants and enter a mandatory resolution note.
                    Only an authorized ACTIVE Admin can resolve; the backend verifies status, winner membership,
                    note and audit. Only UNRESOLVED Super Overs can be resolved.
                  </p>
                  <form className="admin-so-form" onSubmit={handleResolveSuperOver} noValidate>
                    <div className="mv-input-wrap">
                      <label className="mv-input-label" htmlFor="admin-so-winner">Winning team</label>
                      <select
                        id="admin-so-winner"
                        className="mv-input"
                        value={winnerTeamId}
                        onChange={(event) => { setWinnerTeamId(event.target.value); setResolutionErrors((c) => ({ ...c, winnerTeamId: undefined })); }}
                        aria-invalid={resolutionErrors.winnerTeamId ? true : undefined}
                        aria-describedby={resolutionErrors.winnerTeamId ? 'admin-so-winner-error' : undefined}
                        disabled={resolving}
                      >
                        <option value="">Select a participating team</option>
                        {participants.map((participant) => (
                          <option key={participant.teamId} value={participant.teamId}>{participant.teamName}</option>
                        ))}
                      </select>
                      {resolutionErrors.winnerTeamId && (
                        <p className="mv-field-message mv-field-message--error" id="admin-so-winner-error">{resolutionErrors.winnerTeamId}</p>
                      )}
                    </div>

                    <div className="mv-input-wrap">
                      <label className="mv-input-label" htmlFor="admin-so-resolution-note">Resolution note (required)</label>
                      <textarea
                        id="admin-so-resolution-note"
                        className="mv-input admin-so-textarea"
                        value={resolutionNote}
                        onChange={(event) => { setResolutionNote(event.target.value); setResolutionErrors((c) => ({ ...c, resolutionNote: undefined })); }}
                        placeholder="Explain the basis for selecting this winning team."
                        rows={4}
                        aria-invalid={resolutionErrors.resolutionNote ? true : undefined}
                        aria-describedby={resolutionErrors.resolutionNote ? 'admin-so-resolution-note-error' : undefined}
                        disabled={resolving}
                      />
                      {resolutionErrors.resolutionNote && (
                        <p className="mv-field-message mv-field-message--error" id="admin-so-resolution-note-error">
                          {resolutionErrors.resolutionNote}
                        </p>
                      )}
                    </div>

                    {resolveValidationError && <p className="mv-field-message mv-field-message--error" role="alert">{resolveValidationError}</p>}
                    {resolveSubmitError && <ErrorNotice error={resolveSubmitError} context="Super Over resolution" />}

                    <Button type="submit" loading={resolving} disabled={resolving}>
                      Resolve Super Over
                    </Button>
                  </form>
                </section>
              )}

              {/* Post-resolution confirmation (all values from backend response + verified audit read) */}
              {resolveSuccessMessage && superOver.status === 'COMPLETED' && (
                <section className="admin-so-subsection admin-so-resolution-confirmation" aria-labelledby="admin-so-resolution-confirmed" role="status">
                  <h3 id="admin-so-resolution-confirmed">Super Over resolution confirmed</h3>
                  <p>{resolveSuccessMessage}</p>
                  <dl className="admin-so-facts">
                    <div><dt>Winner</dt><dd>{winnerName ?? superOver.winnerTeamId ?? '—'}</dd></div>
                    <div><dt>Winner team ID</dt><dd className="admin-so-mono">{superOver.winnerTeamId ?? '—'}</dd></div>
                    <div><dt>Resolution note</dt><dd>{superOver.resolutionNote ?? '—'}</dd></div>
                    <div><dt>Acting Admin</dt><dd>{actingAdminName}{admin.username ? ` (${admin.username})` : ''}</dd></div>
                    <div><dt>Status</dt><dd>{superOver.status}</dd></div>
                    <div><dt>Closed at</dt><dd className="admin-so-mono">{formatTimestamp(superOver.closedAt)}</dd></div>
                    {resolutionAudit ? (
                      <>
                        <div><dt>Audit event</dt><dd>{resolutionAudit.action}</dd></div>
                        <div><dt>Audit actor</dt><dd>{resolutionAudit.actorAdminDisplayName ?? resolutionAudit.actorAdminId ?? '—'}</dd></div>
                        <div><dt>Audit recorded at</dt><dd className="admin-so-mono">{resolutionAudit.createdAt}</dd></div>
                      </>
                    ) : resolutionAuditError ? (
                      <div><dt>Audit check</dt><dd>Resolution saved. Could not retrieve the audit record to verify: {apiErrorMessage(resolutionAuditError, 'Audit logs')}</dd></div>
                    ) : (
                      <div><dt>Audit outcome</dt><dd>Backend confirmed resolution; the server records a SUPER_OVER_RESOLVED audit event.</dd></div>
                    )}
                  </dl>
                </section>
              )}
            </>
          )}
        </Card>
      </div>
    </div>
  );
}
