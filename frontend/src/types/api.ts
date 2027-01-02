import type { AdminIdentity, TeamIdentity } from './auth';

export type UUID = string;
export type IsoTimestamp = string;

export interface PageInfo {
  number: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
  empty: boolean;
}

export type AuthIdentity = AdminIdentity | TeamIdentity;

export type TeamStatus = 'ACTIVE' | 'INACTIVE';

export interface TeamDto {
  teamId: UUID;
  teamLoginId: string;
  teamName: string;
  registrationReference: string | null;
  status: TeamStatus;
  memberCount: number;
  createdAt: IsoTimestamp;
  updatedAt: IsoTimestamp;
}

export interface TeamListResponse {
  content: TeamDto[];
  page: PageInfo;
}

export interface TeamStatusRequest {
  status: TeamStatus;
}

export interface TeamPasswordResetRequest {
  newTemporaryPassword: string;
  reason: string;
}

export interface TeamPasswordResetResponse {
  teamId: UUID;
  status: 'PASSWORD_RESET';
  resetAt: IsoTimestamp;
}

export interface TeamImportMemberView {
  memberName: string;
  memberRegistrationReference: string | null;
}

export interface TeamImportTeamView {
  teamLoginId: string;
  teamName: string;
  registrationReference: string | null;
  members: TeamImportMemberView[];
}

export interface CsvRowError {
  rowNumber: number | null;
  field: string;
  message: string;
}

// ---------------------------------------------------------------------------
// Bulk question import (Excel .xlsx / CSV)
// ---------------------------------------------------------------------------

export interface RoundImportGroup {
  roundNumber: number;
  round: string; // "ROUND_1" .. "ROUND_4"
  rowCount: number;
  validRowCount: number;
  invalidRowCount: number;
  easy: number;
  medium: number;
  hard: number;
  rows: QuestionImportRowView[];
}

export interface QuestionImportRowView {
  rowNumber: number;
  roundNumber: number | null;
  round: string;
  questionText: string;
  options: string[];
  correctAnswer: string;
  difficulty: string;
  contentFormat: string;
  explanation: string;
  imageUrl: string;
  imageAltText: string;
  optionImageUrls: string[];
  points: number | null;
  status: 'DRAFT';
  valid: boolean;
  errors: CsvRowError[];
}

export interface QuestionImportPreviewResponse {
  fileHash: string;
  token: string | null;
  expiresAt: IsoTimestamp | null;
  rowCount: number;
  validRowCount: number;
  invalidRowCount: number;
  valid: boolean;
  difficultyCounts: Record<string, number>;
  roundGroups: RoundImportGroup[];
  rows: QuestionImportRowView[];
  errors: CsvRowError[];
}

export interface QuestionImportConfirmResponse {
  imported: boolean;
  importedCount: number;
  totalRowCount: number;
  createdQuestionIds?: UUID[];
  importedByRound: Record<number, number>;
}

// ---------------------------------------------------------------------------
// Bulk Super Over question import (Excel .xlsx / CSV)
// ---------------------------------------------------------------------------
// Separate from the 36-question MAIN importer: no round column, no MAIN scope,
// every row is SUPER_OVER / HARD / 0 points, exactly five questions per import.

export interface SuperOverQuestionImportRowView {
  rowNumber: number;
  questionText: string;
  options: string[];
  correctAnswer: string;
  contentFormat: string;
  explanation: string;
  imageUrl: string;
  imageAltText: string;
  optionImageUrls: string[];
  points: number;
  status: 'DRAFT';
  valid: boolean;
  errors: CsvRowError[];
}

export interface SuperOverQuestionImportPreviewResponse {
  fileHash: string;
  token: string | null;
  expiresAt: IsoTimestamp | null;
  rowCount: number;
  validRowCount: number;
  invalidRowCount: number;
  valid: boolean;
  rows: SuperOverQuestionImportRowView[];
  errors: CsvRowError[];
}

export interface SuperOverQuestionImportConfirmResponse {
  imported: boolean;
  importedCount: number;
  totalRowCount: number;
  createdQuestionIds?: UUID[];
}

