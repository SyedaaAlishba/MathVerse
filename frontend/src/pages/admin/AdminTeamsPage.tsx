import { useCallback, useEffect, useRef, useState } from 'react';
import {
  confirmTeamImport,
  deleteEligibleTeams,
  getAdminTeam,
  listAdminTeams,
  previewDeleteEligibleTeams,
  previewTeamImport,
  resetAdminTeamPassword,
  updateAdminTeamStatus,
} from '../../api/adminApi';
import { ApiRequestError, normalizeError } from '../../api/httpClient';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { TextField } from '../../components/ui/TextField';
import type {
  BulkTeamDeleteOutcome,
  CsvRowError,
  TeamDto,
  TeamImportConfirmResponse,
  TeamImportPreviewResponse,
  TeamListResponse,
  TeamStatus,
} from '../../types/api';
import '../../styles/adminTeams.css';

type StatusFilter = 'ALL' | TeamStatus;
type SortField = 'teamLoginId' | 'teamName' | 'status' | 'createdAt' | 'updatedAt';
type SortDir = 'ASC' | 'DESC';

const PAGE_SIZE = 20;

function listErrorMessage(error: ApiRequestError): string {
  if (error.kind === 'network') {
    return 'Unable to connect to the team service. Check your connection and retry.';
  }
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'You are not permitted to manage teams.';
  if (error.status === 400) return error.message || 'The team list request was invalid.';
  if (error.status === 503) return 'Team services are temporarily unavailable. Please retry.';
  return error.message || 'Unable to load teams. Please retry.';
}

function detailErrorMessage(error: ApiRequestError): string {
  if (error.kind === 'network') return 'Unable to connect to the team service.';
  if (error.status === 404) return 'This team could not be found. It may have been removed.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'You are not permitted to view this team.';
  return error.message || 'Unable to load team details.';
}

function importErrorMessage(error: ApiRequestError, action: 'preview' | 'confirm'): string {
  if (error.kind === 'network') {
    return `Unable to connect to the team service while ${action === 'preview' ? 'previewing' : 'confirming'} the import.`;
  }
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return 'You are not permitted to import teams.';
  if (error.code === 'INVALID_PREVIEW_TOKEN') {
    return 'This preview is no longer valid or has expired. Preview the CSV file again, then confirm the new preview.';
  }
  if (error.status === 409) {
    return error.message || 'Import conflicts with existing team data. Review duplicates and retry.';
  }
  if (error.status === 400) {
    return error.message || `The import ${action} request was invalid.`;
  }
  if (error.status === 503) return 'Team services are temporarily unavailable. Please retry.';
  return error.message || `Unable to ${action} team import.`;
}

function actionErrorMessage(error: ApiRequestError, action: 'status' | 'password'): string {
  if (error.kind === 'network') return 'Unable to connect to the team service. Check your connection and retry.';
  if (error.status === 401) return 'Your session has expired. Sign in again to continue.';
  if (error.status === 403) return error.message || 'You are not permitted to perform this action.';
  if (error.status === 404) return 'This team could not be found. It may have been removed.';
  if (error.status === 400) return error.message || `The ${action === 'status' ? 'status change' : 'password reset'} request was invalid.`;
  if (error.status === 503) return 'Team services are temporarily unavailable. Please retry.';
  return error.message || (action === 'status' ? 'Unable to update team status. Please retry.' : 'Unable to reset team password. Please retry.');
}

