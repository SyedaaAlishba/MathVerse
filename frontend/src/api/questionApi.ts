import { apiUrl } from '../config/env';
import { apiRequest } from './httpClient';
import type {
  AdminQuestionView,
  QuestionAdminView,
  QuestionImageUploadResponse,
  QuestionImportConfirmResponse,
  QuestionImportPreviewResponse,
  QuestionInput,
  QuestionValidationResult,
  SuperOverQuestionImportConfirmResponse,
  SuperOverQuestionImportPreviewResponse,
  SuperOverPreparedQuestionView,
  TeamQuestionView,
} from '../types/api';

export function getRoundQuestions(roundId: string): Promise<TeamQuestionView[]> {
  return apiRequest(`/v1/team/rounds/${encodeURIComponent(roundId)}/questions`);
}

/** List independent question master records (admin); nothing is auto-assigned. */
export function listAdminQuestions(questionScope: 'MAIN' | 'SUPER_OVER' = 'MAIN'): Promise<AdminQuestionView[]> {
  return apiRequest('/v1/admin/questions', { params: { questionScope } });
}

export function getAdminRoundQuestions(roundId: string): Promise<AdminQuestionView[]> {
  return apiRequest(`/v1/admin/rounds/${encodeURIComponent(roundId)}/questions`);
}

export function uploadAdminQuestionImage(file: File): Promise<QuestionImageUploadResponse> {
  const formData = new FormData();
  formData.append('file', file);
  return apiRequest('/v1/admin/question-images', { method: 'POST', body: formData });
}

export function createAdminQuestion(input: QuestionInput): Promise<QuestionAdminView> {
  return apiRequest('/v1/admin/questions', { method: 'POST', body: input });
}

export function createAdminRoundQuestion(roundId: string, input: QuestionInput): Promise<AdminQuestionView> {
  return apiRequest(`/v1/admin/rounds/${encodeURIComponent(roundId)}/questions`, {
    method: 'POST',
    body: input,
  });
}

export function updateAdminQuestion(questionId: string, input: QuestionInput): Promise<QuestionAdminView> {
  return apiRequest(`/v1/admin/questions/${encodeURIComponent(questionId)}`, {
    method: 'PUT',
    body: input,
  });
}

/** PATCH uses full replacement QuestionInput validation, not partial-field patching. */
export function patchAdminQuestion(questionId: string, input: QuestionInput): Promise<QuestionAdminView> {
  return apiRequest(`/v1/admin/questions/${encodeURIComponent(questionId)}`, {
    method: 'PATCH',
    body: input,
  });
}

/** Admin-only: mark a PUBLISHED Super Over question back to READY. */
export function markAdminQuestionPublishedBackToReady(questionId: string): Promise<QuestionAdminView> {
  return apiRequest(`/v1/admin/questions/${encodeURIComponent(questionId)}/published-back-to-ready`, {
    method: 'POST',
  });
}

export function markAdminQuestionReady(questionId: string): Promise<QuestionAdminView> {
  return apiRequest(`/v1/admin/questions/${encodeURIComponent(questionId)}/ready`, { method: 'POST' });
}

/** Admin-only discovery: prepared READY SUPER_OVER HARD zero-point questions (no correct answers). */
export function getPreparedSuperOverQuestions(): Promise<SuperOverPreparedQuestionView[]> {
  return apiRequest('/v1/admin/questions/super-over/prepared');
}

export function publishSuperOverQuestions(questionIds: string[]): Promise<QuestionAdminView[]> {
  return apiRequest('/v1/admin/questions/publish-super-over', {
    method: 'POST',
    body: { questionIds },
  });
}

export function archiveAdminQuestion(questionId: string): Promise<void> {
  return apiRequest(`/v1/admin/questions/${encodeURIComponent(questionId)}`, { method: 'DELETE' });
}

export function validateRoundQuestions(roundId: string): Promise<QuestionValidationResult> {
  return apiRequest(`/v1/admin/rounds/${encodeURIComponent(roundId)}/validate-questions`, {
    method: 'POST',
  });
}

// ---------------------------------------------------------------------------
// Bulk question import (Excel .xlsx / CSV); preview-and-confirm
// ---------------------------------------------------------------------------

export const QUESTION_IMPORT_ACCEPT = '.xlsx,.csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv';
export const QUESTION_IMPORT_EXTENSIONS = ['.xlsx', '.csv'];

export function questionImportTemplateUrl(): string {
  return apiUrl('/v1/admin/questions/import/template');
}

export function isSupportedQuestionImportFile(fileName: string): boolean {
  const lower = fileName.toLowerCase();
  return QUESTION_IMPORT_EXTENSIONS.some((ext) => lower.endsWith(ext));
}

// ---------------------------------------------------------------------------
// Bulk Super Over question import (Excel .xlsx / CSV); preview-and-confirm
// ---------------------------------------------------------------------------
// Separate from the 36-question MAIN importer: no round column, no MAIN scope,
// every row is SUPER_OVER / HARD / 0 points, exactly five questions per import.
// Reuses the same secure preview-token lifecycle.

export const SUPER_OVER_QUESTION_IMPORT_ACCEPT = '.xlsx,.csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv';
export const SUPER_OVER_QUESTION_IMPORT_EXTENSIONS = ['.xlsx', '.csv'];

export function superOverQuestionImportTemplateUrl(): string {
  return apiUrl('/v1/admin/super-over/questions/import/template');
}

export function isSupportedSuperOverImportFile(fileName: string): boolean {
  const lower = fileName.toLowerCase();
  return SUPER_OVER_QUESTION_IMPORT_EXTENSIONS.some((ext) => lower.endsWith(ext));
}

/** Super Over question import preview; every row valid or invalid. */
export function previewSuperOverQuestionImport(file: File): Promise<SuperOverQuestionImportPreviewResponse> {
  const form = new FormData();
  form.append('file', file);
  return apiRequest('/v1/admin/super-over/questions/import/preview', {
    method: 'POST',
    body: form,
  });
}

/** Confirm a Super Over import; creates DRAFT Super Over questions. */
export function confirmSuperOverQuestionImport(
  file: File,
  token: string,
): Promise<SuperOverQuestionImportConfirmResponse> {
  const form = new FormData();
  form.append('file', file);
  form.append('token', token);
  return apiRequest('/v1/admin/super-over/questions/import/confirm', {
    method: 'POST',
    body: form,
  });
}

/** Competition-wide question import preview; every row valid or invalid, grouped by round. */
export function previewQuestionImport(competitionId: string, file: File): Promise<QuestionImportPreviewResponse> {
  const form = new FormData();
  form.append('file', file);
  return apiRequest('/v1/admin/questions/import/preview', {
    method: 'POST',
    params: { competitionId },
    body: form,
  });
}

/** Confirm a competition-wide import; creates DRAFT questions assigned to their rounds. */
export function confirmQuestionImport(
  competitionId: string,
  file: File,
  token: string,
): Promise<QuestionImportConfirmResponse> {
  const form = new FormData();
  form.append('file', file);
  form.append('token', token);
  return apiRequest('/v1/admin/questions/import/confirm', {
    method: 'POST',
    params: { competitionId },
    body: form,
  });
}
