package com.mathverse.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class HealthEndpointIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthEndpoint_anonymousGet_returnsUpWithoutInternalDetails() throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist())
                .andReturn();

        assertNoInternalDetails(result);
    }

    @Test
    void livenessEndpoint_anonymousGet_returnsUpWithoutInternalDetails() throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist())
                .andReturn();

        assertNoInternalDetails(result);
    }

    @Test
    void readinessEndpoint_anonymousGet_returnsUpWhenDatabaseIsHealthy() throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist())
                .andReturn();

        assertNoInternalDetails(result);
    }

    @Test
    void healthEndpoints_doNotRequireAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    @Test
    void healthEndpoints_postIsNotPubliclyAccessible() throws Exception {
        // GET is permitted anonymously; POST must not be treated as a public health probe.
        // CSRF is enabled globally (health endpoints are not CSRF-exempt), so anonymous POST is rejected.
        mockMvc.perform(post("/actuator/health"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/actuator/health/liveness"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/actuator/health/readiness"))
                .andExpect(status().isForbidden());
    }

    @Test
    void protectedApiEndpoints_remainProtected() throws Exception {
        mockMvc.perform(get("/api/v1/admin/monitoring"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    private static void assertNoInternalDetails(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain("components")
                .doesNotContain("details")
                .doesNotContain("db")
                .doesNotContain("diskSpace")
                .doesNotContain("hikari")
                .doesNotContain("jdbc:")
                .doesNotContain("password")
                .doesNotContain("exception")
                .doesNotContain("stackTrace");
    }
}
