package com.mathverse.team;

import java.util.List;

public record TeamImportRecord(
        String teamLoginId,
        String teamName,
        String registrationReference,
        String rawPassword,
        List<MemberImportRecord> members
) {
    public record MemberImportRecord(
            String memberName,
            String memberRegistrationReference
    ) {
    }
}
