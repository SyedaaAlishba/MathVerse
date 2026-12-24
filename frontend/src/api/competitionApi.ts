import { apiRequest } from './httpClient';
import type {
  CompetitionCreationRequest,
  CompetitionCreationResponse,
  CompetitionDeletionImpactView,
  CompetitionDetailsView,
  CompetitionStatus,
  CompetitionStatusResponse,
  CompetitionSummaryView,
  RoundStatusDto,
} from '../types/api';

export function createCompetition(request: CompetitionCreationRequest): Promise<CompetitionCreationResponse> {
  return apiRequest('/v1/admin/competitions', {
    method: 'POST',
    body: request,
  });
}

export function updateCompetitionStatus(status: CompetitionStatus): Promise<CompetitionStatusResponse> {
  return apiRequest('/v1/admin/competitions/status', {
    method: 'PUT',
    body: { status },
  });
}

export function listCompetitions(): Promise<CompetitionSummaryView[]> {
  return apiRequest('/v1/admin/competitions', { method: 'GET' });
}

export function listHistoricalCompetitions(): Promise<CompetitionSummaryView[]> {
  return apiRequest('/v1/admin/competitions/historical', { method: 'GET' });
}

export function getCompetitionDetails(competitionId: string): Promise<CompetitionDetailsView> {
  return apiRequest(`/v1/admin/competitions/${encodeURIComponent(competitionId)}`, { method: 'GET' });
}

export function endCompetition(competitionId: string): Promise<CompetitionStatusResponse> {
  return apiRequest(`/v1/admin/competitions/${encodeURIComponent(competitionId)}/end`, { method: 'POST' });
}

export function cancelCompetition(competitionId: string): Promise<CompetitionStatusResponse> {
  return apiRequest(`/v1/admin/competitions/${encodeURIComponent(competitionId)}/cancel`, { method: 'POST' });
}

export function archiveCompetition(competitionId: string): Promise<CompetitionStatusResponse> {
  return apiRequest(`/v1/admin/competitions/${encodeURIComponent(competitionId)}/archive`, { method: 'POST' });
}

export function getCompetitionDeletionImpact(competitionId: string): Promise<CompetitionDeletionImpactView> {
  return apiRequest(`/v1/admin/competitions/${encodeURIComponent(competitionId)}/deletion-impact`, { method: 'GET' });
}

export function deleteCompetition(competitionId: string, confirmationName: string): Promise<void> {
  return apiRequest(`/v1/admin/competitions/${encodeURIComponent(competitionId)}`, {
    method: 'DELETE',
    body: { confirmationName },
  });
}

export function listAdminRounds(competitionId?: string): Promise<RoundStatusDto[]> {
  return apiRequest('/v1/admin/rounds', {
    params: competitionId === undefined ? undefined : { competitionId },
  });
}

export function getAdminRound(roundId: string): Promise<RoundStatusDto> {
  return apiRequest(`/v1/admin/rounds/${encodeURIComponent(roundId)}`);
}

export function startRound(roundId: string): Promise<RoundStatusDto> {
  return apiRequest(`/v1/admin/rounds/${encodeURIComponent(roundId)}/start`, { method: 'POST' });
}

// Manual verify/publish endpoints removed: results finalize automatically on round close.