export interface TeamImportPreviewResponse {
  fileHash: string;
  token: string | null;
  expiresAt: IsoTimestamp | null;
  rowCount: number;
  valid: boolean;
  teams: TeamImportTeamView[];
  errors: CsvRowError[];
}

export interface TeamImportConfirmResponse {
  imported: boolean;
  importedCount: number;
  importedTeams?: {
    teamId: UUID;
    teamLoginId: string;
    teamName: string;
    registrationReference: string | null;
  }[];
}

export type CompetitionStatus = 'NOT_STARTED' | 'ACTIVE' | 'COMPLETED' | 'ARCHIVED' | 'CANCELLED';

export interface CompetitionStatusRequest {
  status: CompetitionStatus;
}

export interface CompetitionStatusResponse {
  competitionId: UUID;
  status: CompetitionStatus;
}

export interface CompetitionCreationRequest {
  name: string;
  /** Existing and/or newly imported team ids; admin chooses exactly who participates. */
  teamIds?: UUID[] | null;
  /** Per-round question ids keyed by round number "1".."4". */
  questionAssignments?: Record<string, UUID[]> | null;
}

export interface CompetitionSummaryView {
  competitionId: UUID;
  name: string;
  status: CompetitionStatus;
  globalPaused: boolean;
  createdAt: IsoTimestamp;
  updatedAt: IsoTimestamp;
  historical: boolean;
}

export interface CompetitionDeletionImpactView {
  competitionId: UUID;
  name: string;
  status: CompetitionStatus;
  rounds: number;
  teams: number;
  assignedQuestions: number;
  submissions: number;
  scoreEvents: number;
  roundScores: number;
  qualifications: number;
  roundParticipation: number;
  superOverTieBreaks: number;
  superOverQuestions: number;
  superOverParticipants: number;
  auditLogsReferencingCompetition: number;
  sharedTeamsPreserved: boolean;
  sharedQuestionsPreserved: boolean;
  auditHistoryPreserved: boolean;
  permanent: boolean;
  blockers: string[];
}

export interface ProtectedTeamView {
  teamId: UUID;
  teamLoginId: string;
  teamName: string;
}

export interface BulkTeamDeleteOutcome {
  eligibleCount: number;
  protectedCount: number;
  protectedTeams: ProtectedTeamView[];
}

export interface BulkTeamDeleteRequest {
  teamIds: UUID[];
}

export interface CompetitionDetailsView {
  competitionId: UUID;
  name: string;
  status: CompetitionStatus;
  globalPaused: boolean;
  createdAt: IsoTimestamp;
  updatedAt: IsoTimestamp;
  rounds: CompetitionRoundDetail[];
  teams: CompetitionTeamDetail[];
  questions: CompetitionQuestionDetail[];
  submissions: CompetitionSubmissionDetail[];
  scores: CompetitionScoreDetail[];
  leaderboard: CompetitionLeaderboardEntry[];
  qualifications: CompetitionQualificationDetail[];
  superOver: CompetitionSuperOverDetail[];
  selectedTeamCount: number;
  assignedQuestionCount: number;
  validationNotes: string[];
}

export interface CompetitionRoundDetail {
  roundId: UUID;
  roundNumber: number;
  roundName: string;
  status: string;
  durationSeconds: number;
  startedAt: IsoTimestamp | null;
  deadlineAt: IsoTimestamp | null;
  closedAt: IsoTimestamp | null;
  resultsVerifiedAt: IsoTimestamp | null;
  resultsPublishedAt: IsoTimestamp | null;
  questions: CompetitionQuestionDetail[];
  scores: CompetitionScoreDetail[];
}

export interface CompetitionTeamDetail {
  teamId: UUID;
  teamName: string;
  teamLoginId: string;
  status: string;
}

export interface CompetitionQuestionDetail {
  questionId: UUID;
  roundId: UUID | null;
  roundNumber: number | null;
  roundName: string | null;
  questionScope: string;
  questionText: string;
  difficulty: string;
  points: number;
  status: string;
  contentFormat: string;
  mediaUrl: string | null;
  mediaAltText: string | null;
  explanation: string | null;
  options: { optionId: UUID; optionLabel: string; optionText: string; correct: boolean }[];
}

