package com.mathverse.competition;

import java.util.List;
import java.util.UUID;

/** What permanently deleting one competition would remove / preserve. */
public record CompetitionDeletionImpactView(
        UUID competitionId,
        String name,
        String status,
        int rounds,
        int teams,
        int assignedQuestions,
        int submissions,
        int scoreEvents,
        int roundScores,
        int qualifications,
        int roundParticipation,
        int superOverTieBreaks,
        int superOverQuestions,
        int superOverParticipants,
        int auditLogsReferencingCompetition,
        boolean sharedTeamsPreserved,
        boolean sharedQuestionsPreserved,
        boolean auditHistoryPreserved,
        boolean permanent,
        List<String> blockers
) {
}
