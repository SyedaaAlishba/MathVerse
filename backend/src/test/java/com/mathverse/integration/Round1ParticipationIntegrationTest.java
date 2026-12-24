package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.round.RoundService;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-PostgreSQL verification that starting Round 1 initializes duplicate-safe
 * {@code ELIGIBLE} {@code round_participation} rows for ACTIVE teams in the
 * round's competition, without touching inactive, other-competition, or
 * pre-existing participation. R2-R4 qualification behavior is covered by
 * {@link QualificationServiceIntegrationTest}; this test keeps scope to Round 1.
 *
 * <p>Fixtures use random UUIDs; append-only records are not deleted; no
 * triggers are disabled; no constraints are weakened. Gated on
 * {@code TEST_DB_PASSWORD}; runs only against {@code mathverse_test}.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class Round1ParticipationIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";

    @Autowired
    private RoundService roundService;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ================================================================ Round 1

    @Test
    void round1Start_createsEligibleForActiveTeams_excludesInactiveAndOtherCompetitionTeams() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("r1-participation");
        UUID round1 = insertRound(competitionId, 1, "READY");
        UUID otherCompetitionId = insertCompetition("r1-other-competition");
        UUID otherRound = insertRound(otherCompetitionId, 1, "READY");

        UUID activeTeam1 = insertTeam("active-1", TeamStatus.ACTIVE.name());
        UUID activeTeam2 = insertTeam("active-2", TeamStatus.ACTIVE.name());
        UUID inactiveTeam = insertTeam("inactive", TeamStatus.INACTIVE.name());
        UUID otherCompetitionTeam = insertTeam("other-competition", TeamStatus.ACTIVE.name());

        // Only teams Admin explicitly selected for THIS competition are seeded.
        insertCompetitionTeam(competitionId, activeTeam1);
        insertCompetitionTeam(competitionId, activeTeam2);
        insertCompetitionTeam(competitionId, inactiveTeam); // inactive still excluded
        insertCompetitionTeam(otherCompetitionId, otherCompetitionTeam);

        insertRoundParticipation(otherRound, otherCompetitionTeam, "ELIGIBLE", Instant.now());

        insertNineReadyMainQuestions(round1);

        roundService.startRound(round1, activeAdmin());

        // Both active teams in this competition are ELIGIBLE for Round 1.
        assertThat(participationCount(round1, activeTeam1, "ELIGIBLE")).isOne();
        assertThat(participationCount(round1, activeTeam2, "ELIGIBLE")).isOne();

        // Inactive teams are excluded.
        assertThat(participationCountAnyStatus(round1, inactiveTeam)).isZero();

        // Teams tied only to another competition are excluded; other competitions are untouched.
        assertThat(participationCountAnyStatus(round1, otherCompetitionTeam)).isZero();
        assertThat(participationCountAnyStatus(otherRound, otherCompetitionTeam)).isOne();
        assertThat(participationCountAnyStatus(otherRound, activeTeam1)).isZero();
        assertThat(participationCountAnyStatus(otherRound, activeTeam2)).isZero();
        assertThat(participationCountAnyStatus(otherRound, inactiveTeam)).isZero();

        // No inactive team anywhere in this round; every created row is ELIGIBLE.
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND eligibility_status = 'ELIGIBLE'", round1))
                .isEqualTo(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", round1));
    }

    @Test
    void round1Start_duplicateSafe_neverOverwritesExistingParticipation() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("r1-duplicate-safe");
        UUID round1 = insertRound(competitionId, 1, "READY");
        UUID eliminatedTeamId = insertTeam("existing-eliminated", TeamStatus.ACTIVE.name());
        UUID eligibleTeamId = insertTeam("existing-eligible", TeamStatus.ACTIVE.name());
        insertCompetitionTeam(competitionId, eliminatedTeamId);
        insertCompetitionTeam(competitionId, eligibleTeamId);

        // Pre-existing participation must remain byte-for-byte untouched, whether
        // ELIGIBLE or ELIMINATED; starting Round 1 only inserts missing rows.
        UUID eliminatedParticipationId = UUID.randomUUID();
        UUID eligibleParticipationId = UUID.randomUUID();
        Instant originalCreatedAt = Instant.now().minusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        Instant originalUpdatedAt = originalCreatedAt.plusSeconds(30);
        insertRoundParticipation(round1, eliminatedTeamId, "ELIMINATED", originalCreatedAt, originalUpdatedAt, eliminatedParticipationId);
        insertRoundParticipation(round1, eligibleTeamId, "ELIGIBLE", originalCreatedAt, originalUpdatedAt, eligibleParticipationId);

        Map<String, Object> eliminatedBefore = participationSnapshot(round1, eliminatedTeamId);
        Map<String, Object> eligibleBefore = participationSnapshot(round1, eligibleTeamId);

        insertNineReadyMainQuestions(round1);

        roundService.startRound(round1, activeAdmin());

        // Same teams would otherwise receive ELIGIBLE rows; existing status/timestamps/id survive.
        assertThat(participationSnapshot(round1, eliminatedTeamId)).isEqualTo(eliminatedBefore);
        assertThat(participationSnapshot(round1, eligibleTeamId)).isEqualTo(eligibleBefore);
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round1, eliminatedTeamId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round1, eligibleTeamId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE id = ? AND eligibility_status = 'ELIMINATED'", eliminatedParticipationId)).isOne();
    }

    @Test
    void round1Start_anyFailureRollsBackRoundQuestionsScoresParticipationAndAudit() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("r1-transactional");
        UUID round1 = insertRound(competitionId, 1, "READY");
        UUID teamId = insertTeam("transactional-team", TeamStatus.ACTIVE.name());
        UUID poisonTeamId = insertTeam("poison-team", TeamStatus.ACTIVE.name());
        insertCompetitionTeam(competitionId, teamId);
        insertCompetitionTeam(competitionId, poisonTeamId);
        insertNineReadyMainQuestions(round1);

        String triggerName = "mv_test_block_r1_participation_" + UUID.randomUUID().toString().replace("-", "_");
        String functionName = triggerName + "_fn";
        String poisonTeamSql = poisonTeamId.toString(); // generated UUID; safe test-only literal

        jdbcTemplate.execute("""
                CREATE FUNCTION %s() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.team_id = '%s'::uuid THEN
                        RAISE EXCEPTION 'forced Round 1 participation failure for test';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """.formatted(functionName, poisonTeamSql));
        jdbcTemplate.execute("""
                CREATE TRIGGER %s BEFORE INSERT ON round_participation
                FOR EACH ROW EXECUTE FUNCTION %s()
                """.formatted(triggerName, functionName));
        try {
            assertThatThrownBy(() -> roundService.startRound(round1, activeAdmin()))
                    .isInstanceOf(RuntimeException.class)
                    .hasStackTraceContaining("forced Round 1 participation failure for test");

            // Complete transaction rollback: no partial round/question/score/participation/audit state.
            assertThat(roundStatus(round1)).isEqualTo("READY");
            assertThat(scalar("SELECT started_at FROM rounds WHERE id = ?", round1)).isNull();
            assertThat(scalar("SELECT deadline_at FROM rounds WHERE id = ?", round1)).isNull();
            assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", round1)).isZero();
            assertThat(count("SELECT COUNT(*) FROM round_scores WHERE round_id = ?", round1)).isZero();
            assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round1, teamId)).isZero();
            assertThat(count("SELECT COUNT(*) FROM questions WHERE round_id = ? AND status = 'PUBLISHED'", round1)).isZero();
            assertThat(count("SELECT COUNT(*) FROM questions WHERE round_id = ? AND status = 'READY'", round1)).isEqualTo(9);
            assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ? AND action IN ('ROUND_STARTED', 'QUESTION_PUBLISHED')", round1)).isZero();
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS %s ON round_participation".formatted(triggerName));
            jdbcTemplate.execute("DROP FUNCTION IF EXISTS %s()".formatted(functionName));
        }
    }

    // ================================================================ fixtures

    private AdminUser activeAdmin() {
        ensureSeededAdmin();
        List<AdminUser> admins = adminUserRepository.findByStatus(AdminUserStatus.ACTIVE);
        assertThat(admins).as("a seeded ACTIVE admin must exist").isNotEmpty();
        return admins.get(0);
    }

    private UUID insertCompetition(String marker) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, 'ACTIVE', now(), now(), false)
                """, id, marker + "-" + UUID.randomUUID());
        return id;
    }

    private void insertCompetitionTeam(UUID competitionId, UUID teamId) {
        jdbcTemplate.update("""
                INSERT INTO competition_teams (id, competition_id, team_id, created_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, now())
                ON CONFLICT (competition_id, team_id) DO NOTHING
                """, UUID.randomUUID(), competitionId, teamId);
    }

    private UUID insertTeam(String login, String status) {
        UUID id = UUID.randomUUID();
        String uniqueLogin = login + "-" + UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, ?, now(), now())
                """, id, uniqueLogin, login + " Team", "$2a$10$integrationtestdummyhash", status);
        return id;
    }

    private UUID insertRound(UUID competitionId, int roundNumber, String status) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?, ?, 900, ?, now(), now())
                """, id, competitionId, roundNumber, "Round " + roundNumber, status);
        return id;
    }

    private void insertRoundParticipation(UUID roundId, UUID teamId, String status, Instant timestamp) {
        insertRoundParticipation(roundId, teamId, status, timestamp, timestamp, UUID.randomUUID());
    }

    private void insertRoundParticipation(
            UUID roundId,
            UUID teamId,
            String status,
            Instant createdAt,
            Instant updatedAt,
            UUID participationId
    ) {
        jdbcTemplate.update("""
                INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?)
                """, participationId, roundId, teamId, status,
                java.sql.Timestamp.from(createdAt), java.sql.Timestamp.from(updatedAt));
    }

    private void insertNineReadyMainQuestions(UUID roundId) {
        String[] difficulties = new String[9];
        int[] points = new int[9];
        for (int i = 0; i < 3; i++) {
            difficulties[i] = "EASY";
            points[i] = 100;
            difficulties[i + 3] = "MEDIUM";
            points[i + 3] = 150;
            difficulties[i + 6] = "HARD";
            points[i + 6] = 200;
        }
        for (int i = 0; i < 9; i++) {
            UUID questionId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO questions (id, round_id, question_scope, question_text, content_format,
                                           difficulty, points, status, created_at, updated_at)
                    VALUES (?::uuid, ?::uuid, 'MAIN', ?, 'PLAIN_TEXT', ?, ?, 'READY', now(), now())
                    """, questionId, roundId, "Question " + i + " " + UUID.randomUUID(), difficulties[i], points[i]);
            String[] labels = {"A", "B", "C", "D"};
            for (int optionIndex = 0; optionIndex < labels.length; optionIndex++) {
                jdbcTemplate.update("""
                        INSERT INTO question_options (id, question_id, option_label, option_text, content_format,
                                                      is_correct, created_at)
                        VALUES (?::uuid, ?::uuid, ?, ?, 'PLAIN_TEXT', ?, now())
                        """, UUID.randomUUID(), questionId, labels[optionIndex], "Option " + labels[optionIndex],
                        optionIndex == 0);
            }
        }
    }

    private Map<String, Object> participationSnapshot(UUID roundId, UUID teamId) {
        return jdbcTemplate.queryForMap(
                "SELECT id, eligibility_status, created_at, updated_at FROM round_participation WHERE round_id = ? AND team_id = ?",
                roundId, teamId);
    }

    private long participationCount(UUID roundId, UUID teamId, String status) {
        return count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ? AND eligibility_status = ?",
                roundId, teamId, status);
    }

    private long participationCountAnyStatus(UUID roundId, UUID teamId) {
        return count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", roundId, teamId);
    }

    private String roundStatus(UUID roundId) {
        return jdbcTemplate.queryForObject("SELECT status FROM rounds WHERE id = ?", String.class, roundId);
    }

    private Object scalar(String sql, Object... params) {
        return jdbcTemplate.queryForObject(sql, Object.class, params);
    }

    private long count(String sql, Object... params) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, params);
        return value == null ? 0 : value;
    }

    private void assertTestDatabaseOnly() throws java.sql.SQLException {
        try (var connection = jdbcTemplate.getDataSource().getConnection()) {
            String dataSourceUrl = connection.getMetaData().getURL();
            assertThat(dataSourceUrl)
                    .as("integration tests must run against mathverse_test only, never the dev database")
                    .isEqualTo(TEST_DATASOURCE_URL);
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
