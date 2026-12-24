package com.mathverse.team;

/**
 * Member summary returned inside a CSV preview response. Never contains passwords.
 */
public record TeamImportMemberView(
        String memberName,
        String memberRegistrationReference
) {
}
