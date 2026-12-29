import { apiRequest } from './httpClient';
import type {
  SubmissionRequest,
  SubmissionResponse,
  SuperOverAdminView,
  SuperOverCreationRequest,
  SuperOverEligibilityView,
  SuperOverResolutionRequest,
  SuperOverTeamView,
  TeamQuestionView,
} from '../types/api';

/** Admin-only eligibility preview: teams still tied after Round 4 correct-answer comparison. */
export function getSuperOverEligibility(competitionId: string): Promise<SuperOverEligibilityView> {
  return apiRequest('/v1/admin/super-over/eligibility', {
    params: { competitionId },
  });
}

export function createSuperOver(request: SuperOverCreationRequest): Promise<SuperOverAdminView> {
  return apiRequest('/v1/admin/super-over', {
    method: 'POST',
    body: request,
  });
}

export function getAdminSuperOver(tieBreakId: string): Promise<SuperOverAdminView> {
  return apiRequest(`/v1/admin/super-over/${encodeURIComponent(tieBreakId)}`);
}

export function startSuperOverQuestion(tieBreakId: string): Promise<SuperOverAdminView> {
  return apiRequest(`/v1/admin/super-over/${encodeURIComponent(tieBreakId)}/start-question`, {
    method: 'POST',
  });
}

/** Independently pause only Super Over; Rounds 1–4 and competition pause are unaffected. */
export function pauseSuperOver(tieBreakId: string): Promise<SuperOverAdminView> {
  return apiRequest(`/v1/admin/super-over/${encodeURIComponent(tieBreakId)}/pause`, {
    method: 'POST',
  });
}

/** Independently resume only Super Over, restoring the preserved shared timer. */
export function resumeSuperOver(tieBreakId: string): Promise<SuperOverAdminView> {
  return apiRequest(`/v1/admin/super-over/${encodeURIComponent(tieBreakId)}/resume`, {
    method: 'POST',
  });
}

/**
 * Admin-only Option 4 recovery for a legacy PAUSED Super Over with pauseCause = null.
 * No note is required; backend persists and audits the selected cause.
 */
export function recoverSuperOverPauseCause(
  tieBreakId: string,
  pauseCause: 'INDEPENDENT' | 'GLOBAL',
): Promise<SuperOverAdminView> {
  return apiRequest(`/v1/admin/super-over/${encodeURIComponent(tieBreakId)}/recover-pause-cause`, {
    method: 'POST',
    body: { pauseCause },
  });
}

export function resolveSuperOver(
  tieBreakId: string,
  request: SuperOverResolutionRequest,
): Promise<SuperOverAdminView> {
  return apiRequest(`/v1/admin/super-over/${encodeURIComponent(tieBreakId)}/resolve`, {
    method: 'POST',
    body: request,
  });
}

export function getTeamSuperOver(): Promise<SuperOverTeamView> {
  return apiRequest('/v1/team/super-over');
}

export function getCurrentSuperOverQuestion(): Promise<TeamQuestionView[]> {
  return apiRequest('/v1/team/super-over/questions/current');
}

export function submitSuperOverAnswer(
  tieBreakQuestionId: string,
  request: SubmissionRequest,
): Promise<SubmissionResponse> {
  return apiRequest(
    `/v1/team/super-over/questions/${encodeURIComponent(tieBreakQuestionId)}/submissions`,
    { method: 'POST', body: request },
  );
}

/** API §14.3 GET /team/super-over/accepted-answers */
export function getTeamAcceptedAnswers(): Promise<Record<string, boolean>> {
  return apiRequest(`/v1/team/super-over/accepted-answers`);
}

/** API §14.3 GET /team/super-over/selected-options */
export function getTeamSelectedOptions(): Promise<Record<string, string>> {
  return apiRequest(`/v1/team/super-over/selected-options`);
}