function formatTimestamp(value: string | null | undefined): string {
  if (!value) return '-';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

function rowLabel(error: CsvRowError): string {
  if (error.rowNumber === null || error.rowNumber === undefined) return 'File';
  return `Row ${error.rowNumber}`;
}

function statusBadgeClass(status: TeamStatus): string {
  return status === 'ACTIVE'
    ? 'admin-teams__status admin-teams__status--active'
    : 'admin-teams__status admin-teams__status--inactive';
}

export function AdminTeamsPage() {
  const [queryInput, setQueryInput] = useState('');
  const [appliedQuery, setAppliedQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('ALL');
  const [sortField, setSortField] = useState<SortField>('teamLoginId');
  const [sortDir, setSortDir] = useState<SortDir>('ASC');
  const [page, setPage] = useState(0);

  const [listData, setListData] = useState<TeamListResponse | null>(null);
  const [listLoading, setListLoading] = useState(true);
  const [listError, setListError] = useState<ApiRequestError | null>(null);

  const [selectedTeamId, setSelectedTeamId] = useState<string | null>(null);
  const [selectedTeam, setSelectedTeam] = useState<TeamDto | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<ApiRequestError | null>(null);

  const [statusActionLoading, setStatusActionLoading] = useState(false);
  const [statusActionError, setStatusActionError] = useState<ApiRequestError | null>(null);
  const [statusActionSuccess, setStatusActionSuccess] = useState<string | null>(null);
  const [confirmDeactivateOpen, setConfirmDeactivateOpen] = useState(false);

  const [bulkDeleteTarget, setBulkDeleteTarget] = useState<string[] | null>(null);
  const [bulkDeletePreview, setBulkDeletePreview] = useState<BulkTeamDeleteOutcome | null>(null);
  const [bulkDeleteLoading, setBulkDeleteLoading] = useState(false);
  const [bulkDeleteError, setBulkDeleteError] = useState<ApiRequestError | null>(null);
  const [bulkDeleteResult, setBulkDeleteResult] = useState<BulkTeamDeleteOutcome | null>(null);
  const [bulkDeleteConfirmation, setBulkDeleteConfirmation] = useState('');
  const [confirmBulkDeleteOpen, setConfirmBulkDeleteOpen] = useState(false);

  const [resetNewPassword, setResetNewPassword] = useState('');
  const [resetConfirmPassword, setResetConfirmPassword] = useState('');
  const [resetReason, setResetReason] = useState('');
  const [resetLoading, setResetLoading] = useState(false);
  const [resetError, setResetError] = useState<ApiRequestError | null>(null);
  const [resetFieldErrors, setResetFieldErrors] = useState<{ newPassword?: string; confirmPassword?: string; reason?: string }>({});
  const [resetSuccess, setResetSuccess] = useState<string | null>(null);

  const [importFile, setImportFile] = useState<File | null>(null);
  const importFileRef = useRef<File | null>(null);
  const importFileInputRef = useRef<HTMLInputElement | null>(null);
  const previewRequestVersionRef = useRef(0);
  const confirmRequestVersionRef = useRef(0);
  const confirmInFlightRef = useRef(false);
  importFileRef.current = importFile;
  const [preview, setPreview] = useState<TeamImportPreviewResponse | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [previewError, setPreviewError] = useState<ApiRequestError | null>(null);
  const [confirmLoading, setConfirmLoading] = useState(false);
  const [confirmError, setConfirmError] = useState<ApiRequestError | null>(null);
  const [confirmResult, setConfirmResult] = useState<TeamImportConfirmResponse | null>(null);

  const loadTeams = useCallback(async () => {
    setListLoading(true);
    setListError(null);
    try {
      const response = await listAdminTeams({
        page,
        size: PAGE_SIZE,
        q: appliedQuery || undefined,
        status: statusFilter === 'ALL' ? undefined : statusFilter,
        sort: sortField,
        sortDir,
      });
      setListData(response);
    } catch (err) {
      setListError(normalizeError(err));
    } finally {
      setListLoading(false);
    }
  }, [appliedQuery, page, sortDir, sortField, statusFilter]);

  useEffect(() => {
    void loadTeams();
  }, [loadTeams]);

  const loadTeamDetails = useCallback(async (teamId: string, options?: { preserveResetFeedback?: boolean }) => {
    setSelectedTeamId(teamId);
    setDetailLoading(true);
    setDetailError(null);
    setStatusActionError(null);
    setStatusActionSuccess(null);
    setConfirmDeactivateOpen(false);
    setResetError(null);
    if (!options?.preserveResetFeedback) {
      setResetSuccess(null);
    }
    setResetFieldErrors({});
    try {
      const team = await getAdminTeam(teamId);
      setSelectedTeam(team);
    } catch (err) {
      setSelectedTeam(null);
      setDetailError(normalizeError(err));
    } finally {
      setDetailLoading(false);
    }
  }, []);

  function handleSearchSubmit(event: { preventDefault(): void }) {
    event.preventDefault();
    setPage(0);
    setAppliedQuery(queryInput.trim());
  }

  function handleClearSearch() {
    setQueryInput('');
    setAppliedQuery('');
    setPage(0);
  }

  function handleStatusChange(value: StatusFilter) {
    setStatusFilter(value);
    setPage(0);
  }

  function handleSortFieldChange(value: SortField) {
    setSortField(value);
    setPage(0);
  }

  function handleSortDirChange(value: SortDir) {
    setSortDir(value);
    setPage(0);
  }

  function handleFileChange(file: File | null) {
    previewRequestVersionRef.current += 1;
    confirmRequestVersionRef.current += 1;
    importFileRef.current = file;
    setImportFile(file);
    setPreview(null);
    setPreviewLoading(false);
    setPreviewError(null);
    setConfirmError(null);
    setConfirmResult(null);
  }

  async function handlePreview() {
    if (!importFile) {
      setPreviewError(new ApiRequestError({
        status: null,
        code: 'NO_FILE',
        message: 'Select a CSV file before previewing.',
        kind: 'http',
      }));
      return;
    }
    if (confirmInFlightRef.current) return;
    const requestFile = importFile;
    const requestVersion = ++previewRequestVersionRef.current;
    const requestStillCurrent = () => (
      previewRequestVersionRef.current === requestVersion
      && importFileRef.current === requestFile
    );
    setPreview(null); // a new preview supersedes the old preview/token
    setPreviewLoading(true);
    setPreviewError(null);
    setConfirmError(null);
    setConfirmResult(null);
    try {
      const response = await previewTeamImport(requestFile);
      if (!requestStillCurrent()) return; // file changed; discard stale preview
      setPreview(response);
    } catch (err) {
      if (!requestStillCurrent()) return;
      setPreview(null);
      setPreviewError(normalizeError(err));
    } finally {
      if (requestStillCurrent()) setPreviewLoading(false);
    }
  }

  async function handleConfirmImport() {
    if (confirmInFlightRef.current) return;
    if (!importFile || !preview?.valid || !preview?.token) {
      setConfirmError(new ApiRequestError({
        status: null,
        code: 'INVALID_PREVIEW',
        message: 'A valid preview token is required before confirming import.',
        kind: 'http',
      }));
      return;
    }
    const requestFile = importFile;
    const requestToken = preview.token;
    const requestVersion = ++confirmRequestVersionRef.current;
    const requestStillCurrent = () => (
      confirmRequestVersionRef.current === requestVersion
      && importFileRef.current === requestFile
    );
    confirmInFlightRef.current = true;
    setConfirmLoading(true);
    setConfirmError(null);
    try {
      const response = await confirmTeamImport(requestFile, requestToken);
      if (!requestStillCurrent()) return;
      setConfirmResult(response);
      setPreview(null);
      importFileRef.current = null;
      setImportFile(null);
      if (importFileInputRef.current) importFileInputRef.current.value = '';
      setPage(0);
      await loadTeams();
    } catch (err) {
      if (!requestStillCurrent()) return;
      const normalized = normalizeError(err);
      if (normalized.code === 'INVALID_PREVIEW_TOKEN') {
        // Force a fresh preview instead of leaving a dead token confirmable.
        setPreview(null);
      }
      setConfirmError(normalized);
    } finally {
      confirmInFlightRef.current = false;
      setConfirmLoading(false);
    }
  }

  async function refreshSelectedAndList(teamId: string): Promise<void> {
    await Promise.all([loadTeams(), loadTeamDetails(teamId, { preserveResetFeedback: true })]);
  }

  async function handleActivate() {
    if (!selectedTeam) return;
    setStatusActionLoading(true);
    setStatusActionError(null);
    setStatusActionSuccess(null);
    try {
      const updated = await updateAdminTeamStatus(selectedTeam.teamId, 'ACTIVE');
      setSelectedTeam(updated);
      setStatusActionSuccess('Team activated.');
      await loadTeams();
    } catch (err) {
      setStatusActionError(normalizeError(err));
    } finally {
      setStatusActionLoading(false);
    }
  }

  async function handleDeactivateConfirm() {
    if (!selectedTeam) return;
    setStatusActionLoading(true);
    setStatusActionError(null);
    setStatusActionSuccess(null);
    try {
      const updated = await updateAdminTeamStatus(selectedTeam.teamId, 'INACTIVE');
      setSelectedTeam(updated);
      setConfirmDeactivateOpen(false);
      setStatusActionSuccess('Team deactivated. Existing team sessions were invalidated.');
      await loadTeams();
    } catch (err) {
      setStatusActionError(normalizeError(err));
    } finally {
      setStatusActionLoading(false);
    }
  }

  async function handleDeleteEligibleTeams() {
    const teamIds = teams.map((team) => team.teamId);
    if (teamIds.length === 0) return;
    // Compute eligibility for the currently displayed teams only (page-sized set).
    // Eligibility for teams on other pages is not included; paginate to select
    // additional teams, or apply the action page-by-page.
    setBulkDeleteTarget(teamIds);
    setBulkDeletePreview(null);
    setBulkDeleteError(null);
    setBulkDeleteResult(null);
    setBulkDeleteConfirmation('');
    setConfirmBulkDeleteOpen(false);

    try {
      const preview = await previewDeleteEligibleTeams(teamIds);
      setBulkDeletePreview(preview);
      // Only expose the confirmation dialog after a successful preview.
      setConfirmBulkDeleteOpen(true);
    } catch (err) {
      setBulkDeleteError(normalizeError(err));
      // Keep the dialog closed; deletion is not allowed without a valid preview.
    }
  }

  async function handleConfirmBulkDelete() {
    if (!bulkDeleteTarget) return;
    setBulkDeleteLoading(true);
    setBulkDeleteError(null);
    try {
      const result = await deleteEligibleTeams(bulkDeleteTarget);
      setBulkDeleteResult(result);
      setConfirmBulkDeleteOpen(false);
      setBulkDeleteTarget(null);
      setBulkDeletePreview(null);
      setBulkDeleteConfirmation('');
      await loadTeams();
    } catch (err) {
      setBulkDeleteError(normalizeError(err));
    } finally {
      setBulkDeleteLoading(false);
    }
  }

  async function handlePasswordResetSubmit(event: { preventDefault(): void }) {
    event.preventDefault();
    if (!selectedTeam) return;
    const nextErrors: { newPassword?: string; confirmPassword?: string; reason?: string } = {};
    if (!resetNewPassword) nextErrors.newPassword = 'New temporary password is required.';
    if (!resetConfirmPassword) nextErrors.confirmPassword = 'Please confirm the new temporary password.';
    if (resetNewPassword && resetConfirmPassword && resetNewPassword !== resetConfirmPassword) {
      nextErrors.confirmPassword = 'Passwords do not match.';
    }
    if (!resetReason.trim()) nextErrors.reason = 'Reason is required.';
    setResetFieldErrors(nextErrors);
    setResetError(null);
    setResetSuccess(null);
    if (Object.keys(nextErrors).length > 0) return;

    setResetLoading(true);
    try {
      await resetAdminTeamPassword(selectedTeam.teamId, {
        newTemporaryPassword: resetNewPassword,
        reason: resetReason.trim(),
      });
      setResetNewPassword('');
      setResetConfirmPassword('');
      setResetReason('');
      setResetFieldErrors({});
      setResetSuccess('Password reset completed. Existing team sessions were invalidated.');
      await refreshSelectedAndList(selectedTeam.teamId);
    } catch (err) {
      setResetError(normalizeError(err));
    } finally {
      setResetLoading(false);
    }
  }

  const teams = listData?.content ?? [];
  const pageInfo = listData?.page ?? null;
  const canConfirm = Boolean(
    importFile && preview?.valid && preview?.token && !previewLoading && !confirmLoading,
  );

  return (
    <div className="admin-teams">
      <section className="admin-teams__intro" aria-labelledby="admin-teams-title">
        <div>
          <p className="admin-teams__eyebrow">Team operations</p>
          <h1 id="admin-teams-title" className="admin-teams__title">Teams</h1>
          <p className="admin-teams__description">
            Review registered teams, inspect team details, and import team batches using the existing
            preview-and-confirm workflow.
          </p>
        </div>
        <div className="admin-teams__intro-actions">
          <Button type="button" variant="secondary" onClick={() => void loadTeams()} loading={listLoading} disabled={listLoading}>
            Refresh list
          </Button>
          <Button
            type="button"
            variant="secondary"
            onClick={() => void handleDeleteEligibleTeams()}
            loading={bulkDeleteLoading}
            disabled={listLoading || bulkDeleteLoading || teams.length === 0}
            className="admin-teams__button--delete"
          >
            Delete Eligible Teams on This Page
          </Button>
        </div>
      </section>

      {bulkDeleteResult ? (
        <div className="admin-teams__alert admin-teams__alert--success" role="status">
          <p className="admin-teams__alert-title">Bulk deletion complete</p>
          <p className="admin-teams__alert-text">
            Deleted {bulkDeleteResult.eligibleCount} team{bulkDeleteResult.eligibleCount === 1 ? '' : 's'}.{' '}
            {bulkDeleteResult.protectedCount} team{bulkDeleteResult.protectedCount === 1 ? '' : 's'} linked to competitions and will be kept.
          </p>
        </div>
      ) : null}

      {bulkDeleteError && !confirmBulkDeleteOpen ? (
        <div className="admin-teams__alert admin-teams__alert--error" role="alert">
          <p className="admin-teams__alert-title">Bulk deletion preview failed</p>
          <p className="admin-teams__alert-text">
            {bulkDeleteError.message || 'Unable to preview eligible teams. Please retry.'}
          </p>
          <div className="admin-teams__alert-actions">
            <Button type="button" variant="secondary" onClick={() => void handleDeleteEligibleTeams()}>
              Retry
            </Button>
          </div>
        </div>
      ) : null}

      <div className="admin-teams__layout">
        <Card className="admin-teams__panel admin-teams__panel--list">
          <div className="admin-teams__panel-head">
            <div>
              <p className="admin-teams__label">Team directory</p>
              <h2 className="admin-teams__panel-title">Registered teams</h2>
            </div>
            {pageInfo ? (
              <p className="admin-teams__count" aria-live="polite">
                {pageInfo.totalElements} total
              </p>
            ) : null}
          </div>

          <form className="admin-teams__filters" onSubmit={handleSearchSubmit}>
            <div className="admin-teams__search">
              <TextField
                label="Search teams"
                name="team-search"
                value={queryInput}
                onChange={(e) => setQueryInput(e.target.value)}
                placeholder="Search by login ID or team name"
                autoComplete="off"
              />
            </div>

            <label className="admin-teams__field">
              <span className="admin-teams__field-label">Status</span>
              <select
                className="admin-teams__select"
                value={statusFilter}
                onChange={(e) => handleStatusChange(e.target.value as StatusFilter)}
              >
                <option value="ALL">All statuses</option>
                <option value="ACTIVE">ACTIVE</option>
                <option value="INACTIVE">INACTIVE</option>
              </select>
            </label>

            <label className="admin-teams__field">
              <span className="admin-teams__field-label">Sort by</span>
              <select
                className="admin-teams__select"
                value={sortField}
                onChange={(e) => handleSortFieldChange(e.target.value as SortField)}
              >
                <option value="teamLoginId">Login ID</option>
                <option value="teamName">Team name</option>
                <option value="status">Status</option>
                <option value="createdAt">Created</option>
                <option value="updatedAt">Updated</option>
              </select>
            </label>

            <label className="admin-teams__field">
              <span className="admin-teams__field-label">Direction</span>
              <select
                className="admin-teams__select"
                value={sortDir}
                onChange={(e) => handleSortDirChange(e.target.value as SortDir)}
              >
                <option value="ASC">Ascending</option>
                <option value="DESC">Descending</option>
              </select>
            </label>

            <div className="admin-teams__filter-actions">
              <Button type="submit" variant="secondary" disabled={listLoading}>Apply</Button>
              <Button type="button" variant="ghost" onClick={handleClearSearch} disabled={listLoading && !appliedQuery && !queryInput}>
                Clear
              </Button>
            </div>
          </form>

          {listLoading ? (
            <div className="admin-teams__state">
              <LoadingIndicator label="Loading teams" />
            </div>
          ) : null}

          {!listLoading && listError ? (
            <div className="admin-teams__alert admin-teams__alert--error" role="alert">
              <p className="admin-teams__alert-title">Teams unavailable</p>
              <p className="admin-teams__alert-text">{listErrorMessage(listError)}</p>
              <div className="admin-teams__alert-actions">
                <Button type="button" variant="secondary" onClick={() => void loadTeams()}>Try again</Button>
              </div>
            </div>
          ) : null}

          {!listLoading && !listError && teams.length === 0 ? (
            <div className="admin-teams__empty" role="status">
              <p className="admin-teams__empty-title">No teams found</p>
              <p className="admin-teams__empty-text">
                {appliedQuery || statusFilter !== 'ALL'
                  ? 'No teams match the current search or filter. Adjust the filters to see more results.'
                  : 'No teams have been imported yet. Use the CSV import panel to add teams.'}
              </p>
            </div>
          ) : null}

          {!listLoading && !listError && teams.length > 0 ? (
            <div className="admin-teams__table-wrap">
              <table className="admin-teams__table">
                <thead>
                  <tr>
                    <th scope="col">Login ID</th>
                    <th scope="col">Team name</th>
                    <th scope="col">Status</th>
                    <th scope="col">Members</th>
                    <th scope="col">Updated</th>
                    <th scope="col">Details</th>
                  </tr>
                </thead>
                <tbody>
                  {teams.map((team) => {
                    const isSelected = team.teamId === selectedTeamId;
                    return (
                      <tr key={team.teamId} className={isSelected ? 'admin-teams__row admin-teams__row--selected' : 'admin-teams__row'}>
                        <td className="admin-teams__mono">{team.teamLoginId}</td>
                        <td>{team.teamName}</td>
                        <td>
                          <span className={statusBadgeClass(team.status)}>{team.status}</span>
                        </td>
                        <td>{team.memberCount}</td>
                        <td className="admin-teams__mono">{formatTimestamp(team.updatedAt)}</td>
                        <td>
                          <Button
                            type="button"
                            variant="ghost"
                            onClick={() => void loadTeamDetails(team.teamId)}
                            aria-label={`View details for ${team.teamName}`}
                          >
                            View
                          </Button>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          ) : null}

          {pageInfo ? (
            <div className="admin-teams__pagination" aria-label="Teams pagination">
              <p className="admin-teams__pagination-text">
                Page {pageInfo.number + 1} of {Math.max(pageInfo.totalPages, 1)}
              </p>
              <div className="admin-teams__pagination-actions">
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                  disabled={listLoading || pageInfo.first || page <= 0}
                >
                  Previous
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() => setPage((p) => p + 1)}
                  disabled={listLoading || pageInfo.last}
                >
                  Next
                </Button>
              </div>
            </div>
          ) : null}
        </Card>

        <Card className="admin-teams__panel admin-teams__panel--detail" aria-labelledby="team-details-title">
          <div className="admin-teams__panel-head">
            <div>
              <p className="admin-teams__label">Selection</p>
              <h2 id="team-details-title" className="admin-teams__panel-title">Team details</h2>
            </div>
          </div>

          {!selectedTeamId && !detailLoading && !detailError ? (
            <p className="admin-teams__muted">Select a team from the list to view its details.</p>
          ) : null}

          {detailLoading ? <LoadingIndicator label="Loading team details" /> : null}

          {!detailLoading && detailError ? (
            <div className="admin-teams__alert admin-teams__alert--error" role="alert">
              <p className="admin-teams__alert-title">Could not load team</p>
              <p className="admin-teams__alert-text">{detailErrorMessage(detailError)}</p>
            </div>
          ) : null}

          {!detailLoading && !detailError && selectedTeam ? (
            <>
              <dl className="admin-teams__details">
                <div className="admin-teams__detail">
                  <dt>Team name</dt>
                  <dd>{selectedTeam.teamName}</dd>
                </div>
                <div className="admin-teams__detail">
                  <dt>Login ID</dt>
                  <dd className="admin-teams__mono">{selectedTeam.teamLoginId}</dd>
                </div>
                <div className="admin-teams__detail">
                  <dt>Team ID</dt>
                  <dd className="admin-teams__mono">{selectedTeam.teamId}</dd>
                </div>
                <div className="admin-teams__detail">
                  <dt>Status</dt>
                  <dd><span className={statusBadgeClass(selectedTeam.status)}>{selectedTeam.status}</span></dd>
                </div>
                <div className="admin-teams__detail">
                  <dt>Registration reference</dt>
                  <dd>{selectedTeam.registrationReference || '-'}</dd>
                </div>
                <div className="admin-teams__detail">
                  <dt>Member count</dt>
                  <dd>{selectedTeam.memberCount}</dd>
                </div>
                <div className="admin-teams__detail">
                  <dt>Created</dt>
                  <dd className="admin-teams__mono">{formatTimestamp(selectedTeam.createdAt)}</dd>
                </div>
                <div className="admin-teams__detail">
                  <dt>Last updated</dt>
                  <dd className="admin-teams__mono">{formatTimestamp(selectedTeam.updatedAt)}</dd>
                </div>
              </dl>

              <div className="admin-teams__detail-actions" aria-label="Team actions">
                <p className="admin-teams__label">Team actions</p>
                <div className="admin-teams__action-row">
                  {selectedTeam.status === 'ACTIVE' ? (
                    <Button
                      type="button"
                      variant="secondary"
                      onClick={() => { setConfirmDeactivateOpen(true); setStatusActionError(null); setStatusActionSuccess(null); }}
                      disabled={statusActionLoading}
                    >
                      Deactivate team
                    </Button>
                  ) : (
                    <Button
                      type="button"
                      variant="secondary"
                      onClick={() => void handleActivate()}
                      loading={statusActionLoading}
                      disabled={statusActionLoading}
                    >
                      Activate team
                    </Button>
                  )}
                </div>

                {confirmDeactivateOpen && selectedTeam.status === 'ACTIVE' ? (
                  <div className="admin-teams__confirm" role="dialog" aria-label="Confirm deactivation">
                    <p className="admin-teams__confirm-title">Deactivate this team?</p>
                    <p className="admin-teams__muted">
                      This will prevent the team from signing in and will invalidate their existing sessions.
                    </p>
                    <div className="admin-teams__action-row">
                      <Button type="button" variant="secondary" onClick={() => void handleDeactivateConfirm()} loading={statusActionLoading} disabled={statusActionLoading}>
                        Confirm deactivation
                      </Button>
                      <Button type="button" variant="ghost" onClick={() => setConfirmDeactivateOpen(false)} disabled={statusActionLoading}>
                        Cancel
                      </Button>
                    </div>
                  </div>
                ) : null}

                {statusActionError ? (
                  <div className="admin-teams__alert admin-teams__alert--error" role="alert">
                    <p className="admin-teams__alert-title">Status update failed</p>
                    <p className="admin-teams__alert-text">{actionErrorMessage(statusActionError, 'status')}</p>
                  </div>
                ) : null}
                {statusActionSuccess ? (
                  <div className="admin-teams__alert admin-teams__alert--success" role="status">
                    <p className="admin-teams__alert-title">Status updated</p>
                    <p className="admin-teams__alert-text">{statusActionSuccess}</p>
                  </div>
                ) : null}
              </div>

              <div className="admin-teams__reset" aria-label="Reset team password">
                <p className="admin-teams__label">Reset password</p>
                <p className="admin-teams__muted">
                  Set a temporary password for this team. Existing team sessions will be invalidated after a successful reset.
                </p>
                <form className="admin-teams__reset-form" onSubmit={handlePasswordResetSubmit}>
                  <TextField
                    label="New temporary password"
                    name="newTemporaryPassword"
                    type="password"
                    value={resetNewPassword}
                    onChange={(e) => setResetNewPassword(e.target.value)}
                    error={resetFieldErrors.newPassword}
                    autoComplete="new-password"
                  />
                  <TextField
                    label="Confirm password"
                    name="confirmTemporaryPassword"
                    type="password"
                    value={resetConfirmPassword}
                    onChange={(e) => setResetConfirmPassword(e.target.value)}
                    error={resetFieldErrors.confirmPassword}
                    autoComplete="new-password"
                  />
                  <TextField
                    label="Reason"
                    name="resetReason"
                    value={resetReason}
                    onChange={(e) => setResetReason(e.target.value)}
                    error={resetFieldErrors.reason}
                    placeholder="Why is this reset needed?"
                  />
                  <div className="admin-teams__action-row">
                    <Button type="submit" loading={resetLoading} disabled={resetLoading}>
                      Reset password
                    </Button>
                  </div>
                </form>
                {resetError ? (
                  <div className="admin-teams__alert admin-teams__alert--error" role="alert">
                    <p className="admin-teams__alert-title">Password reset failed</p>
                    <p className="admin-teams__alert-text">{actionErrorMessage(resetError, 'password')}</p>
                  </div>
                ) : null}
                {resetSuccess ? (
                  <div className="admin-teams__alert admin-teams__alert--success" role="status">
                    <p className="admin-teams__alert-title">Password reset</p>
                    <p className="admin-teams__alert-text">{resetSuccess}</p>
                  </div>
                ) : null}
              </div>
            </>
          ) : null}

          <p className="admin-teams__note">
            Details are shown from the existing admin team API. Passwords and secrets are never displayed.
          </p>
        </Card>
      </div>

      <Card className="admin-teams__panel admin-teams__panel--import" aria-labelledby="team-import-title">
        <div className="admin-teams__panel-head">
          <div>
            <p className="admin-teams__label">Bulk onboarding</p>
            <h2 id="team-import-title" className="admin-teams__panel-title">CSV import</h2>
            <p className="admin-teams__panel-text">
              Upload a CSV file, review validation and duplicate checks in preview, then confirm to import.
              The same file is used for preview and confirmation.
            </p>
          </div>
        </div>

        <div className="admin-teams__import-controls">
          <label className="admin-teams__file-field">
            <span className="admin-teams__field-label">Team CSV file</span>
            <input
              ref={importFileInputRef}
              className="admin-teams__file-input"
              type="file"
              accept=".csv,text/csv"
              disabled={confirmLoading}
              onChange={(e) => handleFileChange(e.target.files?.[0] ?? null)}
              aria-label="Team CSV file"
            />
          </label>
          <div className="admin-teams__import-actions">
            <Button type="button" variant="secondary" onClick={() => void handlePreview()} loading={previewLoading} disabled={previewLoading || confirmLoading || !importFile}>
              Preview import
            </Button>
            <Button type="button" onClick={() => void handleConfirmImport()} loading={confirmLoading} disabled={!canConfirm}>
              Confirm import
            </Button>
          </div>
        </div>

        {importFile ? (
          <p className="admin-teams__file-meta">
            Selected file: <span className="admin-teams__mono">{importFile.name}</span> ({importFile.size} bytes)
          </p>
        ) : (
          <p className="admin-teams__muted">No file selected.</p>
        )}

        <div className="admin-teams__import-format">
          <p className="admin-teams__format-title">Expected CSV header</p>
          <p className="admin-teams__mono admin-teams__format-value">
            team_login_id, team_name, registration_reference, password, member_1_name, member_1_registration_reference, member_2_name, member_2_registration_reference, member_3_name, member_3_registration_reference
          </p>
          <p className="admin-teams__muted">
            One team per row. Third member is optional. Passwords are only used for import and are never shown back.
          </p>
        </div>

        {previewError ? (
          <div className="admin-teams__alert admin-teams__alert--error" role="alert">
            <p className="admin-teams__alert-title">Preview failed</p>
            <p className="admin-teams__alert-text">{importErrorMessage(previewError, 'preview')}</p>
          </div>
        ) : null}

        {confirmError ? (
          <div className="admin-teams__alert admin-teams__alert--error" role="alert">
            <p className="admin-teams__alert-title">Import could not be confirmed</p>
            <p className="admin-teams__alert-text">{importErrorMessage(confirmError, 'confirm')}</p>
          </div>
        ) : null}

        {confirmResult ? (
          <div className="admin-teams__alert admin-teams__alert--success" role="status">
            <p className="admin-teams__alert-title">Import completed</p>
            <p className="admin-teams__alert-text">
              {confirmResult.imported
                ? `Imported ${confirmResult.importedCount} team${confirmResult.importedCount === 1 ? '' : 's'} successfully.`
                : 'The import request completed, but no teams were reported as imported.'}
            </p>
          </div>
        ) : null}

        {preview ? (
          <div className="admin-teams__preview" aria-label="Import preview result">
            <div className="admin-teams__preview-summary">
              <div className="admin-teams__summary-item">
                <span className="admin-teams__summary-label">Preview status</span>
                <span className={preview.valid ? 'admin-teams__status admin-teams__status--active' : 'admin-teams__status admin-teams__status--inactive'}>
                  {preview.valid ? 'VALID' : 'INVALID'}
                </span>
              </div>
              <div className="admin-teams__summary-item">
                <span className="admin-teams__summary-label">Rows detected</span>
                <span className="admin-teams__summary-value">{preview.rowCount}</span>
              </div>
              <div className="admin-teams__summary-item">
                <span className="admin-teams__summary-label">Teams parsed</span>
                <span className="admin-teams__summary-value">{preview.teams.length}</span>
              </div>
              <div className="admin-teams__summary-item">
                <span className="admin-teams__summary-label">Errors</span>
                <span className="admin-teams__summary-value">{preview.errors.length}</span>
              </div>
              <div className="admin-teams__summary-item">
                <span className="admin-teams__summary-label">Preview token</span>
                <span className="admin-teams__summary-value">{preview.token ? 'Ready' : 'Not available'}</span>
              </div>
            </div>

            {preview.expiresAt ? (
              <p className="admin-teams__muted">Preview token expires at: <span className="admin-teams__mono">{formatTimestamp(preview.expiresAt)}</span></p>
            ) : null}

            {preview.errors.length > 0 ? (
              <div className="admin-teams__preview-errors">
                <h3 className="admin-teams__subheading">Row-level errors</h3>
                <ul className="admin-teams__error-list">
                  {preview.errors.map((error, index) => (
                    <li key={`${error.rowNumber ?? 'file'}-${error.field}-${index}`} className="admin-teams__error-item">
                      <span className="admin-teams__error-row">{rowLabel(error)}</span>
                      <span className="admin-teams__error-field">{error.field}</span>
                      <span className="admin-teams__error-message">{error.message}</span>
                    </li>
                  ))}
                </ul>
              </div>
            ) : (
              <p className="admin-teams__muted">No row-level errors were reported by the preview.</p>
            )}

            {preview.teams.length > 0 ? (
              <div className="admin-teams__preview-teams">
                <h3 className="admin-teams__subheading">Previewed teams</h3>
                <div className="admin-teams__table-wrap">
                  <table className="admin-teams__table">
                    <thead>
                      <tr>
                        <th scope="col">Login ID</th>
                        <th scope="col">Team name</th>
                        <th scope="col">Registration ref</th>
                        <th scope="col">Members</th>
                      </tr>
                    </thead>
                    <tbody>
                      {preview.teams.map((team) => (
                        <tr key={`${team.teamLoginId}-${team.teamName}`} className="admin-teams__row">
                          <td className="admin-teams__mono">{team.teamLoginId}</td>
                          <td>{team.teamName}</td>
                          <td>{team.registrationReference || '-'}</td>
                          <td>
                            <ul className="admin-teams__member-list">
                              {team.members.map((member, index) => (
                                <li key={`${team.teamLoginId}-member-${index}`}>
                                  {member.memberName}
                                  {member.memberRegistrationReference ? (
                                    <span className="admin-teams__muted"> ({member.memberRegistrationReference})</span>
                                  ) : null}
                                </li>
                              ))}
                            </ul>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            ) : null}

            {!preview.valid ? (
              <p className="admin-teams__muted" role="status">
                Fix the reported errors in the CSV file and preview again. Import confirmation is available only for a valid preview.
              </p>
            ) : null}
          </div>
        ) : null}
      </Card>

      {confirmBulkDeleteOpen ? (
        <div className="admin-teams__confirm" role="dialog" aria-label="Confirm bulk deletion of eligible teams">
          <p className="admin-teams__confirm-title">Delete eligible teams on this page?</p>
          {bulkDeleteLoading ? (
            <LoadingIndicator label="Deleting teams" />
          ) : null}
          {!bulkDeleteLoading && bulkDeletePreview ? (
            <>
              <p className="admin-teams__muted">
                {bulkDeletePreview.eligibleCount} team{bulkDeletePreview.eligibleCount === 1 ? '' : 's'} will be deleted.
              </p>
              {bulkDeletePreview.protectedCount > 0 ? (
                <p className="admin-teams__muted">
                  {bulkDeletePreview.protectedCount} team{bulkDeletePreview.protectedCount === 1 ? '' : 's'} linked to competitions and will be kept.
                </p>
              ) : (
                <p className="admin-teams__muted">
                  All {bulkDeletePreview.eligibleCount} displayed team{bulkDeletePreview.eligibleCount === 1 ? '' : 's'} are eligible for deletion.
                </p>
              )}
              {bulkDeletePreview.protectedTeams.length > 0 ? (
                <>
                  <p className="admin-teams__muted">Protected teams (kept):</p>
                  <ul className="admin-teams__error-list">
                    {bulkDeletePreview.protectedTeams.map((team) => (
                      <li key={team.teamId}>
                        {team.teamName} ({team.teamLoginId})
                      </li>
                    ))}
                  </ul>
                </>
              ) : null}
              <label className="admin-teams__muted" htmlFor="bulk-delete-confirmation">
                Type <strong>"DELETE"</strong> to confirm:
              </label>
              <input
                id="bulk-delete-confirmation"
                value={bulkDeleteConfirmation}
                onChange={(e) => setBulkDeleteConfirmation(e.target.value)}
                autoComplete="off"
              />
              {bulkDeleteError ? (
                <div className="admin-teams__alert admin-teams__alert--error" role="alert">
                  <p className="admin-teams__alert-text">
                    {bulkDeleteError.message || 'Bulk deletion failed. Please retry.'}
                  </p>
                </div>
              ) : null}
              <div className="admin-teams__action-row">
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() => setConfirmBulkDeleteOpen(false)}
                  disabled={bulkDeleteLoading}
                >
                  Cancel
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() => void handleConfirmBulkDelete()}
                  loading={bulkDeleteLoading}
                  disabled={
                    bulkDeleteLoading
                    || bulkDeleteConfirmation !== 'DELETE'
                    || bulkDeletePreview === null
                  }
                >
                  Delete eligible teams
                </Button>
              </div>
            </>
          ) : null}
        </div>
      ) : null}

    </div>
  );
}