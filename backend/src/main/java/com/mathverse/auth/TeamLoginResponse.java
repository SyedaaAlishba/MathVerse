package com.mathverse.auth;

import java.util.UUID;

/**
 * Successful team login response (API Specification §3.4: "authenticated team identity
 * and role"). A dedicated DTO so the {@code Team} entity — and its {@code passwordHash} —
 * can never be serialized into an API response (§19).
 *
 * @param teamId   {@code Team.id} (UUID)
 * @param loginId  {@code Team.teamLoginId}
 * @param teamName {@code Team.teamName}
 * @param role     always {@code TEAM} (§3.1)
 */
public record TeamLoginResponse(
        UUID teamId,
        String loginId,
        String teamName,
        String role) {
}
