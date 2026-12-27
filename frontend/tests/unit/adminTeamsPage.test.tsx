import * as React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import {
  confirmTeamImport,
  deleteEligibleTeams,
  getAdminTeam,
  listAdminTeams,
  previewDeleteEligibleTeams,
  previewTeamImport,
  resetAdminTeamPassword,
  updateAdminTeamStatus,
} from '../../src/api/adminApi';
import { AdminTeamsPage } from '../../src/pages/admin/AdminTeamsPage';
import type {
  BulkTeamDeleteOutcome,
  TeamDto,
  TeamImportPreviewResponse,
  TeamListResponse,
} from '../../src/types/api';

vi.mock('../../src/api/adminApi', () => ({
  listAdminTeams: vi.fn(),
  getAdminTeam: vi.fn(),
  previewTeamImport: vi.fn(),
  confirmTeamImport: vi.fn(),
  resetAdminTeamPassword: vi.fn(),
  updateAdminTeamStatus: vi.fn(),
  previewDeleteEligibleTeams: vi.fn(),
  deleteEligibleTeams: vi.fn(),
}));

const teamA: TeamDto = {
  teamId: 'team-1',
  teamLoginId: 'alpha01',
  teamName: 'Alpha',
  registrationReference: 'REG-001',
  status: 'ACTIVE',
  memberCount: 3,
  createdAt: '2026-12-01T10:00:00Z',
  updatedAt: '2026-12-02T10:00:00Z',
};

const teamB: TeamDto = {
  teamId: 'team-2',
  teamLoginId: 'beta01',
  teamName: 'Beta',
  registrationReference: null,
  status: 'INACTIVE',
  memberCount: 2,
  createdAt: '2026-12-01T11:00:00Z',
  updatedAt: '2026-12-02T11:00:00Z',
};

const listResponse: TeamListResponse = {
  content: [teamA, teamB],
  page: { number: 0, size: 20, totalElements: 2, totalPages: 1, first: true, last: true, empty: false },
};

function makeFile(name = 'teams.csv'): File {
  return new File(['team_login_id,team_name\nalpha01,Alpha'], name, { type: 'text/csv' });
}

function detailPanel() {
  return screen.getByRole('region', { name: 'Team details' });
}

