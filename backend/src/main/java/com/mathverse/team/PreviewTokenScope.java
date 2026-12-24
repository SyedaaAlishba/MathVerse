package com.mathverse.team;

/**
 * Import flows that use preview tokens. Each scope is isolated so a token
 * issued for one import flow can never be confirmed by another.
 */
public enum PreviewTokenScope {
    QUESTION_IMPORT,
    TEAM_IMPORT,
    SUPER_OVER_IMPORT
}
