import { apiRequest } from './httpClient';
import type {
  BulkTeamDeleteOutcome,
  TeamDto,
  TeamImportConfirmResponse,
  TeamImportPreviewResponse,
  TeamListResponse,
  TeamPasswordResetRequest,
  TeamPasswordResetResponse,
  TeamStatus,
} from '../types/api';

const ADMIN_TEAMS_PATH = '/v1/admin/teams';

export interface AdminTeamListParams {
  page?: number;
  size?: number;
  q?: string;
  status?: TeamStatus;
  sort?: string;
  sortDir?: string;
}

export function listAdminTeams(params: AdminTeamListParams = {}): Promise<TeamListResponse> {
  return apiRequest(ADMIN_TEAMS_PATH, { params });
}

export function getAdminTeam(teamId: string): Promise<TeamDto> {
  return apiRequest(`${ADMIN_TEAMS_PATH}/${encodeURIComponent(teamId)}`);
}

export function updateAdminTeamStatus(teamId: string, status: TeamStatus): Promise<TeamDto> {
  return apiRequest(`${ADMIN_TEAMS_PATH}/${encodeURIComponent(teamId)}/status`, {
    method: 'PATCH',
    body: { status },
  });
}

export function resetAdminTeamPassword(
  teamId: string,
  request: TeamPasswordResetRequest,
): Promise<TeamPasswordResetResponse> {
  return apiRequest(`${ADMIN_TEAMS_PATH}/${encodeURIComponent(teamId)}/password-reset`, {
    method: 'POST',
    body: request,
  });
}

export function previewTeamImport(file: File): Promise<TeamImportPreviewResponse> {
  const form = new FormData();
  form.append('file', file);
  return apiRequest(`${ADMIN_TEAMS_PATH}/import/preview`, { method: 'POST', body: form });
}

export function confirmTeamImport(file: File, token: string): Promise<TeamImportConfirmResponse> {
  const form = new FormData();
  form.append('file', file);
  form.append('token', token);
  return apiRequest(`${ADMIN_TEAMS_PATH}/import/confirm`, { method: 'POST', body: form });
}

export function previewDeleteEligibleTeams(teamIds: string[]): Promise<BulkTeamDeleteOutcome> {
  return apiRequest(`${ADMIN_TEAMS_PATH}/delete-eligible/preview`, {
    method: 'POST',
    body: { teamIds },
  });
}

export function deleteEligibleTeams(teamIds: string[]): Promise<BulkTeamDeleteOutcome> {
  return apiRequest(`${ADMIN_TEAMS_PATH}/bulk-eligible`, {
    method: 'DELETE',
    body: { teamIds },
  });
}