export interface CompetitionSubmissionDetail {
  submissionId: UUID;
  teamId: UUID | null;
  teamName: string | null;
  roundId: UUID | null;
  questionId: UUID | null;
  tieBreakQuestionId: UUID | null;
  selectedOptionId: UUID | null;
  submittedAt: IsoTimestamp;
  correct: boolean;
  pointsAwarded: number;
  context: string;
}

export interface CompetitionScoreDetail {
  roundId: UUID;
  roundNumber: number;
  teamId: UUID | null;
  teamName: string | null;
  totalPoints: number;
  correctAnswers: number;
  submittedAnswers: number;
}

export interface CompetitionLeaderboardEntry {
  teamId: UUID;
  teamName: string;
  cumulativePoints: number;
  rank: number;
}

export interface CompetitionQualificationDetail {
  roundId: UUID;
  roundNumber: number;
  teamId: UUID | null;
  teamName: string | null;
  cumulativePoints: number;
  requiredPoints: number;
  qualified: boolean;
  verifiedAt: IsoTimestamp | null;
  finalizationSource: 'ADMIN' | 'SYSTEM' | null;
}

export interface CompetitionSuperOverDetail {
  tieBreakId: UUID;
  status: string;
  winnerTeamId: UUID | null;
  winnerTeamName: string | null;
  participantCount: number;
  questionCount: number;
  startedAt: IsoTimestamp | null;
  deadlineAt: IsoTimestamp | null;
  closedAt: IsoTimestamp | null;
  resolutionNote: string | null;
}

export interface CompetitionCreationResponse {
  competitionId: UUID;
  name: string;
  status: CompetitionStatus;
  roundCount: number;
}

export type RoundStatus =
  | 'READY'
  | 'ACTIVE'
  | 'PAUSED'
  | 'ROUND_CLOSED'
  | 'RESULTS_PENDING'
  | 'RESULTS_VERIFIED'
  | 'RESULTS_PUBLISHED';

export interface RoundStatusDto {
  roundId: UUID;
  roundName: string;
  roundNumber: number;
  status: RoundStatus;
  durationSeconds: number | null;
  startedAt: IsoTimestamp | null;
  deadlineAt: IsoTimestamp | null;
  pausedAt: IsoTimestamp | null;
  remainingSecondsAtPause: number | null;
  closedAt: IsoTimestamp | null;
  resultsVerifiedAt: IsoTimestamp | null;
  resultsVerifiedBy: UUID | null;
  resultsPublishedAt: IsoTimestamp | null;
  resultsPublishedBy: UUID | null;
}

export interface RoundTimerAdjustRequest {
  adjustmentSeconds: number;
  reason?: string;
}

export interface RoundTimerAdjustmentResponse {
  roundId: UUID;
  status: 'ADJUSTED';
  previousDeadlineAt: IsoTimestamp;
  newDeadlineAt: IsoTimestamp;
  adjustmentSeconds: number;
  adjustedAt: IsoTimestamp;
}

export type QuestionScope = 'MAIN' | 'SUPER_OVER';
export type ContentFormat = 'PLAIN_TEXT' | 'MARKDOWN' | 'LATEX';
export type QuestionDifficulty = 'EASY' | 'MEDIUM' | 'HARD';
export type QuestionStatus = 'DRAFT' | 'READY' | 'PUBLISHED' | 'ARCHIVED';
export type OptionLabel = 'A' | 'B' | 'C' | 'D';

export interface QuestionOptionInput {
  optionLabel: OptionLabel;
  optionText: string;
  contentFormat: ContentFormat;
  mediaUrl?: string | null;
  mediaAltText?: string | null;
  isCorrect: boolean;
}

export interface QuestionInput {
  roundId?: UUID | null;
  questionScope: QuestionScope;
  questionText: string;
  contentFormat: ContentFormat;
  mediaUrl?: string | null;
  mediaAltText?: string | null;
  difficulty: QuestionDifficulty;
  points: number;
  options: QuestionOptionInput[];
}

export interface QuestionAdminView {
  id: UUID;
  roundId: UUID | null;
  questionScope: QuestionScope;
  questionText: string;
  contentFormat: ContentFormat;
  mediaUrl: string | null;
  mediaAltText: string | null;
  difficulty: QuestionDifficulty;
  points: number;
  status: QuestionStatus;
  createdAt: IsoTimestamp;
  updatedAt: IsoTimestamp;
}

