package com.mathverse.admin;

import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminService;
import com.mathverse.admin.AdminMonitoringResponse;
import com.mathverse.audit.AuditLogPageResponse;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.auth.AuthPrincipal.Role;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/**
 * Admin-only operational endpoints (API Specification §15).
 *
 * <ul>
 *   <li>{@code GET /api/v1/admin/audit-logs} — paginated audit records.</li>
 *   <li>{@code GET /api/v1/admin/monitoring} — operational monitoring snapshot.</li>
 * </ul>
 *
 * <p>Both endpoints are ADMIN-scoped and require the caller to resolve to an
 * existing ACTIVE {@code AdminUser}. All responses use the shared API error
 * contract; success responses never expose credentials, secrets, or answer keys.
 */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminService adminService;
    private final AdminUserRepository adminUserRepository;

    @Autowired
    public AdminController(AdminService adminService, AdminUserRepository adminUserRepository) {
        this.adminService = adminService;
        this.adminUserRepository = adminUserRepository;
    }

    /**
     * API Specification §15.1 — paginated audit records for authorized admins.
     * Optional filters: actor, action, entity type, entity id, date range.
     */
    @GetMapping("/audit-logs")
    public AuditLogPageResponse getAuditLogs(
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "50") int size,
            @RequestParam(name = "actorId", required = false) UUID actorId,
            @RequestParam(name = "action", required = false) String action,
            @RequestParam(name = "entityType", required = false) String entityType,
            @RequestParam(name = "entityId", required = false) UUID entityId,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = resolveAdmin(principal);
        Instant fromInstant = parseInstant(from, "from");
        Instant toInstant = parseInstant(to, "to");
        return adminService.searchAuditLogs(actorId, action, entityType, entityId, fromInstant, toInstant, page, size);
    }

    /**
     * API Specification §15.2 — permitted operational monitoring information.
     */
    @GetMapping("/monitoring")
    public AdminMonitoringResponse getMonitoring(@AuthenticationPrincipal AuthPrincipal principal) {
        AdminUser admin = resolveAdmin(principal);
        return adminService.getMonitoringSnapshot();
    }

    private AdminUser resolveAdmin(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != Role.ADMIN) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        AdminUser admin = adminUserRepository.findById(principal.id())
                .orElseThrow(() -> new ForbiddenOperationException("Authorized active Admin is required"));
        if (admin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        return admin;
    }

    private static Instant parseInstant(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (RuntimeException exception) {
            throw new InvalidRequestException(field + " must be a valid ISO-8601 instant");
        }
    }
}