describe('AdminTeamsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(listAdminTeams).mockResolvedValue(listResponse);
    vi.mocked(getAdminTeam).mockResolvedValue(teamA);
  });

  it('loads and renders the team list', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);

    expect(screen.getByText('Loading teams')).toBeInTheDocument();
    expect(await screen.findByText('Alpha')).toBeInTheDocument();
    expect(screen.getByText('Beta')).toBeInTheDocument();
    expect(screen.getByText('alpha01')).toBeInTheDocument();
    expect(screen.getByText('2 total')).toBeInTheDocument();
    expect(listAdminTeams).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      q: undefined,
      status: undefined,
      sort: 'teamLoginId',
      sortDir: 'ASC',
    });
  });

  it('applies search and status filter', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.change(screen.getByLabelText('Search teams'), { target: { value: 'alp' } });
    fireEvent.change(screen.getByLabelText('Status'), { target: { value: 'ACTIVE' } });
    const form = screen.getByRole('button', { name: 'Apply' }).closest('form');
    expect(form).not.toBeNull();
    fireEvent.submit(form!);

    await waitFor(() => {
      expect(listAdminTeams).toHaveBeenCalledWith({
        page: 0,
        size: 20,
        q: 'alp',
        status: 'ACTIVE',
        sort: 'teamLoginId',
        sortDir: 'ASC',
      });
    });
  });

  it('shows team details when View is clicked', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));

    expect(await screen.findByText('Team details')).toBeInTheDocument();
    await waitFor(() => {
      expect(getAdminTeam).toHaveBeenCalledWith('team-1');
    });
    expect(await screen.findByText('REG-001')).toBeInTheDocument();
    expect(screen.getByText('team-1')).toBeInTheDocument();
    expect(within(detailPanel()).getByText('ACTIVE')).toBeInTheDocument();
  });

  it('shows row-level validation errors and duplicate detection from preview', async () => {
    const preview: TeamImportPreviewResponse = {
      fileHash: 'hash-1',
      token: null,
      expiresAt: null,
      rowCount: 2,
      valid: false,
      teams: [],
      errors: [
        { rowNumber: 2, field: 'team_login_id', message: 'Duplicate team login ID: alpha01' },
        { rowNumber: 3, field: 'member_1_name', message: 'Team must have 2 to 3 members: first member name must not be blank' },
        { rowNumber: null, field: 'file', message: 'CSV file must not be empty' },
      ],
    };
    vi.mocked(previewTeamImport).mockResolvedValue(preview);

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    const fileInput = screen.getByLabelText('Team CSV file');
    fireEvent.change(fileInput, { target: { files: [makeFile()] } });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));

    expect(await screen.findByText('Row-level errors')).toBeInTheDocument();
    expect(screen.getByText('Duplicate team login ID: alpha01')).toBeInTheDocument();
    expect(screen.getByText('Team must have 2 to 3 members: first member name must not be blank')).toBeInTheDocument();
    expect(screen.getByText('CSV file must not be empty')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
  });

  it('confirms a valid preview and refreshes the list', async () => {
    const preview: TeamImportPreviewResponse = {
      fileHash: 'hash-2',
      token: 'preview-token',
      expiresAt: '2026-12-09T12:00:00Z',
      rowCount: 1,
      valid: true,
      teams: [
        {
          teamLoginId: 'gamma01',
          teamName: 'Gamma',
          registrationReference: 'REG-003',
          members: [
            { memberName: 'Ana', memberRegistrationReference: 'M-1' },
            { memberName: 'Ben', memberRegistrationReference: null },
          ],
        },
      ],
      errors: [],
    };
    vi.mocked(previewTeamImport).mockResolvedValue(preview);
    vi.mocked(confirmTeamImport).mockResolvedValue({ imported: true, importedCount: 1 });

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    const file = makeFile('gamma.csv');
    fireEvent.change(screen.getByLabelText('Team CSV file'), { target: { files: [file] } });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));

    expect(await screen.findByText('Previewed teams')).toBeInTheDocument();
    expect(screen.getByText('gamma01')).toBeInTheDocument();
    expect(screen.getByText('Ana')).toBeInTheDocument();
    const confirmButton = screen.getByRole('button', { name: 'Confirm import' });
    expect(confirmButton).toBeEnabled();

    fireEvent.click(confirmButton);

    await waitFor(() => {
      expect(confirmTeamImport).toHaveBeenCalledWith(file, 'preview-token');
    });
    expect(await screen.findByText('Import completed')).toBeInTheDocument();
    expect(screen.getByText('Imported 1 team successfully.')).toBeInTheDocument();
    // initial load + refresh after import
    await waitFor(() => {
      expect(listAdminTeams).toHaveBeenCalledTimes(2);
    });
  });

  it('shows confirm conflict error when import conflicts with existing data', async () => {
    const preview: TeamImportPreviewResponse = {
      fileHash: 'hash-3',
      token: 'preview-token',
      expiresAt: '2026-12-09T12:00:00Z',
      rowCount: 1,
      valid: true,
      teams: [{ teamLoginId: 'alpha01', teamName: 'Alpha', registrationReference: null, members: [{ memberName: 'A', memberRegistrationReference: null }, { memberName: 'B', memberRegistrationReference: null }] }],
      errors: [],
    };
    vi.mocked(previewTeamImport).mockResolvedValue(preview);
    vi.mocked(confirmTeamImport).mockRejectedValue(
      new ApiRequestError({ status: 409, code: 'CONFLICT', message: 'Import conflicts with existing team data', kind: 'http' }),
    );

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.change(screen.getByLabelText('Team CSV file'), { target: { files: [makeFile()] } });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await screen.findByText('Previewed teams');
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));

    expect(await screen.findByText('Import could not be confirmed')).toBeInTheDocument();
    expect(screen.getByText('Import conflicts with existing team data')).toBeInTheDocument();
  });

  it('discards a stale preview response after a different file is selected', async () => {
    let resolveFirst!: (value: TeamImportPreviewResponse) => void;
    const firstPreview = new Promise<TeamImportPreviewResponse>((resolve) => { resolveFirst = resolve; });
    vi.mocked(previewTeamImport).mockReturnValue(firstPreview);

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    const fileInput = screen.getByLabelText('Team CSV file');
    fireEvent.change(fileInput, { target: { files: [makeFile('first.csv')] } });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(previewTeamImport).toHaveBeenCalledWith(expect.objectContaining({ name: 'first.csv' })));

    fireEvent.change(fileInput, { target: { files: [makeFile('second.csv')] } });
    resolveFirst({
      fileHash: 'hash-stale',
      token: 'stale-preview-token',
      expiresAt: '2026-12-09T12:00:00Z',
      rowCount: 1,
      valid: true,
      teams: [{ teamLoginId: 'stale01', teamName: 'Stale', registrationReference: null, members: [{ memberName: 'A', memberRegistrationReference: null }, { memberName: 'B', memberRegistrationReference: null }] }],
      errors: [],
    });
    await new Promise((resolve) => { setTimeout(resolve, 0); });

    expect(screen.queryByText('Previewed teams')).not.toBeInTheDocument();
    expect(document.body.textContent).not.toContain('stale01');
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();
  });

  it('expired/stale preview token shows a clear re-preview message and requires a fresh preview', async () => {
    const preview: TeamImportPreviewResponse = {
      fileHash: 'hash-token',
      token: 'expired-token',
      expiresAt: '2026-12-09T12:00:00Z',
      rowCount: 1,
      valid: true,
      teams: [{ teamLoginId: 'gamma01', teamName: 'Gamma', registrationReference: null, members: [{ memberName: 'A', memberRegistrationReference: null }, { memberName: 'B', memberRegistrationReference: null }] }],
      errors: [],
    };
    vi.mocked(previewTeamImport)
      .mockResolvedValueOnce(preview)
      .mockResolvedValueOnce({ ...preview, token: 'fresh-token' });
    vi.mocked(confirmTeamImport)
      .mockRejectedValueOnce(new ApiRequestError({
        status: 400,
        code: 'INVALID_PREVIEW_TOKEN',
        message: 'This preview is no longer valid or has expired. Preview the file again, then confirm the new preview.',
        kind: 'http',
      }))
      .mockResolvedValueOnce({ imported: true, importedCount: 1 });

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    const file = makeFile('gamma.csv');
    const fileInput = screen.getByLabelText('Team CSV file');
    fireEvent.change(fileInput, { target: { files: [file] } });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    expect(await screen.findByText('Previewed teams')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));

    expect(await screen.findByText('Import could not be confirmed')).toBeInTheDocument();
    expect(screen.getByText(/Preview the CSV file again/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm import' })).toBeDisabled();

    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm import' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: 'Confirm import' }));
    await waitFor(() => expect(confirmTeamImport).toHaveBeenLastCalledWith(file, 'fresh-token'));
  });

  it('prevents a rapid double-click from sending two team confirmations', async () => {
    const preview: TeamImportPreviewResponse = {
      fileHash: 'hash-double',
      token: 'single-use-token',
      expiresAt: '2026-12-09T12:00:00Z',
      rowCount: 1,
      valid: true,
      teams: [{ teamLoginId: 'delta01', teamName: 'Delta', registrationReference: null, members: [{ memberName: 'A', memberRegistrationReference: null }, { memberName: 'B', memberRegistrationReference: null }] }],
      errors: [],
    };
    vi.mocked(previewTeamImport).mockResolvedValue(preview);
    let resolveConfirm!: (value: Awaited<ReturnType<typeof confirmTeamImport>>) => void;
    vi.mocked(confirmTeamImport).mockReturnValue(new Promise((resolve) => { resolveConfirm = resolve; }));

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');
    fireEvent.change(screen.getByLabelText('Team CSV file'), { target: { files: [makeFile('delta.csv')] } });
    fireEvent.click(screen.getByRole('button', { name: 'Preview import' }));
    await screen.findByText('Previewed teams');

    const confirmButton = screen.getByRole('button', { name: 'Confirm import' });
    fireEvent.click(confirmButton);
    fireEvent.click(confirmButton);
    expect(confirmTeamImport).toHaveBeenCalledTimes(1);

    resolveConfirm({ imported: true, importedCount: 1 });
    expect(await screen.findByText('Import completed')).toBeInTheDocument();
  });

  it('shows a list error and retries', async () => {
    vi.mocked(listAdminTeams)
      .mockRejectedValueOnce(new ApiRequestError({ status: 503, code: 'UNAVAILABLE', message: 'nope', kind: 'http' }))
      .mockResolvedValueOnce(listResponse);

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    expect(await screen.findByText('Teams unavailable')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Alpha')).toBeInTheDocument();
  });

  it('activates team via the action button', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Beta');

    vi.mocked(getAdminTeam).mockResolvedValueOnce({ ...teamB, status: 'INACTIVE' });
    vi.mocked(updateAdminTeamStatus).mockResolvedValueOnce({ ...teamB, status: 'ACTIVE' });

    fireEvent.click(screen.getByRole('button', { name: 'View details for Beta' }));
    await screen.findByText('Team details');

    expect(screen.getByRole('button', { name: 'Activate team' })).toBeEnabled();

    fireEvent.click(screen.getByRole('button', { name: 'Activate team' }));

    await waitFor(() => {
      expect(updateAdminTeamStatus).toHaveBeenCalledWith('team-2', 'ACTIVE');
    });
    expect(await screen.findByText('Status updated')).toBeInTheDocument();
    expect(screen.getByText('Team activated.')).toBeInTheDocument();
    expect(within(detailPanel()).getByText('ACTIVE')).toBeInTheDocument();
    await waitFor(() => {
      expect(listAdminTeams).toHaveBeenCalledTimes(2);
    });
  });

  it('deactivates team via the action button and confirmation', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    vi.mocked(updateAdminTeamStatus).mockResolvedValueOnce({ ...teamA, status: 'INACTIVE' });

    expect(screen.getByRole('button', { name: 'Deactivate team' })).toBeEnabled();

    fireEvent.click(screen.getByRole('button', { name: 'Deactivate team' }));

    expect(screen.getByRole('dialog')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Confirm deactivation' }));

    await waitFor(() => {
      expect(updateAdminTeamStatus).toHaveBeenCalledWith('team-1', 'INACTIVE');
    });

    expect(await screen.findByText('Status updated')).toBeInTheDocument();
    expect(screen.getByText('Team deactivated. Existing team sessions were invalidated.')).toBeInTheDocument();
    expect(within(detailPanel()).getByText('INACTIVE')).toBeInTheDocument();
    await waitFor(() => {
      expect(listAdminTeams).toHaveBeenCalledTimes(2);
    });
  });

  it('displays the deactivation confirmation dialog', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    fireEvent.click(screen.getByRole('button', { name: 'Deactivate team' }));

    expect(screen.getByRole('dialog')).toBeInTheDocument();
    expect(screen.getByText(/This will prevent the team from signing in/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Confirm deactivation' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeEnabled();
  });

  it('resets password form with validation', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    fireEvent.change(screen.getByLabelText('New temporary password'), { target: { value: 'Pass123!' } });
    fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'Pass123!' } });
    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: 'Compromised credentials' } });

    vi.mocked(resetAdminTeamPassword).mockResolvedValueOnce({ teamId: 'team-1', status: 'PASSWORD_RESET', resetAt: '2026-01-01T00:00:00Z' } as const);

    fireEvent.click(screen.getByRole('button', { name: 'Reset password' }));

    await waitFor(() => {
      expect(resetAdminTeamPassword).toHaveBeenCalledWith('team-1', {
        newTemporaryPassword: 'Pass123!',
        reason: 'Compromised credentials',
      });
    });
    expect(screen.getByLabelText('New temporary password')).toHaveValue('');
    expect(screen.getByLabelText('Confirm password')).toHaveValue('');
    expect(screen.getByLabelText('Reason')).toHaveValue('');
    await waitFor(() => {
      expect(listAdminTeams).toHaveBeenCalledTimes(2);
    });
    expect(getAdminTeam).toHaveBeenLastCalledWith('team-1');
  });

  it('validates password confirmation in reset form', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    fireEvent.change(screen.getByLabelText('New temporary password'), { target: { value: 'Pass123!' } });
    fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'Different123' } });
    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: 'Test reset' } });

    fireEvent.click(screen.getByRole('button', { name: 'Reset password' }));

    expect(await screen.findByText('Passwords do not match.')).toBeInTheDocument();
  });

  it('validates required fields in password reset', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    fireEvent.click(screen.getByRole('button', { name: 'Reset password' }));

    expect(await screen.findByText('New temporary password is required.')).toBeInTheDocument();
    expect(screen.getByText('Please confirm the new temporary password.')).toBeInTheDocument();
    expect(screen.getByText('Reason is required.')).toBeInTheDocument();
  });

  it('clears password fields after successful reset', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    vi.mocked(resetAdminTeamPassword).mockResolvedValueOnce({ teamId: 'team-1', status: 'PASSWORD_RESET', resetAt: '2026-01-01T00:00:00Z' } as const);

    fireEvent.change(screen.getByLabelText('New temporary password'), { target: { value: 'Pass123!' } });
    fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'Pass123!' } });
    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: 'Security reset' } });
    fireEvent.click(screen.getByRole('button', { name: 'Reset password' }));

    await waitFor(() => {
      expect(resetAdminTeamPassword).toHaveBeenCalledWith('team-1', {
        newTemporaryPassword: 'Pass123!',
        reason: 'Security reset',
      });
    });
    // The component clears the password fields only after the reset promise
    // resolves, so assert the cleared values once the state update has flushed.
    await waitFor(() => {
      expect(screen.getByLabelText('New temporary password')).toHaveValue('');
      expect(screen.getByLabelText('Confirm password')).toHaveValue('');
      expect(screen.getByLabelText('Reason')).toHaveValue('');
    });
  });

  it('resets password and refreshes selected team details', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    vi.mocked(resetAdminTeamPassword).mockResolvedValueOnce({ teamId: 'team-1', status: 'PASSWORD_RESET', resetAt: '2026-01-01T00:00:00Z' } as const);

    fireEvent.change(screen.getByLabelText('New temporary password'), { target: { value: 'Pass123!' } });
    fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'Pass123!' } });
    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: 'Scheduled rotation' } });

    fireEvent.click(screen.getByRole('button', { name: 'Reset password' }));

    await waitFor(() => {
      expect(resetAdminTeamPassword).toHaveBeenCalledWith('team-1', {
        newTemporaryPassword: 'Pass123!',
        reason: 'Scheduled rotation',
      });
    });
    await waitFor(() => {
      expect(listAdminTeams).toHaveBeenCalledTimes(2);
    });
    expect(getAdminTeam).toHaveBeenLastCalledWith('team-1');
    expect(await screen.findByText('Password reset completed. Existing team sessions were invalidated.')).toBeInTheDocument();
  });

  it('detects inactive-account API response', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    vi.mocked(getAdminTeam).mockResolvedValueOnce({ ...teamA, status: 'INACTIVE' });

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    expect(within(detailPanel()).getByText('INACTIVE')).toBeInTheDocument();
  });

  it('requires reason for password reset', async () => {
    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'View details for Alpha' }));
    await screen.findByText('Team details');

    fireEvent.change(screen.getByLabelText('New temporary password'), { target: { value: 'Pass123!' } });
    fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'Pass123!' } });

    fireEvent.click(screen.getByRole('button', { name: 'Reset password' }));

    expect(await screen.findByText('Reason is required.')).toBeInTheDocument();
  });

  it('opens the confirmation dialog and shows eligible/protected counts after a successful preview', async () => {
    const preview: BulkTeamDeleteOutcome = {
      eligibleCount: 1,
      protectedCount: 1,
      protectedTeams: [{ teamId: 'team-2', teamLoginId: 'beta01', teamName: 'Beta' }],
    };
    vi.mocked(previewDeleteEligibleTeams).mockResolvedValue(preview);
    vi.mocked(deleteEligibleTeams).mockResolvedValue(preview);

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'Delete Eligible Teams on This Page' }));

    // A successful preview opens the confirmation dialog.
    const dialog = await screen.findByRole('dialog', {
      name: /confirm bulk deletion of eligible teams/i,
    });
    expect(dialog).toBeInTheDocument();

    // Eligible and protected counts are displayed.
    expect(screen.getByText('1 team will be deleted.')).toBeInTheDocument();
    expect(screen.getByText('1 team linked to competitions and will be kept.')).toBeInTheDocument();
    expect(screen.getByText('Protected teams (kept):')).toBeInTheDocument();
    expect(screen.getByText('Beta (beta01)')).toBeInTheDocument();
  });

  it('shows a preview error outside the dialog and never opens the confirmation dialog on preview failure', async () => {
    vi.mocked(previewDeleteEligibleTeams).mockRejectedValueOnce(
      new ApiRequestError({ status: 503, code: 'UNAVAILABLE', message: 'Team service unavailable', kind: 'http' }),
    );

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'Delete Eligible Teams on This Page' }));

    // The dialog stays closed when the preview fails.
    expect(screen.queryByRole('dialog', { name: /confirm bulk deletion/i })).not.toBeInTheDocument();

    // The error is visible outside the dialog.
    expect(await screen.findByText(/Bulk deletion preview failed/)).toBeInTheDocument();
    expect(screen.getByText('Team service unavailable')).toBeInTheDocument();

    // Deletion is not attempted without a valid preview.
    expect(deleteEligibleTeams).not.toHaveBeenCalled();
  });

  it('keeps the confirmation button disabled until DELETE is typed', async () => {
    const preview: BulkTeamDeleteOutcome = {
      eligibleCount: 2,
      protectedCount: 0,
      protectedTeams: [],
    };
    vi.mocked(previewDeleteEligibleTeams).mockResolvedValue(preview);
    vi.mocked(deleteEligibleTeams).mockResolvedValue(preview);

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'Delete Eligible Teams on This Page' }));
    await screen.findByRole('dialog', { name: /confirm bulk deletion of eligible teams/i });

    const confirmationInput = screen.getByRole('textbox', { name: /to confirm:/ });
    const deleteButton = () => screen.getByRole('button', { name: 'Delete eligible teams' });

    expect(deleteButton()).toBeDisabled();

    fireEvent.change(confirmationInput, { target: { value: 'DELET' } });
    expect(deleteButton()).toBeDisabled();

    // Exact text "DELETE" enables confirmation.
    fireEvent.change(confirmationInput, { target: { value: 'DELETE' } });
    expect(deleteButton()).toBeEnabled();
  });

  it('calls deleteEligibleTeams with the displayed team IDs when confirmed', async () => {
    const preview: BulkTeamDeleteOutcome = {
      eligibleCount: 2,
      protectedCount: 0,
      protectedTeams: [],
    };
    vi.mocked(previewDeleteEligibleTeams).mockResolvedValue(preview);
    vi.mocked(deleteEligibleTeams).mockResolvedValue(preview);

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'Delete Eligible Teams on This Page' }));
    await screen.findByRole('dialog', { name: /confirm bulk deletion of eligible teams/i });

    fireEvent.change(screen.getByRole('textbox', { name: /to confirm:/ }), { target: { value: 'DELETE' } });
    fireEvent.click(screen.getByRole('button', { name: 'Delete eligible teams' }));

    await waitFor(() => {
      expect(deleteEligibleTeams).toHaveBeenCalledWith(['team-1', 'team-2']);
    });
  });

  it('displays the deletion result and refreshes the team list after a successful deletion', async () => {
    const preview: BulkTeamDeleteOutcome = {
      eligibleCount: 1,
      protectedCount: 0,
      protectedTeams: [],
    };
    const result: BulkTeamDeleteOutcome = { ...preview, eligibleCount: 1 };
    vi.mocked(previewDeleteEligibleTeams).mockResolvedValue(preview);
    vi.mocked(deleteEligibleTeams).mockResolvedValue(result);

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await screen.findByText('Alpha');

    fireEvent.click(screen.getByRole('button', { name: 'Delete Eligible Teams on This Page' }));
    await screen.findByRole('dialog', { name: /confirm bulk deletion of eligible teams/i });

    fireEvent.change(screen.getByRole('textbox', { name: /to confirm:/ }), { target: { value: 'DELETE' } });
    fireEvent.click(screen.getByRole('button', { name: 'Delete eligible teams' }));

    await waitFor(() => {
      expect(deleteEligibleTeams).toHaveBeenCalledWith(['team-1', 'team-2']);
    });

    // Successful deletion displays the result.
    expect(await screen.findByText('Bulk deletion complete')).toBeInTheDocument();
    expect(screen.getByText(/Deleted 1 team\./)).toBeInTheDocument();
    expect(screen.getByText(/0 teams linked to competitions and will be kept\./)).toBeInTheDocument();

    // The team list is refreshed after deletion.
    await waitFor(() => {
      expect(listAdminTeams).toHaveBeenCalledTimes(2);
    });
  });

  it('disables bulk delete when no teams are displayed', async () => {
    vi.mocked(listAdminTeams).mockResolvedValueOnce({
      content: [],
      page: { number: 0, size: 20, totalElements: 0, totalPages: 0, first: true, last: true, empty: true },
    });

    render(<MemoryRouter><AdminTeamsPage /></MemoryRouter>);
    await waitFor(() => expect(screen.getByText('No teams found')).toBeInTheDocument());

    expect(screen.getByRole('button', { name: 'Delete Eligible Teams on This Page' })).toBeDisabled();
  });
});
