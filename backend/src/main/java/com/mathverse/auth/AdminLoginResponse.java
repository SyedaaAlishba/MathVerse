package com.mathverse.auth;

import java.util.UUID;

/**
 * Successful admin login response (API Specification §3.4: "authenticated admin identity
 * and role"). A dedicated DTO so the {@code AdminUser} entity — and its
 * {@code passwordHash} — can never be serialized into an API response (§19).
 *
 * @param userId    {@code AdminUser.id} (UUID)
 * @param username  {@code AdminUser.username}
 * @param displayName {@code AdminUser.displayName}
 * @param role      always {@code ADMIN} (§3.1)
 */
public record AdminLoginResponse(
        UUID userId,
        String username,
        String displayName,
        String role) {
}
