import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { CompetitionCreationWizard } from '../../src/components/admin/CompetitionCreationWizard';
import { confirmTeamImport, listAdminTeams, previewTeamImport } from '../../src/api/adminApi';
import { createCompetition } from '../../src/api/competitionApi';
import type { TeamDto } from '../../src/types/api';

vi.mock('../../src/api/adminApi', () => ({
  listAdminTeams: vi.fn(),
  previewTeamImport: vi.fn(),
  confirmTeamImport: vi.fn(),
}));
vi.mock('../../src/api/competitionApi', () => ({ createCompetition: vi.fn() }));

function team(id: string, name: string): TeamDto {
  return {
    teamId: id,
    teamLoginId: `login-${id}`,
    teamName: name,
    registrationReference: null,
    status: 'ACTIVE',
    memberCount: 2,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
  };
}

describe('CompetitionCreationWizard', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(listAdminTeams).mockResolvedValue({ content: [team('t1', 'Alpha'), team('t2', 'Beta'), team('t3', 'Gamma')], page: { number: 0, size: 500, totalElements: 3, totalPages: 1, first: true, last: true, empty: false } });
    vi.mocked(createCompetition).mockResolvedValue({ competitionId: 'c2', name: 'Cup 2', status: 'NOT_STARTED', roundCount: 4 });
  });

  it('renders a clear 3-step workflow; no Activate/Deactivate; no questions import or round-wise assignment', async () => {
    render(<CompetitionCreationWizard onCreated={vi.fn()} />);
    expect(screen.getByRole('heading', { name: 'Create new competition' })).toBeInTheDocument();
    expect(screen.getByText(/Nothing from previous competitions is reused automatically/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Activate|Deactivate/i })).not.toBeInTheDocument();
    expect(screen.getByText('Details')).toBeInTheDocument();
    expect(screen.getByText('Teams')).toBeInTheDocument();
    expect(screen.getByText('Review & Create')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Import questions/ })).not.toBeInTheDocument();
    expect(screen.queryByText(/Round-wise assignments/)).not.toBeInTheDocument();
  });

  it('existing-only team selection + subset + final review + confirm creation without questions', async () => {
    const onCreated = vi.fn();
    render(<CompetitionCreationWizard onCreated={onCreated} />);
    await waitFor(() => expect(listAdminTeams).toHaveBeenCalled());
    expect(listAdminTeams).toHaveBeenCalledWith({
      size: 500,
      status: 'ACTIVE',
      sort: 'teamName',
      sortDir: 'ASC',
    });

    fireEvent.change(screen.getByLabelText('Competition name'), { target: { value: 'Cup 2' } });
    fireEvent.click(screen.getByRole('button', { name: 'Next' })); // teams

    // Select ONLY a subset of existing teams; no auto-enroll.
    fireEvent.click(await screen.findByRole('checkbox', { name: 'Select team Alpha' }));
    expect(screen.getByRole('checkbox', { name: 'Select team Beta' })).not.toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Select team Gamma' })).not.toBeChecked();
    fireEvent.click(screen.getByRole('button', { name: 'Next' })); // review

    expect(screen.getByText('Final review')).toBeInTheDocument();
    expect(screen.getByText('Cup 2')).toBeInTheDocument();
    expect(screen.getByText('Selected existing teams')).toBeInTheDocument();
    expect(screen.getByText('Alpha')).toBeInTheDocument();
    expect(screen.queryByText(/Beta.*Gamma/)).not.toBeInTheDocument();
    expect(screen.getByText('Newly imported teams')).toBeInTheDocument();
    expect(screen.getByText('Questions')).toBeInTheDocument();
    expect(screen.getByText(/No validation errors\. Ready to create\./i)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Confirm & create competition' }));

    await waitFor(() => expect(createCompetition).toHaveBeenCalled());
    const payload = vi.mocked(createCompetition).mock.calls[0][0];
    expect(payload.name).toBe('Cup 2');
    expect(payload.teamIds).toEqual(['t1']); // only chosen subset; no duplicates
    expect(payload.questionAssignments).toBeUndefined(); // questions are imported later, not assigned here
    await waitFor(() => expect(onCreated).toHaveBeenCalledWith('Cup 2', 4));
  });

  it('disables Next on Details until a valid competition name is entered', async () => {
    render(<CompetitionCreationWizard onCreated={vi.fn()} />);
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();
    fireEvent.change(screen.getByLabelText('Competition name'), { target: { value: 'Cup 2' } });
    expect(screen.getByRole('button', { name: 'Next' })).toBeEnabled();
  });

  it('supports combined existing + newly imported teams via CSV while preventing duplicates', async () => {
    vi.mocked(previewTeamImport).mockResolvedValue({
      fileHash: 'h', token: 'tok', expiresAt: null, rowCount: 1, valid: true, teams: [], errors: [],
    });
    vi.mocked(confirmTeamImport).mockResolvedValue({
      imported: true, importedCount: 1,
      importedTeams: [{ teamId: 'new-t', teamLoginId: 'new-login', teamName: 'New Team', registrationReference: null }],
    });
    render(<CompetitionCreationWizard onCreated={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('Competition name'), { target: { value: 'Combo' } });
    fireEvent.click(screen.getByRole('button', { name: 'Next' })); // teams
    fireEvent.click(await screen.findByRole('checkbox', { name: 'Select team Alpha' })); // existing + new
    const file = new File(['team_login_id,team_name'], 'teams.csv', { type: 'text/csv' });
    fireEvent.change(screen.getByLabelText('Import teams CSV'), { target: { files: [file] } });
    fireEvent.click(screen.getByRole('button', { name: 'Import teams' }));

    expect(await screen.findByText(/Imported 1 team/i)).toBeInTheDocument();
    expect(screen.getByText(/newly imported/i)).toBeInTheDocument();
    // Existing checked + newly imported are both kept; duplicate render suppressed.
    expect(screen.getByRole('checkbox', { name: 'Select team Alpha' })).toBeChecked();
  });
});
