import { apiRequest } from './httpClient';
import type { AdminLeaderboardEntry, LeaderboardEntry } from '../types/api';

export function getLeaderboard(competitionId?: string): Promise<LeaderboardEntry[]> {
  return apiRequest('/v1/team/leaderboard', {
    params: competitionId === undefined ? undefined : { competitionId },
  });
}

export function getAdminLeaderboard(competitionId?: string): Promise<AdminLeaderboardEntry[]> {
  return apiRequest('/v1/admin/leaderboard', {
    params: competitionId === undefined ? undefined : { competitionId },
  });
}
