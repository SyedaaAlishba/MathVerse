package com.mathverse.team;

import java.util.List;
import java.util.UUID;

/**
 * Response returned after a confirmed CSV import executes.
 * {@code importedTeams} lists newly created teams so Admin can select them
 * for a new competition; existing CSV validation + import behavior is
 * unchanged. {@code importedTeams} may be empty only if nothing was imported.
 */
public record TeamImportConfirmResponse(
        boolean imported,
        int importedCount,
        List<ImportedTeamView> importedTeams
) {

    public TeamImportConfirmResponse(boolean imported, int importedCount) {
        this(imported, importedCount, List.of());
    }

    public record ImportedTeamView(
            UUID teamId,
            String teamLoginId,
            String teamName,
            String registrationReference
    ) {
    }
}
