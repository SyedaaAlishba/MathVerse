package com.mathverse.audit;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Admin-facing audit log DTO (API Specification §15.1). Never contains credentials,
 * session material, or answer-key data; only operational fields and a sanitized details map.
 */
public record AuditLogDto(
        UUID id,
        String action,
        String entityType,
        UUID entityId,
        UUID actorAdminId,
        String actorAdminDisplayName,
        UUID actorTeamId,
        String actorTeamLoginId,
        Map<String, Object> details,
        Instant createdAt
) {
}
