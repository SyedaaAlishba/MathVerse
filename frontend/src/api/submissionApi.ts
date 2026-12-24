import { apiRequest } from './httpClient';
import type {
  SubmissionRequest,
  SubmissionResponse,
  TeamAcceptedSubmissionView,
} from '../types/api';

export function getAcceptedSubmissions(roundId: string): Promise<TeamAcceptedSubmissionView[]> {
  return apiRequest(`/v1/team/rounds/${encodeURIComponent(roundId)}/submissions`);
}

export function submitAnswer(
  roundId: string,
  questionId: string,
  request: SubmissionRequest,
): Promise<SubmissionResponse> {
  return apiRequest(
    `/v1/team/rounds/${encodeURIComponent(roundId)}/questions/${encodeURIComponent(questionId)}/submissions`,
    { method: 'POST', body: request },
  );
}
