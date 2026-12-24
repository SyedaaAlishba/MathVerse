package com.mathverse.competition;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Admin historical + current view of one competition; competition-scoped only. */
public record CompetitionDetailsView(
        UUID competitionId,
        String name,
        String status,
        boolean globalPaused,
        Instant createdAt,
        Instant updatedAt,
        List<RoundView> rounds,
        List<TeamView> teams,
        List<QuestionView> questions,
        List<SubmissionView> submissions,
        List<ScoreView> scores,
        List<LeaderboardView> leaderboard,
        List<QualificationView> qualifications,
        List<SuperOverView> superOver,
        int selectedTeamCount,
        int assignedQuestionCount,
        List<String> validationNotes
) {

    public record RoundView(
            UUID roundId,
            int roundNumber,
            String roundName,
            String status,
            int durationSeconds,
            Instant startedAt,
            Instant deadlineAt,
            Instant closedAt,
            Instant resultsVerifiedAt,
            Instant resultsPublishedAt,
            List<QuestionView> questions,
            List<ScoreView> scores
    ) {
    }

    public record TeamView(
            UUID teamId,
            String teamName,
            String teamLoginId,
            String status
    ) {
    }

    public record QuestionView(
            UUID questionId,
            UUID roundId,
            Integer roundNumber,
            String roundName,
            String questionScope,
            String questionText,
            String difficulty,
            int points,
            String status,
            String contentFormat,
            String mediaUrl,
            String mediaAltText,
            String explanation,
            List<OptionView> options
    ) {
    }

    public record OptionView(
            UUID optionId,
            String optionLabel,
            String optionText,
            boolean correct
    ) {
    }

    public record SubmissionView(
            UUID submissionId,
            UUID teamId,
            String teamName,
            UUID roundId,
            UUID questionId,
            UUID tieBreakQuestionId,
            UUID selectedOptionId,
            Instant submittedAt,
            boolean correct,
            int pointsAwarded,
            String context
    ) {
    }

    public record ScoreView(
            UUID roundId,
            int roundNumber,
            UUID teamId,
            String teamName,
            int totalPoints,
            int correctAnswers,
            int submittedAnswers
    ) {
    }

    public record LeaderboardView(
            UUID teamId,
            String teamName,
            int cumulativePoints,
            int rank
    ) {
    }

    public record QualificationView(
            UUID roundId,
            int roundNumber,
            UUID teamId,
            String teamName,
            int cumulativePoints,
            int requiredPoints,
            boolean qualified,
            Instant verifiedAt,
            String finalizationSource
    ) {
    }

    public record SuperOverView(
            UUID tieBreakId,
            String status,
            UUID winnerTeamId,
            String winnerTeamName,
            int participantCount,
            int questionCount,
            Instant startedAt,
            Instant deadlineAt,
            Instant closedAt,
            String resolutionNote
    ) {
    }
}
