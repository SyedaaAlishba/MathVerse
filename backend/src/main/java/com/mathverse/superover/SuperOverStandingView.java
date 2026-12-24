package com.mathverse.superover;

import java.util.UUID;

/** Terminal Super Over aggregate standing; never includes per-question correctness. */
public record SuperOverStandingView(UUID teamId, String teamName, int score) {
}
