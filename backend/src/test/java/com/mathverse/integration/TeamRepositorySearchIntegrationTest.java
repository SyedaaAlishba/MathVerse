package com.mathverse.integration;

import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Focused verification of the team search JPQL, including case-insensitive matching,
 * combined status filtering, and pagination. Gated on {@code TEST_DB_PASSWORD} like the
 * other real-PostgreSQL integration tests.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class TeamRepositorySearchIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";
    private static final String MARKER_PREFIX = "TeamRepositorySearchIntegrationTest::";

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Environment environment;

    private String marker;
    private String uniqueNameToken;

    @BeforeEach
    void setUp() {
        assertTestDatabaseOnly();
        marker = MARKER_PREFIX + UUID.randomUUID();
        uniqueNameToken = "Zeta" + UUID.randomUUID().toString().replace("-", "");
        insertTeam(marker + "-alpha", uniqueNameToken + " Squad", TeamStatus.ACTIVE);
        insertTeam(marker + "-beta", uniqueNameToken + " Group", TeamStatus.INACTIVE);
        insertTeam(marker + "-gamma", uniqueNameToken + " Legends", TeamStatus.ACTIVE);
    }

    @AfterEach
    void tearDown() {
        assertTestDatabaseOnly();
        jdbcTemplate.update("DELETE FROM teams WHERE team_login_id LIKE ?", MARKER_PREFIX + "%");
    }

    @Test
    void searchByLoginOrName_matchesLoginIdCaseInsensitively() {
        Page<Team> page = teamRepository.searchByLoginOrName(marker.toUpperCase(), PageRequest.of(0, 10));

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).allSatisfy(team ->
                assertThat(team.getTeamLoginId()).startsWithIgnoringCase(marker));
    }

    @Test
    void searchByLoginOrName_isCaseInsensitiveAndPaginated() {
        Page<Team> page = teamRepository.searchByLoginOrName(
                uniqueNameToken.toLowerCase(), PageRequest.of(0, 1));

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).getTeamName())
                .containsIgnoringCase(uniqueNameToken);
    }

    @Test
    void searchByLoginOrNameAndStatus_combinesCaseInsensitiveSearchAndStatus() {
        Page<Team> page = teamRepository.searchByLoginOrNameAndStatus(
                uniqueNameToken.toUpperCase(), TeamStatus.ACTIVE, PageRequest.of(0, 10));

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).allSatisfy(team -> {
            assertThat(team.getStatus()).isEqualTo(TeamStatus.ACTIVE);
            assertThat(team.getTeamName()).containsIgnoringCase(uniqueNameToken);
        });
    }

    @Test
    void searchByLoginOrNameAndStatus_filtersOutOtherStatuses() {
        Page<Team> page = teamRepository.searchByLoginOrNameAndStatus(
                uniqueNameToken.toLowerCase(), TeamStatus.INACTIVE, PageRequest.of(0, 10));

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).getTeamName())
                .containsIgnoringCase(uniqueNameToken);
    }

    private void insertTeam(String loginId, String teamName, TeamStatus status) {
        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, registration_reference,
                                   password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, NULL, ?, ?, now(), now())
                """, UUID.randomUUID(), loginId, teamName, "test-password-hash", status.name());
    }

    private void assertTestDatabaseOnly() {
        String dataSourceUrl = environment.getProperty("spring.datasource.url", "");
        String flywayUrl = environment.getProperty("spring.flyway.url", "");

        assertThat(dataSourceUrl)
                .as("test datasource must target only mathverse_test")
                .isEqualTo(TEST_DATASOURCE_URL);
        assertThat(flywayUrl)
                .as("test Flyway target must be only mathverse_test")
                .isEqualTo(TEST_DATASOURCE_URL);
        assertThat(dataSourceUrl).isNotEqualTo("jdbc:postgresql://localhost:5432/mathverse");
        assertThat(flywayUrl).isNotEqualTo("jdbc:postgresql://localhost:5432/mathverse");
        assertThat(environment.getProperty("spring.flyway.clean-disabled", Boolean.class, false)).isTrue();
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto", "validate")).isEqualTo("validate");
    }
}
