import { apiRequest } from './httpClient';
import type { TeamRoundResultView } from '../types/api';

/** Published team results include qualification status and threshold. */
export function getTeamResults(): Promise<TeamRoundResultView[]> {
  return apiRequest('/v1/team/results');
}
