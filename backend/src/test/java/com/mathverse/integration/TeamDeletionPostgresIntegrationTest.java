package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.team.TeamService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "TEST_DB_DELETION_PASSWORD", matches = ".+")
class TeamDeletionPostgresIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("team_deletion");

    @DynamicPropertySource
    static void configureIsolatedTestSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
    }

    @AfterAll
    static void dropIsolatedTestSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    @Autowired private TeamService teamService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void deletesEligibleTeamAndMembersPreservesProtectedTeamAndWritesAuditAfterCommit() {
        AdminUser admin = createActiveAdmin();
        TeamFixture eligible = createTeam("eligible");
        TeamFixture protectedTeam = createTeam("protected");
        createMember(eligible.id(), "Eligible Member");
        createMember(protectedTeam.id(), "Protected Member");
        jdbcTemplate.update("""
                INSERT INTO audit_logs
                    (id, actor_admin_id, actor_team_id, action, entity_type, entity_id, details, created_at)
                VALUES (?, NULL, ?, 'TEST_TEAM_PROTECTION', 'TEAM', ?, '{}'::jsonb, ?)
                """, UUID.randomUUID(), protectedTeam.id(), protectedTeam.id(), Timestamp.from(Instant.now()));

        assertThat(auditCount(admin.getId())).isZero();

        TeamService.BulkTeamDeleteOutcome outcome =
                teamService.deleteEligibleTeams(List.of(eligible.id(), protectedTeam.id()), admin);

        assertThat(outcome.eligibleCount()).isEqualTo(1);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams()).extracting(TeamService.ProtectedTeamView::teamId)
                .containsExactly(protectedTeam.id());

        assertThat(rowCount("SELECT COUNT(*) FROM teams WHERE id = ?", eligible.id())).isZero();
        assertThat(rowCount("SELECT COUNT(*) FROM team_members WHERE team_id = ?", eligible.id())).isZero();
        assertThat(rowCount("SELECT COUNT(*) FROM teams WHERE id = ?", protectedTeam.id())).isOne();
        assertThat(rowCount("SELECT COUNT(*) FROM team_members WHERE team_id = ?", protectedTeam.id())).isOne();
        assertThat(rowCount(
                "SELECT COUNT(*) FROM audit_logs WHERE actor_team_id = ? AND action = 'TEST_TEAM_PROTECTION'",
                protectedTeam.id())).isOne();

        Map<String, Object> audit = jdbcTemplate.queryForMap("""
                SELECT action, entity_type, actor_admin_id::text AS actor_admin_id,
                       details->>'deleted_count' AS deleted_count,
                       details->>'protected_count' AS protected_count
                FROM audit_logs
                WHERE actor_admin_id = ? AND action = 'TEAMS_BULK_DELETED'
                """, admin.getId());
        assertThat(audit).containsEntry("action", "TEAMS_BULK_DELETED")
                .containsEntry("entity_type", "TEAM")
                .containsEntry("actor_admin_id", admin.getId().toString())
                .containsEntry("deleted_count", "1")
                .containsEntry("protected_count", "1");
        assertThat(auditCount(admin.getId())).isEqualTo(1);
    }

    @Test
    void unexpectedForeignKeyViolationRollsBackWholeBatchWithoutSuccessAudit() {
        AdminUser admin = createActiveAdmin();
        TeamFixture firstEligible = createTeam("rollback_first");
        TeamFixture blockedEligible = createTeam("rollback_blocked");
        createMember(firstEligible.id(), "First Member");
        createMember(blockedEligible.id(), "Blocked Member");

        jdbcTemplate.execute("""
                CREATE TABLE team_delete_fk_guard (
                    id UUID PRIMARY KEY,
                    team_id UUID NOT NULL REFERENCES teams(id)
                )
                """);
        jdbcTemplate.update(
                "INSERT INTO team_delete_fk_guard (id, team_id) VALUES (?, ?)",
                UUID.randomUUID(), blockedEligible.id());

        Throwable failure = catchThrowable(() ->
                teamService.deleteEligibleTeams(List.of(firstEligible.id(), blockedEligible.id()), admin));

        assertThat(failure).isNotNull();
        assertThat(hasForeignKeyViolation(failure)).isTrue();
        assertThat(rowCount("SELECT COUNT(*) FROM teams WHERE id IN (?, ?)",
                firstEligible.id(), blockedEligible.id())).isEqualTo(2);
        assertThat(rowCount("SELECT COUNT(*) FROM team_members WHERE team_id IN (?, ?)",
                firstEligible.id(), blockedEligible.id())).isEqualTo(2);
        assertThat(rowCount("SELECT COUNT(*) FROM team_delete_fk_guard WHERE team_id = ?",
                blockedEligible.id())).isOne();
        assertThat(auditCount(admin.getId())).isZero();
    }

    private AdminUser createActiveAdmin() {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("""
                INSERT INTO admin_users
                    (id, username, password_hash, display_name, status, created_at, updated_at)
                VALUES (?, ?, 'integration-test-hash', ?, 'ACTIVE', ?, ?)
                """, id, "team-delete-" + id, "Team Delete Test " + id, now, now);
        return adminUserRepository.findById(id).orElseThrow();
    }

    private TeamFixture createTeam(String label) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        String unique = id.toString();
        jdbcTemplate.update("""
                INSERT INTO teams
                    (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, 'integration-test-hash', 'ACTIVE', ?, ?)
                """, id, "delete-" + label + "-" + unique, "Delete Test " + label + " " + unique, now, now);
        return new TeamFixture(id);
    }

    private void createMember(UUID teamId, String name) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("""
                INSERT INTO team_members (id, team_id, member_name, created_at)
                VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), teamId, name, now);
    }

    private long rowCount(String sql, Object... args) {
        Long count = jdbcTemplate.queryForObject(sql, Long.class, args);
        return count == null ? 0 : count;
    }

    private long auditCount(UUID adminId) {
        return rowCount(
                "SELECT COUNT(*) FROM audit_logs WHERE actor_admin_id = ? AND action = 'TEAMS_BULK_DELETED'",
                adminId);
    }

    private static boolean hasForeignKeyViolation(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException) {
                if ("23503".equals(sqlException.getSQLState())) {
                    return true;
                }
                for (SQLException next = sqlException.getNextException(); next != null; next = next.getNextException()) {
                    if ("23503".equals(next.getSQLState())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private record TeamFixture(UUID id) {
    }
}
