package com.mathverse.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(HealthReadinessDbDownIntegrationTest.DownDbHealthConfig.class)
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class HealthReadinessDbDownIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    @TestConfiguration
    static class DownDbHealthConfig {
        @Bean("dbHealthContributor")
        HealthIndicator dbHealthContributor() {
            return () -> Health.down().build();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void readinessEndpoint_returnsDownWhenDatabaseIsUnavailable_livenessRemainsUp() throws Exception {
        MvcResult readiness = mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist())
                .andReturn();

        MvcResult liveness = mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist())
                .andReturn();

        assertNoInternalDetails(readiness);
        assertNoInternalDetails(liveness);
    }

    @Test
    void overallHealth_returnsDownWhenDatabaseIsUnavailableWithoutLeakingDetails() throws Exception {
        MvcResult health = mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist())
                .andReturn();

        assertNoInternalDetails(health);
    }

    private static void assertNoInternalDetails(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain("components")
                .doesNotContain("details")
                .doesNotContain("diskSpace")
                .doesNotContain("hikari")
                .doesNotContain("jdbc:")
                .doesNotContain("password")
                .doesNotContain("exception")
                .doesNotContain("stackTrace")
                .doesNotContain("SQLException")
                .doesNotContain("connection");
    }
}
