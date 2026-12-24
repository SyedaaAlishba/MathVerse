package com.mathverse.team;

import java.util.List;

/**
 * Team summary returned inside a CSV preview response. Never contains passwords.
 */
public record TeamImportTeamView(
        String teamLoginId,
        String teamName,
        String registrationReference,
        List<TeamImportMemberView> members
) {
}
