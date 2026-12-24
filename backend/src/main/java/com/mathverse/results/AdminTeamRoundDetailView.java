package com.mathverse.results;

import com.mathverse.round.RoundStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Admin-only question-wise breakdown for one team in one CLOSED round. The
 * service never builds this payload unless the round is closed, so selected
 * options, correct options, correctness and awarded points cannot leak while a
 * round is running or paused.
 */
public record AdminTeamRoundDetailView(
        UUID competitionId,
        UUID roundId,
        int roundNumber,
        String roundName,
        RoundStatus roundStatus,
        UUID teamId,
        String teamName,
        int roundPoints,
        int correctAnswers,
        int submittedAnswers,
        Integer roundRank,
        List<QuestionResult> questions
) {

    public record QuestionResult(
            UUID questionId,
            String questionText,
            String difficulty,
            String contentFormat,
            String mediaUrl,
            String mediaAltText,
            int points,
            OptionView selectedOption,
            OptionView correctOption,
            String status,
            int pointsEarned,
            Instant submittedAt
    ) {
    }

    public record OptionView(
            UUID optionId,
            String optionLabel,
            String optionText,
            String contentFormat,
            String mediaUrl,
            String mediaAltText
    ) {
    }
}
