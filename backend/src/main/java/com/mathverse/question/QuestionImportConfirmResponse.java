package com.mathverse.question;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Result of a confirmed competition-wide question import. */
public record QuestionImportConfirmResponse(
        boolean imported,
        int importedCount,
        int totalRowCount,
        List<UUID> createdQuestionIds,
        Map<Integer, Integer> importedByRound
) {
    public QuestionImportConfirmResponse(boolean imported, int importedCount, int totalRowCount) {
        this(imported, importedCount, totalRowCount, List.of(), Map.of());
    }

    public QuestionImportConfirmResponse {
        createdQuestionIds = createdQuestionIds == null ? List.of() : List.copyOf(createdQuestionIds);
        importedByRound = importedByRound == null ? Map.of() : Map.copyOf(importedByRound);
    }
}