export interface AdminQuestionOptionView {
  id: UUID;
  optionLabel: OptionLabel;
  optionText: string;
  contentFormat: ContentFormat;
  mediaUrl: string | null;
  mediaAltText: string | null;
  isCorrect: boolean;
}

export interface AdminQuestionView extends QuestionAdminView {
  options: AdminQuestionOptionView[];
  explanation?: string | null;
}

export interface TeamQuestionOptionView {
  id: UUID;
  optionLabel: OptionLabel;
  optionText: string;
  contentFormat: ContentFormat;
  mediaUrl: string | null;
  mediaAltText: string | null;
}

export interface TeamQuestionView {
  id: UUID;
  questionScope: QuestionScope;
  questionText: string;
  contentFormat: ContentFormat;
  mediaUrl: string | null;
  mediaAltText: string | null;
  difficulty: QuestionDifficulty;
  points: number | null;
  options: TeamQuestionOptionView[];
}

export interface QuestionImageUploadResponse {
  url: string;
}

export interface QuestionValidationResult {
  roundId: UUID;
  valid: boolean;
  errors: string[];
}

export interface SubmissionRequest {
  selectedOptionId: UUID;
}

export interface SubmissionResponse {
  status: 'ACCEPTED';
  submissionId: UUID;
  questionId: UUID;
  acceptedAt: IsoTimestamp;
  alreadyAccepted: boolean;
}

export interface TeamAcceptedSubmissionView {
  questionId: UUID;
  selectedOptionId: UUID;
  status: 'ACCEPTED';
}

export interface TeamStateView {
  serverTime: IsoTimestamp;
  competitionStatus: CompetitionStatus | null;
  round: {
    roundId: UUID | null;
    roundNumber: number;
    name: string | null;
    status: RoundStatus | null;
    deadlineAt: IsoTimestamp | null;
    remainingSeconds: number;
  } | null;
  participation: {
    status: string;
    eliminatedAtRoundNumber?: number | null;
    eliminatedAtRoundName?: string | null;
    cumulativePoints?: number | null;
    requiredPoints?: number | null;
  } | null;
  paused: boolean;
}

export interface TeamRoundResultView {
  roundId: UUID;
  roundNumber: number;
  status: 'RESULTS_PUBLISHED';
  totalPoints: number;
  cumulativePoints: number;
  qualification: {
    status: 'QUALIFIED' | 'ELIMINATED' | 'NOT_APPLICABLE';
    threshold: number | null;
  };
}

export interface CurrentCompetitionView {
  competitionId: UUID;
  name: string;
  status: CompetitionStatus | null;
  paused: boolean;
}

export interface TeamDashboardView {
  team: { teamId: UUID; teamName: string; loginId: string };
  competition: CurrentCompetitionView;
  state: TeamStateView;
  results: TeamRoundResultView[];
  cumulativePoints: number;
  qualification: TeamRoundResultView['qualification'];
  leaderboard: LeaderboardEntry[];
}

export interface LeaderboardEntry {
  teamId: UUID;
  teamName: string;
  cumulativePoints: number;
  rank: number;
  qualificationStatus?: 'QUALIFIED' | 'ELIMINATED' | 'NOT_APPLICABLE' | null;
  qualificationThreshold?: number | null;
  superOverWinner?: boolean;
}

export type AdminQualificationStatus = 'QUALIFIED' | 'ELIMINATED' | 'NOT_APPLICABLE';

export interface AdminCompetitionResultsRound {
  roundId: UUID;
  roundNumber: number;
  roundName: string;
  status: RoundStatus;
  closedAt: IsoTimestamp | null;
  resultsVerifiedAt: IsoTimestamp | null;
  resultsPublishedAt: IsoTimestamp | null;
  /** True only after the round is closed (ROUND_CLOSED or a later results state). */
  questionsUnlocked: boolean;
}

export interface AdminCompetitionStanding {
  teamId: UUID;
  teamName: string;
  cumulativePoints: number;
  overallRank: number;
  qualificationStatus: AdminQualificationStatus;
  qualificationThreshold: number | null;
}

