package com.mathverse.audit;

import com.mathverse.admin.AdminUser;
import com.mathverse.team.Team;
import jakarta.persistence.criteria.Predicate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AuditLogService {

    private static final Set<String> FORBIDDEN_DETAIL_KEYS = Set.of(
            "password",
            "password_hash",
            "passwordhash",
            "raw_password",
            "new_password",
            "newpassword",
            "new_temporary_password",
            "newtemporarypassword",
            "temporary_password",
            "temporarypassword",
            "reset_password",
            "resetpassword",
            "old_password",
            "oldpassword",
            "current_password",
            "currentpassword",
            "secret",
            "token",
            "access_token",
            "refresh_token",
            "session_id",
            "sessionid",
            "cookie",
            "csrf",
            "csrf_token",
            "authorization"
    );

    private final AuditLogRepository auditLogRepository;
    private final Clock clock;

    @Autowired
    public AuditLogService(AuditLogRepository auditLogRepository) {
        this(auditLogRepository, Clock.systemUTC());
    }

    public AuditLogService(AuditLogRepository auditLogRepository, Clock clock) {
        this.auditLogRepository = Objects.requireNonNull(auditLogRepository, "auditLogRepository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public AuditLog recordAdminEvent(
            AdminUser actorAdmin,
            String action,
            String entityType,
            UUID entityId,
            Map<String, Object> details
    ) {
        Objects.requireNonNull(actorAdmin, "actorAdmin must not be null");
        return persistAuditLog(actorAdmin, null, action, entityType, entityId, details);
    }

    @Transactional
    public AuditLog recordTeamEvent(
            Team actorTeam,
            String action,
            String entityType,
            UUID entityId,
            Map<String, Object> details
    ) {
        Objects.requireNonNull(actorTeam, "actorTeam must not be null");
        return persistAuditLog(null, actorTeam, action, entityType, entityId, details);
    }

    @Transactional
    public AuditLog recordSystemEvent(
            String action,
            String entityType,
            UUID entityId,
            Map<String, Object> details
    ) {
        return persistAuditLog(null, null, action, entityType, entityId, details);
    }

    @Transactional(readOnly = true)
    public List<AuditLog> getAuditLogsForEntity(String entityType, UUID entityId) {
        String validEntityType = requireNonBlank(entityType, "entityType");
        Objects.requireNonNull(entityId, "entityId must not be null");
        return auditLogRepository.findByEntityTypeAndEntityIdOrderByCreatedAtDesc(validEntityType, entityId);
    }

    @Transactional(readOnly = true)
    public List<AuditLog> getAuditLogsByAction(String action) {
        String validAction = requireNonBlank(action, "action");
        return auditLogRepository.findByActionOrderByCreatedAtDesc(validAction);
    }

    private static final int DEFAULT_AUDIT_PAGE_SIZE = 50;
    private static final int MAX_AUDIT_PAGE_SIZE = 100;

    /**
     * Paginated, filtered audit-log search for authorized admins (API Specification §15.1).
     * Filters: actor id (admin or team), action, entity type, entity id, created-at range.
     */
    @Transactional(readOnly = true)
    public AuditLogPageResponse searchAuditLogs(
            UUID actorId,
            String action,
            String entityType,
            UUID entityId,
            Instant from,
            Instant to,
            int page,
            int size) {
        int safePage = page < 0 ? 0 : page;
        int safeSize = size < 1 ? DEFAULT_AUDIT_PAGE_SIZE : Math.min(size, MAX_AUDIT_PAGE_SIZE);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));

        Specification<AuditLog> specification = (root, query, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (action != null && !action.isBlank()) {
                predicates.add(criteriaBuilder.equal(root.get("action"), action.trim()));
            }
            if (entityType != null && !entityType.isBlank()) {
                predicates.add(criteriaBuilder.equal(root.get("entityType"), entityType.trim()));
            }
            if (entityId != null) {
                predicates.add(criteriaBuilder.equal(root.get("entityId"), entityId));
            }
            if (from != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(criteriaBuilder.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            if (actorId != null) {
                predicates.add(criteriaBuilder.or(
                        criteriaBuilder.equal(root.get("actorAdmin").get("id"), (Object) actorId),
                        criteriaBuilder.equal(root.get("actorTeam").get("id"), (Object) actorId)));
            }
            jakarta.persistence.criteria.Predicate predicate = predicates.isEmpty()
                    ? criteriaBuilder.conjunction()
                    : criteriaBuilder.and(predicates.toArray(new Predicate[0]));
            return predicate;
        };

        Page<AuditLog> result = auditLogRepository.findAll(specification, pageable);
        List<AuditLogDto> content = result.getContent().stream()
                .map(this::toDto)
                .collect(Collectors.toList());
        AuditLogPageResponse.AuditLogPageInfo pageInfo = new AuditLogPageResponse.AuditLogPageInfo(
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                result.isFirst(),
                result.isLast(),
                result.isEmpty());
        return new AuditLogPageResponse(content, pageInfo);
    }

    private AuditLogDto toDto(AuditLog auditLog) {
        AdminUser actorAdmin = auditLog.getActorAdmin();
        Team actorTeam = auditLog.getActorTeam();
        return new AuditLogDto(
                auditLog.getId(),
                auditLog.getAction(),
                auditLog.getEntityType(),
                auditLog.getEntityId(),
                actorAdmin == null ? null : actorAdmin.getId(),
                actorAdmin == null ? null : actorAdmin.getDisplayName(),
                actorTeam == null ? null : actorTeam.getId(),
                actorTeam == null ? null : actorTeam.getTeamLoginId(),
                auditLog.getDetails(),
                auditLog.getCreatedAt());
    }

    private AuditLog persistAuditLog(
            AdminUser actorAdmin,
            Team actorTeam,
            String action,
            String entityType,
            UUID entityId,
            Map<String, Object> details
    ) {
        return auditLogRepository.save(buildAuditLog(actorAdmin, actorTeam, action, entityType, entityId, details));
    }

    public AuditLog buildAdminEvent(
            AdminUser actorAdmin,
            String action,
            String entityType,
            UUID entityId,
            Map<String, Object> details
    ) {
        Objects.requireNonNull(actorAdmin, "actorAdmin must not be null");
        return buildAuditLog(actorAdmin, null, action, entityType, entityId, details);
    }

    private AuditLog buildAuditLog(
            AdminUser actorAdmin,
            Team actorTeam,
            String action,
            String entityType,
            UUID entityId,
            Map<String, Object> details
    ) {
        String validAction = requireNonBlank(action, "action");
        String validEntityType = requireNonBlank(entityType, "entityType");
        Map<String, Object> safeDetails = validateAndCopyDetails(details);

        return new AuditLog(
                actorAdmin,
                actorTeam,
                validAction,
                validEntityType,
                entityId,
                safeDetails,
                Instant.now(clock)
        );
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static Map<String, Object> validateAndCopyDetails(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return null;
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : details.entrySet()) {
            String key = validateKey(entry.getKey());
            copy.put(key, validateAndCopyValue(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Object validateAndCopyValue(Object value) {
        if (value instanceof Map<?, ?> nestedMap) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : nestedMap.entrySet()) {
                String key = validateKey(entry.getKey() == null ? null : entry.getKey().toString());
                copy.put(key, validateAndCopyValue(entry.getValue()));
            }
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof Collection<?> collection) {
            List<Object> copy = new ArrayList<>(collection.size());
            for (Object item : collection) {
                copy.add(validateAndCopyValue(item));
            }
            return Collections.unmodifiableList(copy);
        }
        return value;
    }

    private static String validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Audit detail keys must not be blank");
        }
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        if (FORBIDDEN_DETAIL_KEYS.contains(normalized)) {
            throw new IllegalArgumentException("Sensitive credential key not allowed in audit details: " + key);
        }
        return key;
    }
}
