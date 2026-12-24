package com.mathverse.admin;

/**
 * Result of an initial-Admin bootstrap attempt. Never carries credentials.
 */
public enum AdminBootstrapOutcome {
    /** Exactly one ACTIVE Admin was created. */
    CREATED,
    /** An ACTIVE Admin already exists; nothing was created or modified. */
    SKIPPED_ACTIVE_ADMIN_EXISTS,
    /** No bootstrap username/password was provided; nothing was created. */
    SKIPPED_CREDENTIALS_NOT_PROVIDED,
    /** The requested username is already taken by a non-ACTIVE Admin; nothing was created. */
    SKIPPED_USERNAME_CONFLICT
}
