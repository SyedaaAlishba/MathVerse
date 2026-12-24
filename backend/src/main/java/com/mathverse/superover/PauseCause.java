package com.mathverse.superover;

/**
 * Pause cause tracking for Super Over pause/resume mechanics.
 * Distinguishes between independent admin pause and competition-wide global pause,
 * enabling correct resume behavior that preserves independently paused Super Overs.
 */
public enum PauseCause {
    NONE,
    INDEPENDENT,
    GLOBAL
}