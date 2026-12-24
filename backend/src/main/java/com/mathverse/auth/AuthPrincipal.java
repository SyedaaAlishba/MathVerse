package com.mathverse.auth;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * Authenticated principal stored in the HTTP session after a successful login.
 *
 * <p>This type intentionally contains only identity and role information. It never
 * carries a password, password hash, session identifier, or CSRF token.
 */
public record AuthPrincipal(
        UUID id,
        String loginId,
        String displayName,
        Role role) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public AuthPrincipal {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(loginId, "loginId must not be null");
        Objects.requireNonNull(displayName, "displayName must not be null");
        Objects.requireNonNull(role, "role must not be null");
    }

    public String authority() {
        return "ROLE_" + role.name();
    }

    public enum Role {
        ADMIN,
        TEAM
    }
}
