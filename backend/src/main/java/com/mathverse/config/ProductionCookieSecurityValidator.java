package com.mathverse.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fail-fast guard for production session-cookie security.
 * <p>
 * In production ({@code SPRING_PROFILES_ACTIVE=prod}) the session cookie
 * {@code SESSION_COOKIE_SECURE} (mapped to
 * {@code server.servlet.session.cookie.secure}) is mandatory: session cookies must
 * only be sent over HTTPS. If production configuration disables cookie security,
 * the application fails to start instead of silently emitting insecure cookies.
 * <p>
 * Local development keeps the default {@code secure=false} so cookies work over
 * plain HTTP on localhost; this guard is only active in the prod profile.
 */
@Component
@Profile("prod")
public class ProductionCookieSecurityValidator {

    private final boolean cookieSecure;

    public ProductionCookieSecurityValidator(
            @Value("${server.servlet.session.cookie.secure:true}") boolean cookieSecure) {
        this.cookieSecure = cookieSecure;
    }

    @PostConstruct
    void validateProductionCookieSecurity() {
        requireSecureCookie(cookieSecure);
    }

    /**
     * Throws {@link IllegalStateException} when cookie security is disabled in
     * production. Exposed as a static helper so the guard can be exercised without
     * booting a full application context.
     */
    static void requireSecureCookie(boolean cookieSecure) {
        if (!cookieSecure) {
            throw new IllegalStateException(
                    "SESSION_COOKIE_SECURE=true is mandatory in production (SPRING_PROFILES_ACTIVE=prod). "
                            + "Session cookie security is disabled; set SESSION_COOKIE_SECURE=true before starting.");
        }
    }
}
