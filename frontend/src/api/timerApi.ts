import { apiRequest } from './httpClient';
import type {
  RoundStatusDto,
  RoundTimerAdjustRequest,
  RoundTimerAdjustmentResponse,
} from '../types/api';

const roundPath = (roundId: string) => `/v1/admin/rounds/${encodeURIComponent(roundId)}`;

export function pauseRound(roundId: string): Promise<RoundStatusDto> {
  return apiRequest(`${roundPath(roundId)}/pause`, { method: 'POST' });
}

export function resumeRound(roundId: string): Promise<RoundStatusDto> {
  return apiRequest(`${roundPath(roundId)}/resume`, { method: 'POST' });
}

export function adjustRoundTimer(
  roundId: string,
  request: RoundTimerAdjustRequest,
): Promise<RoundTimerAdjustmentResponse> {
  return apiRequest(`${roundPath(roundId)}/timer-adjustment`, { method: 'POST', body: request });
}
