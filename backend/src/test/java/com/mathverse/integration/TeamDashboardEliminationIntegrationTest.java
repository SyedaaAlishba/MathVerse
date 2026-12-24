package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.team.TeamDashboardService;
import com.mathverse.team.TeamStateView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-PostgreSQL verification that an eliminated team is rendered from
 * persisted Qualification + round status, not from current-round participation.
 * Isolated random fixtures on mathverse_test only; nothing existing is touched.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class TeamDashboardEliminationIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    @Autowired private TeamDashboardService teamDashboardService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void eliminatedInRound3_withRound4Ready_stateIsEliminatedNotAwaitingRoom() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition();
        UUID teamId = insertTeam();
        UUID round1 = insertRound(competitionId, 1, "Mind Maze", "RESULTS_PUBLISHED");
        UUID round2 = insertRound(competitionId, 2, "Algebra Arena", "RESULTS_PUBLISHED");
        UUID round3 = insertRound(competitionId, 3, "Number Quest", "RESULTS_PUBLISHED");
        insertRound(competitionId, 4, "Data Detectives", "READY");
        // R4 was created at competition setup; ensure no accidental duplicate.

        // This team has participation/results in R1-R3 only; no R4 membership.
        insertParticipation(round1, teamId);
        insertParticipation(round2, teamId);
        insertParticipation(round3, teamId);

        insertQualification(round1, teamId, 950, 810, true);
        insertQualification(round2, teamId, 1700, 1620, true);
        insertQualification(round3, teamId, 2400, 2430, false);

        TeamStateView view = teamDashboardService.getState(teamId);

        assertThat(view.participation().status()).isEqualTo("ELIMINATED");
        assertThat(view.participation().eliminatedAtRoundNumber()).isEqualTo(3);
        assertThat(view.participation().eliminatedAtRoundName()).isEqualTo("Number Quest");
        assertThat(view.participation().cumulativePoints()).isEqualTo(2400);
        assertThat(view.participation().requiredPoints()).isEqualTo(2430);
        // Shared currently shown round is unaffected.
        assertThat(view.round()).isNotNull();
        assertThat(view.round().roundNumber()).isEqualTo(4);
    }

    // ---------------------------------------------------------------- fixtures

    private UUID activeAdminId() {
        ensureSeededAdmin();
        return adminUserRepository.findAll().stream()
                .filter(a -> a.getStatus() != null && a.getStatus().name().equals("ACTIVE"))
                .findFirst().orElseThrow().getId();
    }

    private UUID insertCompetition() {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at)
                VALUES (?::uuid, ?, 'ACTIVE', now(), now())
                """, id, "team-dashboard-elim-" + UUID.randomUUID());
        return id;
    }

    private UUID insertTeam() {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                """, id, "elim-team-" + UUID.randomUUID(), "Eliminated Team", "$2a$10$integrationtestdummyhash");
        return id;
    }

    private UUID insertRound(UUID competitionId, int roundNumber, String name, String status) {
        UUID id = UUID.randomUUID();
        boolean published = status.equals("RESULTS_PUBLISHED");
        boolean verified = published || status.equals("RESULTS_VERIFIED");
        boolean closed = published || verified || status.equals("RESULTS_PENDING")
                || status.equals("ROUND_CLOSED") || status.equals("RESULTS_VERIFIED");
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    started_at, deadline_at, closed_at, results_verified_at, results_published_at,
                                    created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?, ?, 600, ?,
                        CASE WHEN ? = 'READY' THEN NULL ELSE now() - interval '60 minutes' END,
                        CASE WHEN ? = 'READY' THEN NULL ELSE now() - interval '1 minute' END,
                        CASE WHEN ? THEN now() - interval '1 minute' ELSE NULL END,
                        CASE WHEN ? THEN now() - interval '1 minute' ELSE NULL END,
                        CASE WHEN ? THEN now() - interval '1 minute' ELSE NULL END,
                        now(), now())
                """, id, competitionId, roundNumber, name, status, status, status, closed, verified, published);
        return id;
    }

    private void insertParticipation(UUID roundId, UUID teamId) {
        jdbcTemplate.update("""
                INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, 'ELIGIBLE', now(), now())
                """, UUID.randomUUID(), roundId, teamId);
    }

    private void insertQualification(UUID roundId, UUID teamId, int cumulative, int required, boolean qualified) {
        jdbcTemplate.update("""
                INSERT INTO qualifications (id, round_id, team_id, cumulative_points, required_points,
                                            qualified, verified_by, verified_at, created_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?::uuid, now(), now())
                """, UUID.randomUUID(), roundId, teamId, cumulative, required, qualified, activeAdminId());
    }

    private void assertTestDatabaseOnly() throws java.sql.SQLException {
        try (var connection = jdbcTemplate.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL())
                    .isEqualTo("jdbc:postgresql://localhost:5432/mathverse_test");
        }
    }

    private void ensureSeededAdmin() {
        List<AdminUser> admins = adminUserRepository.findAll();
        if (admins.isEmpty()) {
            jdbcTemplate.update("""
                    INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                    VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                    """, UUID.randomUUID(), "test-seeded-admin", "$2a$10$integrationtestdummyhash",
                    "Test Seeded Admin");
        }
    }
}
