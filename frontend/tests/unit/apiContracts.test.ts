import { expectTypeOf, it } from 'vitest';
import { patchAdminQuestion, publishSuperOverQuestions, markAdminQuestionPublishedBackToReady } from '../../src/api/questionApi';
import { cancelCompetition, createCompetition } from '../../src/api/competitionApi';
import { previewDeleteEligibleTeams, deleteEligibleTeams } from '../../src/api/adminApi';
import { adjustRoundTimer } from '../../src/api/timerApi';
import { startRound } from '../../src/api/competitionApi';
import type {
  AdminMonitoringResponse,
  AuditLogDto,
  BulkTeamDeleteOutcome,
  CompetitionCreationRequest,
  CompetitionCreationResponse,
  CompetitionStatusResponse,
  LeaderboardEntry,
  QuestionAdminView,
  QuestionInput,
  RoundStatusDto,
  RoundTimerAdjustRequest,
  RoundTimerAdjustmentResponse,
  TeamDto,
  TeamImportMemberView,
  TeamImportPreviewResponse,
  TeamImportTeamView,
} from '../../src/types/api';

it('matches verified nullable team and import fields', () => {
  expectTypeOf<TeamDto['registrationReference']>().toEqualTypeOf<string | null>();
  expectTypeOf<TeamImportTeamView['registrationReference']>().toEqualTypeOf<string | null>();
  expectTypeOf<TeamImportMemberView['memberRegistrationReference']>().toEqualTypeOf<string | null>();
  expectTypeOf<TeamImportPreviewResponse['token']>().toEqualTypeOf<string | null>();
  expectTypeOf<TeamImportPreviewResponse['expiresAt']>().toEqualTypeOf<string | null>();
});

it('matches verified response shapes and non-null leaderboard values', () => {
  expectTypeOf<AuditLogDto['details']>().toEqualTypeOf<Record<string, unknown> | null>();
  expectTypeOf<LeaderboardEntry['cumulativePoints']>().toEqualTypeOf<number>();
  expectTypeOf<LeaderboardEntry['rank']>().toEqualTypeOf<number>();
  expectTypeOf<QuestionAdminView['points']>().toEqualTypeOf<number>();
  expectTypeOf<QuestionAdminView['contentFormat']>().toEqualTypeOf<QuestionInput['contentFormat']>();
});

it('matches verified question publishing and readiness contracts', () => {
  expectTypeOf<Parameters<typeof patchAdminQuestion>[1]>().toEqualTypeOf<QuestionInput>();
  expectTypeOf<ReturnType<typeof patchAdminQuestion>>().toEqualTypeOf<Promise<QuestionAdminView>>();
  expectTypeOf<Parameters<typeof publishSuperOverQuestions>[0]>().toEqualTypeOf<string[]>();
  expectTypeOf<ReturnType<typeof publishSuperOverQuestions>>().toEqualTypeOf<Promise<QuestionAdminView[]>>();
  expectTypeOf<Parameters<typeof startRound>[0]>().toEqualTypeOf<string>();
});

it('matches markPublishedBackToReady contract', () => {
  expectTypeOf<Parameters<typeof markAdminQuestionPublishedBackToReady>[0]>().toEqualTypeOf<string>();
  expectTypeOf<ReturnType<typeof markAdminQuestionPublishedBackToReady>>().toEqualTypeOf<Promise<QuestionAdminView>>();
});

it('matches verified timer adjustment, competition creation, and results contracts', () => {
  expectTypeOf<RoundTimerAdjustRequest['adjustmentSeconds']>().toEqualTypeOf<number>();
  expectTypeOf<RoundTimerAdjustRequest['reason']>().toEqualTypeOf<string | undefined>();
  expectTypeOf<RoundTimerAdjustmentResponse['status']>().toEqualTypeOf<'ADJUSTED'>();
  expectTypeOf<Parameters<typeof adjustRoundTimer>[1]>().toEqualTypeOf<RoundTimerAdjustRequest>();
  expectTypeOf<Parameters<typeof createCompetition>[0]>().toEqualTypeOf<CompetitionCreationRequest>();
  expectTypeOf<ReturnType<typeof createCompetition>>().toEqualTypeOf<Promise<CompetitionCreationResponse>>();
  expectTypeOf<RoundStatusDto['resultsVerifiedAt']>().toEqualTypeOf<string | null>();
  expectTypeOf<RoundStatusDto['resultsVerifiedBy']>().toEqualTypeOf<string | null>();
  expectTypeOf<RoundStatusDto['resultsPublishedAt']>().toEqualTypeOf<string | null>();
  expectTypeOf<RoundStatusDto['resultsPublishedBy']>().toEqualTypeOf<string | null>();
});

it('matches verified monitoring wire types', () => {
  expectTypeOf<AdminMonitoringResponse['currentRound']>().not.toBeNull();
  expectTypeOf<NonNullable<AdminMonitoringResponse['currentRound']>['roundNumber']>().toEqualTypeOf<number>();
  expectTypeOf<NonNullable<AdminMonitoringResponse['currentRound']>['status']>().toEqualTypeOf<RoundStatusDto['status']>();
  expectTypeOf<AdminMonitoringResponse['participatingTeamCount']>().toEqualTypeOf<number>();
  expectTypeOf<AdminMonitoringResponse['submissionCount']>().toEqualTypeOf<number>();
  expectTypeOf<AdminMonitoringResponse['pendingVerificationCount']>().toEqualTypeOf<number>();
});

it('matches verified competition cancellation and bulk team deletion contracts', () => {
  expectTypeOf<Parameters<typeof cancelCompetition>[0]>().toEqualTypeOf<string>();
  expectTypeOf<ReturnType<typeof cancelCompetition>>().toEqualTypeOf<Promise<CompetitionStatusResponse>>();
  expectTypeOf<Parameters<typeof previewDeleteEligibleTeams>[0]>().toEqualTypeOf<string[]>();
  expectTypeOf<ReturnType<typeof previewDeleteEligibleTeams>>().toEqualTypeOf<Promise<BulkTeamDeleteOutcome>>();
  expectTypeOf<Parameters<typeof deleteEligibleTeams>[0]>().toEqualTypeOf<string[]>();
  expectTypeOf<ReturnType<typeof deleteEligibleTeams>>().toEqualTypeOf<Promise<BulkTeamDeleteOutcome>>();
});
