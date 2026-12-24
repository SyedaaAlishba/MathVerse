package com.mathverse.admin;

import com.mathverse.audit.AuditLogService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Secure one-time initial-Admin bootstrap.
 *
 * <p>Creates exactly one {@link AdminUserStatus#ACTIVE ACTIVE} Admin only when no
 * ACTIVE Admin already exists. Credentials are supplied by the caller (environment
 * injected at startup); nothing is hardcoded, logged, returned, or audited.
 *
 * <p>The raw password is hashed with the application's existing BCrypt
 * {@link PasswordEncoder}; only the BCrypt hash is persisted. Check-then-insert is
 * serialized with a transaction-scoped advisory lock and re-checked under the
 * lock; the database unique username constraint remains the final backstop.
 * Nothing else (team authentication, login APIs, existing Admins) is touched.
 */
@Service
public class AdminBootstrapService {

    static final String BOOTSTRAP_AUDIT_ACTION = "ADMIN_BOOTSTRAP_CREATED";
    static final String BOOTSTRAP_AUDIT_ENTITY_TYPE = "ADMIN_USER";
    static final String DEFAULT_DISPLAY_NAME = "Administrator";

    /** BCrypt only processes the first 72 bytes; reject longer input safely. */
    private static final int BCRYPT_MAX_PASSWORD_BYTES = 72;
    private static final int USERNAME_MAX_LENGTH = 100;

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;

    public AdminBootstrapService(
            AdminUserRepository adminUserRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService
    ) {
        this.adminUserRepository = Objects.requireNonNull(adminUserRepository, "adminUserRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
    }

    /**
     * Bootstraps the initial Admin when none is ACTIVE.
     *
     * @param username    requested Admin username (trimmed; never logged)
     * @param rawPassword raw password (hashed with BCrypt; never stored or logged in clear form)
     * @return outcome; {@link AdminBootstrapOutcome#SKIPPED_ACTIVE_ADMIN_EXISTS}
     *         when an ACTIVE Admin already exists
     */
    @Transactional
    public AdminBootstrapOutcome bootstrapInitialAdmin(String username, String rawPassword) {
        if (adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)) {
            return AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS;
        }

        if (username == null || username.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            return AdminBootstrapOutcome.SKIPPED_CREDENTIALS_NOT_PROVIDED;
        }

        String normalizedUsername = username.trim();
        validateInputs(normalizedUsername, rawPassword);

        adminUserRepository.acquireBootstrapWriteLock();

        // Re-check under the lock; a concurrent bootstrap may have finished first.
        if (adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)) {
            return AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS;
        }

        if (adminUserRepository.existsByUsername(normalizedUsername)) {
            return AdminBootstrapOutcome.SKIPPED_USERNAME_CONFLICT;
        }

        String passwordHash = passwordEncoder.encode(rawPassword);

        AdminUser admin = new AdminUser();
        admin.setUsername(normalizedUsername);
        admin.setPasswordHash(passwordHash);
        admin.setDisplayName(DEFAULT_DISPLAY_NAME);
        admin.setStatus(AdminUserStatus.ACTIVE);
        Instant now = Instant.now();
        admin.setCreatedAt(now);
        admin.setUpdatedAt(now);

        AdminUser saved = adminUserRepository.saveAndFlush(admin);

        auditLogService.recordSystemEvent(
                BOOTSTRAP_AUDIT_ACTION,
                BOOTSTRAP_AUDIT_ENTITY_TYPE,
                saved.getId(),
                Map.of("source", "INITIAL_BOOTSTRAP")
        );

        return AdminBootstrapOutcome.CREATED;
    }

    private static void validateInputs(String normalizedUsername, String rawPassword) {
        if (normalizedUsername.length() > USERNAME_MAX_LENGTH) {
            throw new IllegalArgumentException("Admin bootstrap username exceeds maximum length");
        }
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_PASSWORD_BYTES) {
            throw new IllegalArgumentException("Admin bootstrap password exceeds maximum length");
        }
    }
}