export interface AdminCompetitionSuperOverResult {
  tieBreakId: UUID;
  status: string | null;
  winnerTeamId: UUID | null;
  winnerTeamName: string | null;
  participantCount: number;
  questionCount: number;
  startedAt: IsoTimestamp | null;
  deadlineAt: IsoTimestamp | null;
  closedAt: IsoTimestamp | null;
  resolutionNote: string | null;
}

/** Scoped admin overview; never includes questions, options or submissions. */
export interface AdminCompetitionResultsView {
  competitionId: UUID;
  competitionName: string;
  status: CompetitionStatus;
  globalPaused: boolean;
  rounds: AdminCompetitionResultsRound[];
  standings: AdminCompetitionStanding[];
  /** Tracked separately from round/cumulative scores. */
  superOver: AdminCompetitionSuperOverResult[];
}

export interface AdminRoundTeamScore {
  teamId: UUID | null;
  teamName: string | null;
  roundPoints: number;
  correctAnswers: number;
  submittedAnswers: number;
  roundRank: number;
  cumulativePoints: number | null;
  overallRank: number | null;
  qualificationStatus: AdminQualificationStatus;
  qualificationThreshold: number | null;
}

/** Scoped round results for one competition; question data is gated by questionsUnlocked. */
export interface AdminRoundResultsView {
  competitionId: UUID;
  roundId: UUID;
  roundNumber: number;
  roundName: string;
  status: RoundStatus;
  closedAt: IsoTimestamp | null;
  resultsVerifiedAt: IsoTimestamp | null;
  resultsPublishedAt: IsoTimestamp | null;
  questionsUnlocked: boolean;
  teams: AdminRoundTeamScore[];
}

export interface AdminTeamRoundOptionView {
  optionId: UUID;
  optionLabel: string | null;
  optionText: string | null;
  contentFormat: string | null;
  mediaUrl: string | null;
  mediaAltText: string | null;
}

export type AdminQuestionResultStatus = 'CORRECT' | 'INCORRECT' | 'UNANSWERED';

export interface AdminTeamRoundQuestionResult {
  questionId: UUID;
  questionText: string | null;
  difficulty: string | null;
  contentFormat: string | null;
  mediaUrl: string | null;
  mediaAltText: string | null;
  points: number;
  selectedOption: AdminTeamRoundOptionView | null;
  correctOption: AdminTeamRoundOptionView | null;
  status: AdminQuestionResultStatus;
  pointsEarned: number;
  submittedAt: IsoTimestamp | null;
}

/** Admin-only question-wise breakdown for a closed round. */
export interface AdminTeamRoundDetailView {
  competitionId: UUID;
  roundId: UUID;
  roundNumber: number;
  roundName: string;
  roundStatus: RoundStatus;
  teamId: UUID;
  teamName: string;
  roundPoints: number;
  correctAnswers: number;
  submittedAnswers: number;
  roundRank: number | null;
  questions: AdminTeamRoundQuestionResult[];
}

export interface AdminLeaderboardEntry extends LeaderboardEntry {
  qualificationStatus: AdminQualificationStatus;
  qualificationThreshold: number | null;
}

export interface AuditLogDto {
  id: UUID;
  action: string;
  entityType: string;
  entityId: UUID | null;
  actorAdminId: UUID | null;
  actorAdminDisplayName: string | null;
  actorTeamId: UUID | null;
  actorTeamLoginId: string | null;
  details: Record<string, unknown> | null;
  createdAt: IsoTimestamp;
}

export interface AuditLogPageResponse {
  content: AuditLogDto[];
  page: PageInfo;
}

export interface AdminMonitoringResponse {
  competitionId: string | null;
  competitionName: string | null;
  competitionStatus: CompetitionStatus | null;
  globalPaused: boolean;
  currentRound: {
    roundId: UUID;
    roundName: string;
    roundNumber: number;
    status: RoundStatus;
    deadlineAt: IsoTimestamp | null;
    remainingSeconds: number | null;
  } | null;
  participatingTeamCount: number;
  submissionCount: number;
  pendingVerificationCount: number;
  healthIndicators: { code: string; status: string }[];
}

