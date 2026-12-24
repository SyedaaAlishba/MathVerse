package com.mathverse.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for the production session-cookie security fail-fast guard.
 * The guard bean itself is only active in the prod profile, so its logic is
 * exercised directly here without booting an application context.
 */
class ProductionCookieSecurityValidatorTest {

    @Test
    void productionRejectsDisabledCookieSecurity() {
        assertThatThrownBy(() -> ProductionCookieSecurityValidator.requireSecureCookie(false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SESSION_COOKIE_SECURE=true is mandatory in production");
    }

    @Test
    void productionAcceptsEnabledCookieSecurity() {
        assertThatCode(() -> ProductionCookieSecurityValidator.requireSecureCookie(true))
                .doesNotThrowAnyException();
    }
}
