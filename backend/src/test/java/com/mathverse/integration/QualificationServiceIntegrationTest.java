package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationService;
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
 * Real-PostgreSQL verification of {@link QualificationService}.
 *
 * <p>Covers, on the real database (Flyway schema, constraints + triggers included):
 * <ul>
 *   <li>cumulative 60% thresholds R1→R2 {@code 810}, R2→R3 {@code 1620}, R3→R4 {@code 2430}
 *       with exact-at-threshold qualifying and one-below not qualifying;</li>
 *   <li>only qualified active teams advance; next-round {@code round_participation}
 *       ({@code ELIGIBLE}) created only for eligible teams;</li>
 *   <li>inactive teams are not qualified and do not advance, even above threshold;</li>
 *   <li>missing score rows count as zero, not an error;</li>
 *   <li>scores + qualification scoped to the correct competition; unrelated competitions
 *       never leak in;</li>
 *   <li>repeated execution is idempotent: no duplicate {@code qualifications}
 *       ({@code uq_qualifications_round_team}) and no duplicate {@code round_participation}
 *       ({@code uq_round_participation_round_team});</li>
 *   <li>DB check {@code chk_qualifications_threshold} holds on persisted rows.</li>
 * </ul>
 *
 * Append-only / immutable records are never deleted; fixtures use random UUIDs per
 * invocation so tests never overlap; no triggers are disabled; no constraints weakened.
 * Gated on {@code TEST_DB_PASSWORD} like the other DB integration tests.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class QualificationServiceIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";

    @Autowired
    private QualificationService qualificationService;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ================================================================ thresholds

    @Test
    void round1ToRound2_threshold810_boundaryAndOnlyQualifiedAdvance() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("qual-r1");
        UUID round1 = insertRound(competitionId, 1, "ROUND_CLOSED");
        UUID round2 = insertRound(competitionId, 2, "READY");

        UUID atThreshold = insertTeam("at-810", "ACTIVE");
        UUID justBelow = insertTeam("at-809", "ACTIVE");
        UUID aboveThreshold = insertTeam("above-810", "ACTIVE");

        insertRoundParticipation(round1, atThreshold);
        insertRoundParticipation(round1, justBelow);
        insertRoundParticipation(round1, aboveThreshold);

        insertRoundScore(round1, atThreshold, 810);
        insertRoundScore(round1, justBelow, 809);
        insertRoundScore(round1, aboveThreshold, 1350);

        List<Qualification> result = qualificationService.qualifyRound(round1, activeAdminId());

        assertThat(result).hasSize(3);

        // qualifications persisted for every participating active team, threshold checked by DB
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round1)).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND qualified = true", round1)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND required_points = 810", round1)).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND verified_by IS NOT NULL AND verified_at IS NOT NULL", round1)).isEqualTo(3);
        // Admin-finalized: finalization_source = 'ADMIN'.
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND finalization_source = 'ADMIN'", round1)).isEqualTo(3);
        // chk_qualifications_threshold: qualified == (cumulative_points >= required_points)
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND qualified <> (cumulative_points >= required_points)", round1)).isZero();

        // exact-at-threshold qualifies; one below does not
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 810 AND qualified = true", round1, atThreshold)).isOne();
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 809 AND qualified = false", round1, justBelow)).isOne();

        // next-round participation ONLY for qualified teams, in round 2 of the same competition
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", round2)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND eligibility_status = 'ELIGIBLE'", round2)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, atThreshold)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, aboveThreshold)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, justBelow)).isZero();
    }

    @Test
    void round2ToRound3_threshold1620_cumulativeAcrossRounds() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("qual-r2");
        UUID round1 = insertRound(competitionId, 1, "RESULTS_PUBLISHED");
        UUID round2 = insertRound(competitionId, 2, "ROUND_CLOSED");
        UUID round3 = insertRound(competitionId, 3, "READY");

        UUID atThreshold = insertTeam("r2-at-1620", "ACTIVE");
        UUID justBelow = insertTeam("r2-at-1619", "ACTIVE");

        insertRoundParticipation(round1, atThreshold);
        insertRoundParticipation(round1, justBelow);
        insertRoundParticipation(round2, atThreshold);
        insertRoundParticipation(round2, justBelow);

        insertRoundScore(round1, atThreshold, 810);
        insertRoundScore(round2, atThreshold, 810);   // 810 + 810 = 1620
        insertRoundScore(round1, justBelow, 810);
        insertRoundScore(round2, justBelow, 809);    // 810 + 809 = 1619

        List<Qualification> result = qualificationService.qualifyRound(round2, activeAdminId());

        assertThat(result).hasSize(2);
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND required_points = 1620", round2)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 1620 AND qualified = true", round2, atThreshold)).isOne();
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 1619 AND qualified = false", round2, justBelow)).isOne();

        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", round3)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ? AND eligibility_status = 'ELIGIBLE'", round3, atThreshold)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round3, justBelow)).isZero();
    }

    @Test
    void round3ToRound4_threshold2430_cumulativeAcrossRounds() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("qual-r3");
        UUID round1 = insertRound(competitionId, 1, "RESULTS_PUBLISHED");
        UUID round2 = insertRound(competitionId, 2, "RESULTS_PUBLISHED");
        UUID round3 = insertRound(competitionId, 3, "ROUND_CLOSED");
        UUID round4 = insertRound(competitionId, 4, "READY");

        UUID atThreshold = insertTeam("r3-at-2430", "ACTIVE");
        UUID justBelow = insertTeam("r3-at-2429", "ACTIVE");

        for (UUID r : new UUID[] {round1, round2, round3}) {
            insertRoundParticipation(r, atThreshold);
            insertRoundParticipation(r, justBelow);
        }
        insertRoundScore(round1, atThreshold, 810);
        insertRoundScore(round2, atThreshold, 810);
        insertRoundScore(round3, atThreshold, 810);   // 2430
        insertRoundScore(round1, justBelow, 810);
        insertRoundScore(round2, justBelow, 810);
        insertRoundScore(round3, justBelow, 809);     // 2429

        List<Qualification> result = qualificationService.qualifyRound(round3, activeAdminId());

        assertThat(result).hasSize(2);
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND required_points = 2430", round3)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 2430 AND qualified = true", round3, atThreshold)).isOne();
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 2429 AND qualified = false", round3, justBelow)).isOne();

        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", round4)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ? AND eligibility_status = 'ELIGIBLE'", round4, atThreshold)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round4, justBelow)).isZero();
    }

    // ================================================================ inactive teams

    @Test
    void inactiveTeam_notQualifiedAndDoesNotAdvance_evenAboveThreshold() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("qual-inactive");
        UUID round1 = insertRound(competitionId, 1, "ROUND_CLOSED");
        UUID round2 = insertRound(competitionId, 2, "READY");

        UUID activeTeam = insertTeam("active-810", "ACTIVE");
        UUID inactiveTeam = insertTeam("inactive-5000", "INACTIVE");

        insertRoundParticipation(round1, activeTeam);
        insertRoundParticipation(round1, inactiveTeam);

        insertRoundScore(round1, activeTeam, 810);
        insertRoundScore(round1, inactiveTeam, 5000);

        List<Qualification> result = qualificationService.qualifyRound(round1, activeAdminId());

        assertThat(result).extracting(q -> q.getTeam().getId()).containsExactly(activeTeam);

        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ?", round1, inactiveTeam)).isZero();
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round1)).isOne();

        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, inactiveTeam)).isZero();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, activeTeam)).isOne();
    }

    // ================================================================ missing scores

    @Test
    void missingScoreRows_countAsZero_notError() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("qual-missing");
        UUID round1 = insertRound(competitionId, 1, "ROUND_CLOSED");
        UUID round2 = insertRound(competitionId, 2, "READY");

        UUID scoredTeam = insertTeam("scored-810", "ACTIVE");
        UUID noScoreTeam = insertTeam("no-score", "ACTIVE");

        insertRoundParticipation(round1, scoredTeam);
        insertRoundParticipation(round1, noScoreTeam);

        insertRoundScore(round1, scoredTeam, 810);
        // no round_scores row at all for noScoreTeam

        List<Qualification> result = qualificationService.qualifyRound(round1, activeAdminId());

        assertThat(result).hasSize(2);

        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 0 AND qualified = false", round1, noScoreTeam)).isOne();
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 810 AND qualified = true", round1, scoredTeam)).isOne();

        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, noScoreTeam)).isZero();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, scoredTeam)).isOne();
    }

    // ================================================================ competition isolation

    @Test
    void scoresAndQualification_scopedToCorrectCompetition() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionA = insertCompetition("qual-comp-a");
        UUID competitionB = insertCompetition("qual-comp-b");

        UUID roundA1 = insertRound(competitionA, 1, "ROUND_CLOSED");
        UUID roundA2 = insertRound(competitionA, 2, "READY");
        UUID roundB1 = insertRound(competitionB, 1, "ROUND_CLOSED");

        UUID sharedTeam = insertTeam("shared-team", "ACTIVE");       // in both competitions
        UUID otherCompetitionTeam = insertTeam("other-comp", "ACTIVE"); // only in competition B

        insertRoundParticipation(roundA1, sharedTeam);
        insertRoundParticipation(roundB1, sharedTeam);
        insertRoundParticipation(roundB1, otherCompetitionTeam);

        insertRoundScore(roundA1, sharedTeam, 500);     // counts toward competition A
        insertRoundScore(roundB1, sharedTeam, 9999);    // must NOT count toward competition A
        insertRoundScore(roundB1, otherCompetitionTeam, 9999);

        List<Qualification> result = qualificationService.qualifyRound(roundA1, activeAdminId());

        // only the competition-A participant is evaluated
        assertThat(result).extracting(q -> q.getTeam().getId()).containsExactly(sharedTeam);
        // cumulative uses only competition-A scores; 500 < 810 -> not qualified
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND cumulative_points = 500 AND qualified = false", roundA1, sharedTeam)).isOne();
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ?", roundA1, otherCompetitionTeam)).isZero();

        // competition B untouched
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", roundB1)).isZero();
        // next-round participation in competition A only for qualified teams; none qualified here
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", roundA2)).isZero();
        // nothing created in competition B
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", roundB1)).isEqualTo(2); // only originals
    }

    // ================================================================ repeat execution

    @Test
    void repeatExecution_isIdempotent_noDuplicateQualificationOrParticipation() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("qual-repeat");
        UUID round1 = insertRound(competitionId, 1, "ROUND_CLOSED");
        UUID round2 = insertRound(competitionId, 2, "READY");

        UUID teamA = insertTeam("repeat-a", "ACTIVE");
        UUID teamB = insertTeam("repeat-b", "ACTIVE");

        insertRoundParticipation(round1, teamA);
        insertRoundParticipation(round1, teamB);

        insertRoundScore(round1, teamA, 1000);
        insertRoundScore(round1, teamB, 100); // below threshold

        UUID adminId = activeAdminId();

        qualificationService.qualifyRound(round1, adminId);

        long qualificationsAfterFirst = count("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round1);
        long participationsAfterFirst = count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", round2);

        // second execution on same round
        List<Qualification> second = qualificationService.qualifyRound(round1, adminId);

        assertThat(second).hasSize(2);

        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round1)).isEqualTo(qualificationsAfterFirst);
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", round2)).isEqualTo(participationsAfterFirst);

        // no duplicate qualification per (round, team)  [uq_qualifications_round_team]
        assertThat(count("SELECT COUNT(*) FROM (SELECT round_id, team_id FROM qualifications WHERE round_id = ? GROUP BY round_id, team_id HAVING COUNT(*) > 1) d", round1)).isZero();
        // no duplicate participation per (round, team)  [uq_round_participation_round_team]
        assertThat(count("SELECT COUNT(*) FROM (SELECT round_id, team_id FROM round_participation WHERE round_id = ? GROUP BY round_id, team_id HAVING COUNT(*) > 1) d", round2)).isZero();

        // qualified team appears exactly once in next round
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, teamA)).isOne();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, teamB)).isZero();

        // third execution stays stable
        qualificationService.qualifyRound(round1, adminId);
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round1)).isEqualTo(qualificationsAfterFirst);
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id = ?", round2)).isEqualTo(participationsAfterFirst);
    }

    // ================================================================ fixtures

    private UUID activeAdminId() {
        ensureSeededAdmin();
        List<AdminUser> admins = adminUserRepository.findByStatus(AdminUserStatus.ACTIVE);
        assertThat(admins).as("a seeded ACTIVE admin must exist").isNotEmpty();
        return admins.get(0).getId();
    }

    private UUID insertCompetition(String marker) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at)
                VALUES (?::uuid, ?, 'ACTIVE', now(), now())
                """, id, marker + "-" + UUID.randomUUID());
        return id;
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
        // closed_at required for ROUND_CLOSED / RESULTS_* (chk_rounds_closed_timestamp); harmless for READY
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    started_at, deadline_at, closed_at, results_verified_at, results_published_at,
                                    created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?, ?, 600, ?,
                        now() - interval '60 minutes', now() - interval '1 minute', now() - interval '1 minute',
                        CASE WHEN ? IN ('RESULTS_VERIFIED','RESULTS_PUBLISHED') THEN now() - interval '1 minute' ELSE NULL END,
                        CASE WHEN ? = 'RESULTS_PUBLISHED' THEN now() - interval '1 minute' ELSE NULL END,
                        now(), now())
                """, id, competitionId, roundNumber, "Round " + roundNumber, status, status, status);
        return id;
    }

    private void insertRoundParticipation(UUID roundId, UUID teamId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, 'ELIGIBLE', now(), now())
                """, id, roundId, teamId);
    }

    private void insertRoundScore(UUID roundId, UUID teamId, int totalPoints) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO round_scores (id, round_id, team_id, total_points, correct_answers,
                                          submitted_answers, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?, 0, 0, now())
                """, id, roundId, teamId, totalPoints);
    }

    // ---------------------------------------------------------------- helpers

    private long count(String sql, Object... params) {
        return jdbcTemplate.queryForObject(sql, Long.class, params);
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
