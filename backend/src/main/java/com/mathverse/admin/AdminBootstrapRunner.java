package com.mathverse.admin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Startup hook for secure one-time initial-Admin bootstrap.
 *
 * <p>Runs only when an explicitly provided bootstrap username + password are
 * present in {@code ADMIN_BOOTSTRAP_USERNAME} / {@code ADMIN_BOOTSTRAP_PASSWORD}
 * (or the equivalent Spring properties); no credentials are hardcoded. Creation
 * itself is refused by {@link AdminBootstrapService} when an ACTIVE Admin
 * already exists. No credentials, hashes, or identities are logged.
 */
@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final AdminBootstrapService adminBootstrapService;
    private final boolean production;
    private final String username;
    private final String password;

    public AdminBootstrapRunner(
            AdminBootstrapService adminBootstrapService,
            Environment environment,
            @Value("${ADMIN_BOOTSTRAP_USERNAME:}") String username,
            @Value("${ADMIN_BOOTSTRAP_PASSWORD:}") String password
    ) {
        this.adminBootstrapService = Objects.requireNonNull(adminBootstrapService, "adminBootstrapService must not be null");
        this.production = environment != null && environment.acceptsProfiles(Profiles.of("prod"));
        this.username = username == null ? "" : username;
        this.password = password == null ? "" : password;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean usernamePresent = !username.isBlank();
        boolean passwordPresent = !password.isBlank();

        if (usernamePresent != passwordPresent) {
            String message = "Admin bootstrap configuration is incomplete. Set both ADMIN_BOOTSTRAP_USERNAME and ADMIN_BOOTSTRAP_PASSWORD, or leave both unset.";
            if (production) {
                throw new IllegalStateException(message);
            }
            log.warn("Initial admin bootstrap: incomplete bootstrap credentials provided; skipping. Set both ADMIN_BOOTSTRAP_USERNAME and ADMIN_BOOTSTRAP_PASSWORD, or leave both unset.");
            return;
        }

        AdminBootstrapOutcome outcome = adminBootstrapService.bootstrapInitialAdmin(username, password);
        switch (outcome) {
            case CREATED ->
                    log.info("Initial admin bootstrap: created exactly one ACTIVE Admin.");
            case SKIPPED_ACTIVE_ADMIN_EXISTS ->
                    log.info("Initial admin bootstrap: an ACTIVE Admin already exists; skipping.");
            case SKIPPED_CREDENTIALS_NOT_PROVIDED -> {
                log.info("Initial admin bootstrap: no bootstrap credentials provided; skipping.");
                if (production) {
                    log.warn("Initial admin bootstrap: no ACTIVE Admin exists and bootstrap credentials are not configured. Admin login will be unavailable until an Admin is created through a controlled bootstrap.");
                }
            }
            case SKIPPED_USERNAME_CONFLICT ->
                    log.warn("Initial admin bootstrap: requested username is already taken; skipping.");
        }
    }
}
