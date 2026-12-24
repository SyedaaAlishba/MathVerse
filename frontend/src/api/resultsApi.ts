import { apiRequest } from './httpClient';
import type {
  AdminCompetitionResultsView,
  AdminRoundResultsView,
  AdminTeamRoundDetailView,
} from '../types/api';

/** Scoped admin results overview for one competition. */
export function getAdminCompetitionResults(competitionId: string): Promise<AdminCompetitionResultsView> {
  return apiRequest(`/v1/admin/results/competitions/${encodeURIComponent(competitionId)}/overview`, {
    method: 'GET',
  });
}

/** Scoped round-wise team results for one competition round. */
export function getAdminRoundResults(competitionId: string, roundId: string): Promise<AdminRoundResultsView> {
  return apiRequest(
    `/v1/admin/results/competitions/${encodeURIComponent(competitionId)}/rounds/${encodeURIComponent(roundId)}`,
    { method: 'GET' },
  );
}

/** Backend-gated question-wise breakdown for one team in a closed round. */
export function getAdminTeamRoundDetail(
  competitionId: string,
  roundId: string,
  teamId: string,
): Promise<AdminTeamRoundDetailView> {
  return apiRequest(
    `/v1/admin/results/competitions/${encodeURIComponent(competitionId)}/rounds/${encodeURIComponent(roundId)}/teams/${encodeURIComponent(teamId)}`,
    { method: 'GET' },
  );
}
