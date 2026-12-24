package com.mathverse.unit;

import com.mathverse.security.CorsConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.web.server.Cookie;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Configuration-binding proof for the session cookie and CORS defaults.
 *
 * <p>MockMvc cannot prove real servlet-container cookie emission. This test instead proves
 * that the approved YAML values bind to Spring Boot's actual {@link ServerProperties} for
 * base, local, and production profiles, and that the CORS source fails closed.
 */
class SessionCookieConfigurationTest {

    private static final String LOCAL_ORIGIN = "http://localhost:5173";

    @Test
    void baseConfiguration_bindsSecureSessionCookieDefaults() {
        ServerProperties server = bindServer("application.yml");
        var session = server.getServlet().getSession();
        var cookie = session.getCookie();

        assertThat(cookie.getName()).isEqualTo("MV_SESSION");
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isFalse();
        assertThat(cookie.getSameSite()).isEqualTo(Cookie.SameSite.LAX);
        assertThat(session.getTimeout()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void baseConfiguration_hasNoImplicitActiveProfile() {
        MockEnvironment environment = environment("application.yml");

        assertThat(environment.getProperty("spring.profiles.active")).isNull();
    }

    @Test
    void localProfile_bindsHttpCookieAndLocalCorsOrigin() {
        MockEnvironment environment = environment("application-local.yml", "application.yml");
        ServerProperties server = bindServer(environment);
        var cookie = server.getServlet().getSession().getCookie();

        assertThat(cookie.getName()).isEqualTo("MV_SESSION");
        assertThat(cookie.getHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isFalse();
        assertThat(cookie.getSameSite()).isEqualTo(Cookie.SameSite.LAX);
        assertThat(environment.getProperty("app.cors.allowed-origins")).isEqualTo(LOCAL_ORIGIN);
    }

    @Test
    void prodProfile_bindsSecureCookieAndEmptyCorsOrigins() {
        MockEnvironment environment = environment("application-prod.yml", "application.yml");
        ServerProperties server = bindServer(environment);
        var cookie = server.getServlet().getSession().getCookie();

        assertThat(cookie.getName()).isEqualTo("MV_SESSION");
        assertThat(cookie.getHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo(Cookie.SameSite.NONE);
        assertThat(environment.getProperty("app.cors.allowed-origins")).isEmpty();
    }

    @Test
    void corsConfiguration_usesExactOriginAndCredentials_withoutWildcard() {
        CorsConfigurationSource source = new CorsConfig()
                .corsConfigurationSource(LOCAL_ORIGIN + ",https://app.example.test");
        CorsConfiguration configuration = source.getCorsConfiguration(preflightRequest());

        assertThat(configuration).isNotNull();
        assertThat(configuration.getAllowCredentials()).isTrue();
        assertThat(configuration.getAllowedOrigins()).doesNotContain("*");
        assertThat(configuration.checkOrigin(LOCAL_ORIGIN)).isEqualTo(LOCAL_ORIGIN);
        assertThat(configuration.checkOrigin("https://evil.example")).isNull();
    }

    @Test
    void corsConfiguration_withNoOrigins_failsClosed() {
        CorsConfigurationSource source = new CorsConfig().corsConfigurationSource("");
        CorsConfiguration configuration = source.getCorsConfiguration(preflightRequest());

        assertThat(configuration).isNotNull();
        assertThat(configuration.getAllowCredentials()).isTrue();
        assertThat(configuration.checkOrigin(LOCAL_ORIGIN)).isNull();
    }

    @Test
    void corsConfiguration_rejectsWildcardOrigins() {
        assertThatThrownBy(() -> new CorsConfig().corsConfigurationSource("*"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("wildcards are not permitted");
    }

    private static ServerProperties bindServer(String... resources) {
        return bindServer(environment(resources));
    }

    private static ServerProperties bindServer(MockEnvironment environment) {
        return Binder.get(environment)
                .bind("server", Bindable.of(ServerProperties.class))
                .orElseGet(ServerProperties::new);
    }

    private static MockEnvironment environment(String... resources) {
        MockEnvironment environment = new MockEnvironment();
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        for (String resource : resources) {
            try {
                for (PropertySource<?> source : loader.load(
                        resource, new ClassPathResource(resource))) {
                    environment.getPropertySources().addLast(source);
                }
            } catch (IOException ex) {
                throw new UncheckedIOException("Failed to load " + resource, ex);
            }
        }
        return environment;
    }

    private static MockHttpServletRequest preflightRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/api/v1/auth/me");
        request.addHeader(HttpHeaders.ORIGIN, LOCAL_ORIGIN);
        request.addHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET");
        return request;
    }
}