export type TieBreakStatus = 'READY' | 'ACTIVE' | 'PAUSED' | 'COMPLETED' | 'UNRESOLVED';
/** NULL represents a legacy pre-V26 pause whose cause was never tracked. */
export type PauseCause = 'NONE' | 'INDEPENDENT' | 'GLOBAL';

export interface SuperOverQuestionSlotView {
  tieBreakQuestionId: UUID;
  questionNumber: number;
  questionId: UUID;
  durationSeconds: number;
  startedAt: IsoTimestamp | null;
  deadlineAt: IsoTimestamp | null;
  closedAt: IsoTimestamp | null;
}

export interface SuperOverParticipantView {
  teamId: UUID;
  teamName: string;
}

export interface SuperOverStandingView {
  teamId: UUID;
  teamName: string;
  /** Isolated Super Over aggregate only (never normal-round points). */
  score: number;
  /** Dynamic competition placement (1st, 2nd, 3rd, ...); ties share a position. Null when unavailable. */
  placement: number | null;
}

export interface SuperOverAdminView {
  tieBreakId: UUID;
  competitionId: UUID;
  status: TieBreakStatus;
  /** Null only for a legacy PAUSED Super Over whose cause predates V26 tracking. */
  pauseCause: PauseCause | null;
  currentQuestionNumber: number;
  startedAt: IsoTimestamp | null;
  deadlineAt: IsoTimestamp | null;
  remainingSecondsAtPause: number | null;
  closedAt: IsoTimestamp | null;
  winnerTeamId: UUID | null;
  resolutionNote: string | null;
  participants: SuperOverParticipantView[];
  questions: SuperOverQuestionSlotView[];
}

export interface SuperOverTeamView {
  tieBreakId: UUID;
  competitionId: UUID;
  status: TieBreakStatus;
  currentQuestionNumber: number;
  deadlineAt: IsoTimestamp | null;
  remainingSecondsAtPause: number | null;
  winnerTeamId: UUID | null;
  participating: boolean;
  questions: SuperOverQuestionSlotView[];
  /** Empty unless status is COMPLETED or UNRESOLVED. No rank field exists server-side. */
  standings: SuperOverStandingView[];
}

/**
 * Admin-only Super Over eligibility preview entry. Correct-answer counts are
 * exposed only on this authorized Admin projection; never on normal leaderboard
 * or Team APIs.
 */
export interface SuperOverEligibilityTeamView {
  teamId: UUID;
  teamName: string;
  cumulativeScore: number;
  round4CorrectAnswers: number;
}

/**
 * Admin-only Super Over eligibility preview entry for a Round 4 participant
 * that is <em>not</em> Super Over eligible, with a human-readable reason.
 * Correct-answer counts are exposed only on this authorized Admin projection.
 */
export interface SuperOverIneligibleTeamView {
  teamId: UUID;
  teamName: string;
  cumulativeScore: number;
  round4CorrectAnswers: number;
  reason: string;
}

export type SuperOverRound4Status = 'RESULTS_VERIFIED' | 'RESULTS_PUBLISHED';

export interface SuperOverEligibilityView {
  competitionId: UUID;
  round4Status: SuperOverRound4Status;
  maxCumulativeScore: number;
  round4CorrectAnswers: number;
  eligibleTeams: SuperOverEligibilityTeamView[];
  ineligibleTeams: SuperOverIneligibleTeamView[];
}

/**
 * Prepared READY Super Over question for Admin selection. Contains display and
 * selection fields only; never correct answers, answer keys, or awarded points
 * per question. `points` is always 0 for prepared Super Over questions.
 */
export interface SuperOverPreparedQuestionView {
  id: UUID;
  questionScope: QuestionScope;
  questionText: string;
  contentFormat: ContentFormat;
  mediaUrl: string | null;
  mediaAltText: string | null;
  difficulty: QuestionDifficulty;
  points: number | null;
  status: QuestionStatus;
  createdAt: IsoTimestamp;
  options: TeamQuestionOptionView[];
}

export interface SuperOverCreationRequest {
  competitionId: UUID;
  participantTeamIds: UUID[];
  durationSeconds: number;
}

export interface SuperOverResolutionRequest {
  resolutionNote: string;
  winnerTeamId: UUID;
}
