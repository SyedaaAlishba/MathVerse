package com.mathverse.team;

import java.util.UUID;

/**
 * One published round result for the authenticated team only (API Specification
 * v1.2 §10.1 GET /team/results). No answer keys, per-question detail, internal
 * scoring/verification metadata, or other teams' data.
 */
public record TeamRoundResultView(
        UUID roundId,
        int roundNumber,
        String status,
        int totalPoints,
        int cumulativePoints,
        TeamQualificationView qualification
) {
    /** API v1.2 qualification summary; {@code threshold} is null when not applicable. */
    public record TeamQualificationView(
            String status,
            Integer threshold
    ) {
    }
}
