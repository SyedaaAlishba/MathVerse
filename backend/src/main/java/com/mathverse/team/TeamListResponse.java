package com.mathverse.team;

import java.util.List;

/**
 * Stable custom response envelope for admin team listings.
 */
public record TeamListResponse(
        List<TeamDto> content,
        TeamPageInfo page
) {
}
