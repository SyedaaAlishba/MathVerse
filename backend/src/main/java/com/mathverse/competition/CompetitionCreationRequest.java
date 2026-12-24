package com.mathverse.competition;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Request body for creating a fresh competition after the previous one has
 * ended. Admin independently chooses teams and questions; nothing is reused
 * automatically. {@code questionAssignments} keys are round numbers ("1".."4");
 * values are question ids (existing and/or newly imported master questions).
 */
public record CompetitionCreationRequest(
        String name,
        List<UUID> teamIds,
        Map<String, List<UUID>> questionAssignments
) {

    public CompetitionCreationRequest(String name) {
        this(name, null, null);
    }
}
