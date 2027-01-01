package com.mathverse.superover;

import java.util.UUID;

/**
 * Terminal Super Over aggregate standing; never includes per-question correctness.
 * {@code placement} is the team's dynamic competition rank (1st, 2nd, 3rd, ...) computed
 * server-side from Super Over runtime data. The existing Super Over winner is always
 * placement 1; remaining teams are ranked on score, then correct answers, then earliest
 * accepted correct submission, with teams sharing a position on an exact tie.
 */
public record SuperOverStandingView(UUID teamId, String teamName, int score, Integer placement) {
}
