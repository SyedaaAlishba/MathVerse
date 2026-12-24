package com.mathverse.question;

import java.util.List;
import java.util.UUID;

/** Result of a confirmed Super Over question bulk import. */
public record SuperOverQuestionImportConfirmResponse(
        boolean imported,
        int importedCount,
        int totalRowCount,
        List<UUID> createdQuestionIds
) {
    public SuperOverQuestionImportConfirmResponse(boolean imported, int importedCount, int totalRowCount) {
        this(imported, importedCount, totalRowCount, List.of());
    }

    public SuperOverQuestionImportConfirmResponse {
        createdQuestionIds = createdQuestionIds == null ? List.of() : List.copyOf(createdQuestionIds);
    }
}
