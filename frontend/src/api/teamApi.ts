import { apiRequest } from './httpClient';
import type {
  CurrentCompetitionView,
  TeamDashboardView,
  TeamStateView,
} from '../types/api';

const TEAM_PATH = '/v1/team';

export function getTeamDashboard(): Promise<TeamDashboardView> {
  return apiRequest(`${TEAM_PATH}/dashboard`);
}

export function getTeamState(): Promise<TeamStateView> {
  return apiRequest(`${TEAM_PATH}/state`);
}

export function getCurrentCompetition(): Promise<CurrentCompetitionView> {
  return apiRequest(`${TEAM_PATH}/competition`);
}
