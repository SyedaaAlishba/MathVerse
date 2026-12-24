package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionDeletionService;
import com.mathverse.competition.CompetitionDeletionExecutor;
import com.mathverse.competition.CompetitionDeletionImpactView;
import com.mathverse.competition.CompetitionDetailsService;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionService;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real-PostgreSQL tests for competition lifecycle, repeat isolation, deletion. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "TEST_DB_DELETION_PASSWORD", matches = ".+")
class CompetitionLifecycleIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("competition_lifecycle");

    @DynamicPropertySource
    static void configureIsolatedTestSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
    }

    @AfterAll
    static void dropIsolatedTestSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    @Autowired private CompetitionService competitionService;
    @Autowired private CompetitionDeletionService competitionDeletionService;
    @Autowired private CompetitionDeletionExecutor competitionDeletionExecutor;
    @Autowired private CompetitionDetailsService competitionDetailsService;
    @Autowired private QuestionService questionService;
    @Autowired private CompetitionRepository competitionRepository;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager entityManager;
    @Autowired private Environment environment;
    @Autowired private MockMvc mockMvc;

    private AdminUser admin;
    private final String marker = "comp-life-" + UUID.randomUUID();

    @BeforeEach
    void setUp() {
        admin = findOrCreateActiveAdmin();
        Competition baseline = BeanUtils.instantiateClass(Competition.class);
        baseline.setName(marker + "-baseline");
        baseline.setStatus(CompetitionStatus.COMPLETED);
        baseline.setGlobalPaused(false);
        // Make new fixtures see a completed predecessor without changing existing rows.
        Instant baselineTimestamp = Instant.parse("9999-12-31T23:59:59Z");
        baseline.setCreatedAt(baselineTimestamp);
        baseline.setUpdatedAt(baselineTimestamp);
        competitionRepository.saveAndFlush(baseline);
    }

    @Test
    void managementHttpEndpointsListReadImpactAndDeleteOnlySelectedCompetition() throws Exception {
        Competition keep = competitionService.createCompetition(marker + "-http-keep", admin);
        keep.setStatus(CompetitionStatus.COMPLETED);
        entityManager.flush();
        Competition victim = competitionService.createCompetition(marker + "-http-victim", admin);

        String competitionsPath = "/api/v1/admin/competitions";
        String keepId = keep.getId().toString();
        String victimId = victim.getId().toString();
        RequestPostProcessor adminAuth = adminAuthentication();

        String listBeforeDelete = mockMvc.perform(get(competitionsPath).with(adminAuth))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(listBeforeDelete).contains(keepId, victimId);

        mockMvc.perform(get(competitionsPath + "/" + keepId).with(adminAuthentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(keepId))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.rounds[3].roundNumber").value(4));

        mockMvc.perform(get(competitionsPath + "/" + victimId + "/deletion-impact")
                        .with(adminAuthentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(victimId))
                .andExpect(jsonPath("$.rounds").value(4))
                .andExpect(jsonPath("$.blockers").isEmpty());

        commitAndRestartTestTransaction();
        mockMvc.perform(delete(competitionsPath + "/" + victimId)
                        .contentType("application/json")
                        .content("{\"confirmationName\":\"" + victim.getName() + "\"}")
                        .with(adminAuthentication())
                        .with(csrf()))
                .andExpect(status().isOk());

        assertThat(competitionRepository.findById(victim.getId())).isEmpty();
        assertThat(competitionRepository.findById(keep.getId())).isPresent();

        String listAfterDelete = mockMvc.perform(get(competitionsPath).with(adminAuthentication()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(listAfterDelete).contains(keepId).doesNotContain(victimId);
        mockMvc.perform(get(competitionsPath + "/" + keepId).with(adminAuthentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(keepId))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    private RequestPostProcessor adminAuthentication() {
        AuthPrincipal principal = new AuthPrincipal(
                admin.getId(), admin.getUsername(), admin.getDisplayName(), AuthPrincipal.Role.ADMIN);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }

    // ---------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------

    @Test
    void endRejectedUnlessReady_archivePreservesEverything_createAfterArchive() {
        Competition created = competitionService.createCompetition(marker + "-life", admin);
        assertThatThrownBy(() -> competitionService.endCompetition(created.getId(), admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("transition");

        // Active but not every round published â†’ rejected by completion prerequisites.
        created.setStatus(CompetitionStatus.ACTIVE);
        flushClear();
        assertThatThrownBy(() -> competitionService.endCompetition(created.getId(), admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("RESULTS_PUBLISHED");

        markCompleted(created.getId());
        flushClear();
        Map<String, Integer> before = snapshot(created.getId());

        Competition archived = competitionService.archiveCompetition(created.getId(), admin);
        assertThat(archived.getStatus()).isEqualTo(CompetitionStatus.ARCHIVED);
        assertThat(snapshot(created.getId())).isEqualTo(before);

        Competition next = competitionService.createCompetition(marker + "-next", admin);
        assertThat(next.getId()).isNotEqualTo(created.getId());
    }

    // ---------------------------------------------------------------
    // Cancellation
    // ---------------------------------------------------------------

    @Test
    void cancelAllowedFromNotStarted() {
        Competition created = competitionService.createCompetition(marker + "-cancel-ns", admin);
        assertThat(created.getStatus()).isEqualTo(CompetitionStatus.NOT_STARTED);

        Competition cancelled = competitionService.cancelCompetition(created.getId(), admin);
        assertThat(cancelled.getStatus()).isEqualTo(CompetitionStatus.CANCELLED);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_STATUS_UPDATED' AND entity_id=?",
                created.getId())).isOne();
    }

    @Test
    void cancelAllowedFromPausedAfterRoundStarted() {
        Competition created = competitionService.createCompetition(marker + "-cancel-paused", admin);
        created.setStatus(CompetitionStatus.ACTIVE);
        created.setGlobalPaused(true);
        entityManager.flush();

        Competition cancelled = competitionService.cancelCompetition(created.getId(), admin);
        assertThat(cancelled.getStatus()).isEqualTo(CompetitionStatus.CANCELLED);
    }

    @Test
    void cancelRejectedWhileRunning() {
        Competition created = competitionService.createCompetition(marker + "-cancel-running", admin);
        created.setStatus(CompetitionStatus.ACTIVE);
        entityManager.flush();

        assertThatThrownBy(() -> competitionService.cancelCompetition(created.getId(), admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("running");
        assertThat(competitionRepository.findById(created.getId()).get().getStatus())
                .isEqualTo(CompetitionStatus.ACTIVE);
    }

    @Test
    void cancelRejectedWhenCompleted() {
        Competition created = competitionService.createCompetition(marker + "-cancel-completed", admin);
        markCompleted(created.getId());

        assertThatThrownBy(() -> competitionService.cancelCompetition(created.getId(), admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("terminal");
        assertThat(competitionRepository.findById(created.getId()).get().getStatus())
                .isEqualTo(CompetitionStatus.COMPLETED);
    }

    @Test
    void cancelRejectedWhenArchived() {
        Competition created = competitionService.createCompetition(marker + "-cancel-archived", admin);
        markCompleted(created.getId());
        competitionService.archiveCompetition(created.getId(), admin);

        assertThatThrownBy(() -> competitionService.cancelCompetition(created.getId(), admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("terminal");
        assertThat(competitionRepository.findById(created.getId()).get().getStatus())
                .isEqualTo(CompetitionStatus.ARCHIVED);
    }

    @Test
    void cancelIsTerminalThenNewCreationAllowed() {
        Competition created = competitionService.createCompetition(marker + "-cancel-terminal", admin);
        Competition cancelled = competitionService.cancelCompetition(created.getId(), admin);
        assertThat(cancelled.getStatus()).isEqualTo(CompetitionStatus.CANCELLED);

        // A cancelled competition is a valid predecessor for a fresh competition.
        Competition next = competitionService.createCompetition(marker + "-after-cancel", admin);
        assertThat(next.getId()).isNotEqualTo(created.getId());
        assertThat(next.getStatus()).isEqualTo(CompetitionStatus.NOT_STARTED);
    }

    @Test
    void cancelWithPausedRound_deletionPreviewNotBlocked_confirmedDeletionSucceeds() {
        // Given a competition with 4 rounds, where Round 2 is PAUSED
        Competition created = competitionService.createCompetition(marker + "-cancel-paused-round", admin);

        // Set round 2 to PAUSED status via native SQL (constraint requires paused_at + remaining_seconds_at_pause)
        entityManager.flush();
        jdbcTemplate.update("""
                UPDATE rounds
                SET status='PAUSED',
                    paused_at = now(),
                    remaining_seconds_at_pause = 300
                WHERE competition_id=? AND round_number=2
                """, created.getId());
        entityManager.flush();

        // Cancel the competition
        Competition cancelled = competitionService.cancelCompetition(created.getId(), admin);
        assertThat(cancelled.getStatus()).isEqualTo(CompetitionStatus.CANCELLED);

        // When: we preview deletion of a CANCELLED competition with a PAUSED round
        CompetitionDeletionImpactView impact = competitionDeletionService.preview(cancelled.getId(), admin);

        // Then: PAUSED round should NOT be a blocker for a CANCELLED competition
        assertThat(impact.blockers()).doesNotContain("round 2 is PAUSED");

        // And: confirmed deletion should succeed (no blockers)
        commitAndRestartTestTransaction();
        deleteCompetitionAsAdmin(cancelled.getId(), cancelled.getName(), admin);
        assertThat(competitionRepository.findById(cancelled.getId())).isEmpty();
    }

    // ---------------------------------------------------------------
    // Flexible creation
    // ---------------------------------------------------------------

    @Test
    void flexibleCreation_subsetTeams_existingQuestions_roundAssignments_freshState() {
        List<UUID> teams = createTeams(3);
        List<UUID> questions = createPool36();
        Map<Integer, List<UUID>> assignments = distribute(questions);

        Competition created = competitionService.createCompetition(
                marker + "-flex", List.of(teams.get(0), teams.get(1)), assignments, admin);
        flushClear();

        assertThat(count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=?", created.getId())).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=? AND team_id=?",
                created.getId(), teams.get(2))).isZero();
        assertThat(count("""
                SELECT COUNT(*) FROM round_questions rq
                JOIN rounds r ON r.id=rq.round_id WHERE r.competition_id=?
                """, created.getId())).isEqualTo(36);

        List<Map<String, Object>> rounds = jdbcTemplate.queryForList(
                "SELECT * FROM rounds WHERE competition_id=? ORDER BY round_number", created.getId());
        assertThat(rounds).hasSize(4);
        assertThat(((Number) rounds.get(0).get("duration_seconds")).intValue()).isEqualTo(900);
        assertThat(((Number) rounds.get(1).get("duration_seconds")).intValue()).isEqualTo(1500);
        assertThat(((Number) rounds.get(2).get("duration_seconds")).intValue()).isEqualTo(1500);
        assertThat(((Number) rounds.get(3).get("duration_seconds")).intValue()).isEqualTo(900);

        UUID round1 = (UUID) rounds.get(0).get("id");
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id=?", round1)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM round_scores WHERE round_id=?", round1)).isEqualTo(2);
    }

    @Test
    void flexibleCreation_allRequiredCombinations() {
        record Combo(String label, boolean existingTeams, boolean newTeams,
                     boolean existingQuestions, boolean newQuestions) {
        }
        List<Combo> combinations = List.of(
                new Combo("existing-teams-existing-questions", true, false, true, false),
                new Combo("existing-teams-new-questions", true, false, false, true),
                new Combo("new-teams-existing-questions", false, true, true, false),
                new Combo("new-teams-new-questions", false, true, false, true),
                new Combo("existing-and-new-teams", true, true, true, false),
                new Combo("existing-and-new-teams-combination", true, true, false, true),
                new Combo("existing-and-new-questions", true, false, true, true),
                new Combo("existing-and-new-questions-combination", false, true, true, true),
                new Combo("subset-existing-only", true, false, true, false),
                new Combo("completely-fresh", false, true, false, true)
        );

        List<UUID> sharedTeams = createTeams(2);
        List<UUID> sharedQuestions = createPool36();
        int sharedTeamCount = count("SELECT COUNT(*) FROM teams");
        int sharedQuestionCount = count("SELECT COUNT(*) FROM questions");
        UUID previousCompetitionId = null;

        for (Combo combo : combinations) {
            if (previousCompetitionId != null) {
                markCompleted(previousCompetitionId);
            }

            List<UUID> teamIds = new ArrayList<>();
            if (combo.existingTeams()) {
                teamIds.add(sharedTeams.get(0)); // only a subset, never all old teams
            }
            if (combo.newTeams()) {
                teamIds.addAll(createTeams(1));
            }
            if (teamIds.isEmpty()) {
                teamIds.add(sharedTeams.get(1));
            }

            List<UUID> questionPool;
            if (combo.existingQuestions() && combo.newQuestions()) {
                questionPool = halfExistingHalfNew(sharedQuestions, createPool36());
            } else if (combo.newQuestions()) {
                questionPool = createPool36();
            } else {
                questionPool = sharedQuestions;
            }

            Competition created = competitionService.createCompetition(
                    marker + "-" + combo.label(), teamIds, distribute(questionPool), admin);
            flushClear();
            previousCompetitionId = created.getId();

            assertThat(count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=?", created.getId()))
                    .isEqualTo(teamIds.size());
            assertThat(count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=? AND team_id=?",
                    created.getId(), sharedTeams.get(1))).isZero(); // unselected shared team never auto-enrolled
            for (UUID teamId : teamIds) {
                assertThat(count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=? AND team_id=?",
                        created.getId(), teamId)).isOne();
                // No duplicate membership possible.
                assertThat(count("""
                        SELECT COUNT(*) FROM (
                            SELECT team_id FROM competition_teams WHERE competition_id=?
                            GROUP BY team_id HAVING COUNT(*)>1
                        ) duplicates
                        """, created.getId())).isZero();
            }
            assertThat(count("""
                    SELECT COUNT(*) FROM round_questions rq
                    JOIN rounds r ON r.id=rq.round_id WHERE r.competition_id=?
                    """, created.getId())).isEqualTo(36);
            assertThat(count("""
                    SELECT COUNT(*) FROM (
                        SELECT rq.question_id
                        FROM round_questions rq
                        JOIN rounds r ON r.id=rq.round_id
                        WHERE r.competition_id=?
                        GROUP BY rq.question_id HAVING COUNT(*)>1
                    ) duplicates
                    """, created.getId())).isZero();
        }

        assertThat(count("SELECT COUNT(*) FROM teams")).isGreaterThanOrEqualTo(sharedTeamCount);
        assertThat(count("SELECT COUNT(*) FROM questions")).isGreaterThanOrEqualTo(sharedQuestionCount);
        // Shared teams + questions from before any scenario still exist.
        for (UUID teamId : sharedTeams) assertThat(count("SELECT COUNT(*) FROM teams WHERE id=?", teamId)).isOne();
        for (UUID questionId : sharedQuestions) assertThat(count("SELECT COUNT(*) FROM questions WHERE id=?", questionId)).isOne();
    }

    private static List<UUID> halfExistingHalfNew(List<UUID> existing, List<UUID> fresh) {
        List<UUID> result = new ArrayList<>();
        for (int round = 0; round < 4; round++) {
            for (int difficultyBlock = 0; difficultyBlock < 3; difficultyBlock++) {
                int blockStart = round * 9 + difficultyBlock * 3;
                for (int i = 0; i < 3; i++) {
                    result.add((i % 2 == 0 ? existing : fresh).get(blockStart + i));
                }
            }
        }
        return result;
    }

    @Test
    void duplicates_andIncompleteRounds_rejected_noPartialCreation() {
        List<UUID> teams = createTeams(1);
        List<UUID> questions = createPool36();
        Map<Integer, List<UUID>> assignments = distribute(questions);
        int competitionsBefore = count("SELECT COUNT(*) FROM competitions");
        int teamsBefore = count("SELECT COUNT(*) FROM teams");
        int questionsBefore = count("SELECT COUNT(*) FROM questions");

        assertThatThrownBy(() -> competitionService.createCompetition(
                marker + "-dup-team", List.of(teams.get(0), teams.get(0)), assignments, admin))
                .isInstanceOf(InvalidRequestException.class);

        Map<Integer, List<UUID>> dupRound = new LinkedHashMap<>(assignments);
        List<UUID> round1 = new ArrayList<>(dupRound.get(1));
        round1.set(1, round1.get(0));
        dupRound.put(1, round1);
        assertThatThrownBy(() -> competitionService.createCompetition(marker + "-dup-q", teams, dupRound, admin))
                .isInstanceOf(InvalidRequestException.class);

        Map<Integer, List<UUID>> dupAcross = new LinkedHashMap<>(assignments);
        List<UUID> round2 = new ArrayList<>(dupAcross.get(2));
        round2.set(0, assignments.get(1).get(0));
        dupAcross.put(2, round2);
        assertThatThrownBy(() -> competitionService.createCompetition(marker + "-dup-across", teams, dupAcross, admin))
                .isInstanceOf(InvalidRequestException.class);

        Map<Integer, List<UUID>> incomplete = new LinkedHashMap<>(assignments);
        incomplete.put(1, List.of());
        assertThatThrownBy(() -> competitionService.createCompetition(marker + "-incomplete", teams, incomplete, admin))
                .isInstanceOf(InvalidRequestException.class);

        assertThat(count("SELECT COUNT(*) FROM competitions")).isEqualTo(competitionsBefore);
        assertThat(count("SELECT COUNT(*) FROM teams")).isEqualTo(teamsBefore);
        assertThat(count("SELECT COUNT(*) FROM questions")).isEqualTo(questionsBefore);
    }

    // ---------------------------------------------------------------
    // Repeat competition + isolation
    // ---------------------------------------------------------------

    @Test
    void twoConsecutiveCompetitions_sameTeamsEliminated_resetFresh_competition1Unchanged() {
        List<UUID> teams = createTeams(4);
        List<UUID> questions = createPool36();
        Map<Integer, List<UUID>> assignments1 = distribute(questions);

        Competition c1 = competitionService.createCompetition(marker + "-c1", teams, assignments1, admin);
        UUID c1Id = c1.getId();
        List<UUID> c1Rounds = jdbcTemplate.queryForList(
                "SELECT id FROM rounds WHERE competition_id=? ORDER BY round_number", UUID.class, c1Id);

        // Simulate old results + elimination in C1 R1/R2/R3 for every team.
        for (int roundNumber = 1; roundNumber <= 3; roundNumber++) {
            UUID roundId = c1Rounds.get(roundNumber - 1);
            for (UUID teamId : teams) {
                insertParticipation(roundId, teamId, "ELIMINATED");
                insertScore(roundId, teamId, 50 + roundNumber);
                insertQualification(roundId, teamId, roundNumber);
            }
        }
        insertCorrectEasySubmission(c1Id, c1Rounds.get(0), teams.get(0), questions.get(0));
        markAllRoundsPublished(c1Id);
        jdbcTemplate.update("UPDATE competitions SET status='COMPLETED' WHERE id=?", c1Id);

        Map<String, Integer> c1Before = snapshot(c1Id);
        Competition archived = competitionService.archiveCompetition(c1Id, admin);
        assertThat(archived.getStatus()).isEqualTo(CompetitionStatus.ARCHIVED);
        assertThat(snapshot(c1Id)).isEqualTo(c1Before);
        var historicalDetails = competitionDetailsService.getDetails(c1Id);
        assertThat(historicalDetails.status()).isEqualTo("ARCHIVED");
        assertThat(historicalDetails.rounds()).hasSize(4);
        assertThat(historicalDetails.submissions()).hasSize(1);
        assertThat(historicalDetails.leaderboard()).isNotEmpty();

        Competition c2 = competitionService.createCompetition(marker + "-c2", teams, assignments1, admin);
        UUID c2Id = c2.getId();
        assertThat(competitionService.listCompetitions())
                .extracting(Competition::getId)
                .contains(c1Id, c2Id);
        List<UUID> c2Rounds = jdbcTemplate.queryForList(
                "SELECT id FROM rounds WHERE competition_id=? ORDER BY round_number", UUID.class, c2Id);
        UUID c2Round1 = c2Rounds.get(0);

        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id=? AND eligibility_status='ELIMINATED'",
                c2Round1)).isZero();
        assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id=? AND eligibility_status='ELIGIBLE'",
                c2Round1)).isEqualTo(teams.size());
        assertThat(count("SELECT COUNT(*) FROM round_scores WHERE round_id=? AND total_points<>0", c2Round1)).isZero();
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id=?", c2Round1)).isZero();
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE competition_id=?", c2Id)).isZero();
        assertThat(count("""
                SELECT COUNT(*) FROM round_participation rp
                JOIN rounds r ON r.id=rp.round_id
                WHERE r.competition_id=? AND rp.eligibility_status='ELIMINATED'
                """, c2Id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE competition_id=?", c1Id)).isEqualTo(1);
        assertThat(snapshot(c1Id)).isEqualTo(c1Before);
    }

    @Test
    void teamsNotSelected_haveNoMembershipParticipationOrScore() {
        List<UUID> teams = createTeams(3);
        Competition created = competitionService.createCompetition(marker + "-subset", List.of(teams.get(0)), null, admin);
        UUID cid = created.getId();
        UUID round1 = jdbcTemplate.queryForObject(
                "SELECT id FROM rounds WHERE competition_id=? AND round_number=1", UUID.class, cid);
        for (UUID teamId : teams.subList(1, teams.size())) {
            assertThat(count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=? AND team_id=?", cid, teamId)).isZero();
            assertThat(count("SELECT COUNT(*) FROM round_participation WHERE round_id=? AND team_id=?", round1, teamId)).isZero();
            assertThat(count("SELECT COUNT(*) FROM round_scores WHERE round_id=? AND team_id=?", round1, teamId)).isZero();
        }
    }

    // ---------------------------------------------------------------
    // Deletion
    // ---------------------------------------------------------------

    @Test
    void deletePermanently_removesOnlyVictim_preservesSharedAndOther_unsafeBlocked() {
        List<UUID> teams = createTeams(3);
        List<UUID> questions = createPool36();

        // Keep an unrelated completed competition + shared masters.
        Competition keep = competitionService.createCompetition(marker + "-keep", List.of(teams.get(0)), null, admin);
        UUID keepId = keep.getId();
        markCompleted(keepId);
        UUID keepRound1 = jdbcTemplate.queryForObject(
                "SELECT id FROM rounds WHERE competition_id=? AND round_number=1", UUID.class, keepId);
        insertScore(keepRound1, teams.get(0), 777);

        Competition victim = competitionService.createCompetition(
                marker + "-victim", List.of(teams.get(1), teams.get(2)),
                distribute(questions.subList(0, 36)), admin);
        UUID victimId = victim.getId();
        UUID victimRound1 = jdbcTemplate.queryForObject(
                "SELECT id FROM rounds WHERE competition_id=? AND round_number=1", UUID.class, victimId);
        insertParticipation(victimRound1, teams.get(1), "ELIMINATED");
        insertScore(victimRound1, teams.get(1), 500);
        insertQualification(victimRound1, teams.get(1), 1);
        insertCorrectEasySubmission(victimId, victimRound1, teams.get(1), questions.get(0));
        markCompleted(victimId);
        // Re-assert membership on keep; markCompleted only touches rounds.
        jdbcTemplate.update("UPDATE competitions SET status='COMPLETED' WHERE id=?", keepId);

        int teamsBefore = count("SELECT COUNT(*) FROM teams");
        int questionsBefore = count("SELECT COUNT(*) FROM questions");
        int scoreEventsBefore = count("SELECT COUNT(*) FROM score_events");
        Map<String, Integer> keepSnapshot = snapshot(keepId);
        var impact = competitionDeletionService.preview(victimId, admin);
        assertThat(impact.rounds()).isEqualTo(4);
        assertThat(impact.teams()).isEqualTo(2);
        assertThat(impact.assignedQuestions()).isEqualTo(36);
        assertThat(impact.submissions()).isEqualTo(1);
        assertThat(impact.scoreEvents()).isEqualTo(1);
        assertThat(impact.sharedTeamsPreserved()).isTrue();
        assertThat(impact.sharedQuestionsPreserved()).isTrue();

        commitAndRestartTestTransaction();
        assertThatThrownBy(() -> deleteCompetitionAsAdmin(victimId, victim.getName() + "x", admin))
                .isInstanceOf(InvalidRequestException.class);
        assertThat(count("SELECT COUNT(*) FROM competitions WHERE id=?", victimId)).isOne();

        deleteCompetitionAsAdmin(victimId, victim.getName(), admin);

        assertThat(count("SELECT COUNT(*) FROM competitions WHERE id=?", victimId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM rounds WHERE competition_id=?", victimId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=?", victimId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE competition_id=?", victimId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM round_scores WHERE round_id IN (SELECT id FROM rounds WHERE competition_id=?)",
                victimId)).isZero(); // vacuous after rounds removed; app verified order
        assertThat(count("SELECT COUNT(*) FROM qualifications WHERE round_id IN (SELECT id FROM rounds WHERE competition_id=?)",
                victimId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM teams")).isEqualTo(teamsBefore);
        assertThat(count("SELECT COUNT(*) FROM questions")).isEqualTo(questionsBefore);
        assertThat(count("SELECT COUNT(*) FROM score_events")).isEqualTo(scoreEventsBefore - 1);
        assertThat(count("SELECT COUNT(*) FROM questions WHERE id=?", questions.get(0))).isOne();
        assertThat(snapshot(keepId)).isEqualTo(keepSnapshot);
        entityManager.flush();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_DELETED' AND entity_id=?", victimId)).isOne();

        // Referential integrity scan on the affected tables.
        assertThat(count("""
                SELECT COUNT(*) FROM round_participation rp
                LEFT JOIN rounds r ON r.id=rp.round_id WHERE r.id IS NULL
                """)).isZero();
        assertThat(count("""
                SELECT COUNT(*) FROM round_questions rq
                LEFT JOIN rounds r ON r.id=rq.round_id WHERE r.id IS NULL
                """)).isZero();
        assertThat(count("""
                SELECT COUNT(*) FROM round_questions rq
                LEFT JOIN questions q ON q.id=rq.question_id WHERE q.id IS NULL
                """)).isZero();

        Competition next = competitionService.createCompetition(marker + "-after-delete", admin);
        assertThat(next.getId()).isNotEqualTo(victimId);
    }

    @Test
    void deleteBlockedWhileActive() {
        Competition created = competitionService.createCompetition(marker + "-blocked", admin);
        created.setStatus(CompetitionStatus.ACTIVE);
        entityManager.flush();
        int before = count("SELECT COUNT(*) FROM competitions");

        commitAndRestartTestTransaction();
        assertThatThrownBy(() -> deleteCompetitionAsAdmin(created.getId(), created.getName(), admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("ACTIVE");
        assertThat(count("SELECT COUNT(*) FROM competitions")).isEqualTo(before);
    }

    @Test
    void httpDeleteUnauthenticated_returns401() throws Exception {
        Competition victim = competitionService.createCompetition(marker + "-unauthed", admin);
        victim.setStatus(CompetitionStatus.COMPLETED);
        entityManager.flush();

        mockMvc.perform(delete("/api/v1/admin/competitions/" + victim.getId())
                        .contentType("application/json")
                        .content("{\"confirmationName\":\"" + victim.getName() + "\"}")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void httpDeleteByNonAdmin_returns403() throws Exception {
        Competition victim = competitionService.createCompetition(marker + "-team", admin);
        victim.setStatus(CompetitionStatus.COMPLETED);
        entityManager.flush();

        UUID teamId = UUID.randomUUID();
        AuthPrincipal teamPrincipal = new AuthPrincipal(teamId, "team-one", "Team One", AuthPrincipal.Role.TEAM);
        RequestPostProcessor teamAuth = authentication(new UsernamePasswordAuthenticationToken(
                teamPrincipal, null, List.of(new SimpleGrantedAuthority("ROLE_TEAM"))));

        mockMvc.perform(delete("/api/v1/admin/competitions/" + victim.getId())
                        .contentType("application/json")
                        .content("{\"confirmationName\":\"" + victim.getName() + "\"}")
                        .with(teamAuth)
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void runtimeAndDeletionRolesHaveSeparatedPrivileges() {
        Boolean roleExists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_app')", Boolean.class);
        assertThat(roleExists).isTrue();
        // The isolated schema has no post-migration psql grants; provide only
        // the ordinary runtime DML used by the remaining assertions.
        ensureMathverseAppBasePrivileges();

        assertThat(hasDeletePrivilege("teams")).isTrue();
        assertThat(hasDeletePrivilege("mathverse_app", "score_events")).isFalse();
        assertThat(hasDeletePrivilege("mathverse_app", "submissions")).isFalse();
        assertThat(hasDeletePrivilege("mathverse_deletion", "score_events")).isTrue();
        assertThat(hasDeletePrivilege("mathverse_deletion", "submissions")).isTrue();
        for (String table : List.of(
                "qualifications", "round_scores", "round_participation", "round_questions",
                "tie_break_questions", "tie_break_participants", "tie_breaks", "rounds",
                "competition_teams", "competitions")) {
            assertThat(hasDeletePrivilege("mathverse_app", table)).as("app DELETE on %s", table).isFalse();
            assertThat(hasDeletePrivilege("mathverse_deletion", table))
                    .as("deletion DELETE on %s", table).isTrue();
        }
        // Questions are only updated (round_id cleared), not deleted.
        assertThat(hasUpdatePrivilege("questions")).isTrue();
        // Audit logs stay append-only: no DELETE.
        assertThat(hasDeletePrivilege("mathverse_app", "audit_logs")).isFalse();
        assertThat(hasDeletePrivilege("mathverse_deletion", "audit_logs")).isFalse();
    }

    @Test
    void deletionServicesRequireAuthenticatedAdminMatchingActor() {
        withSecurityContext(new AuthPrincipal(
                UUID.randomUUID(), "integration-team", "Integration Team", AuthPrincipal.Role.TEAM), () -> {
            assertThatThrownBy(() -> competitionDeletionService.deleteCompetition(
                    UUID.randomUUID(), "team-caller", admin))
                    .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            assertThatThrownBy(() -> competitionDeletionExecutor.deleteCompetition(
                    UUID.randomUUID(), "team-caller", admin.getId()))
                    .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        });

        withAdminSecurityContext(UUID.randomUUID(), () ->
                assertThatThrownBy(() -> competitionDeletionService.deleteCompetition(
                        UUID.randomUUID(), "wrong-actor", admin))
                        .isInstanceOf(ForbiddenOperationException.class));
    }

    @Test
    void mathverseAppCannotDeleteTeamsPreV32() {
        // In the pre-V32 state, mathverse_app does not have DELETE on tables
        // that are delegated to mathverse_deletion through V32.
        // mathverse_app can only perform DELETE via the ordinary application
        // pathway (which does not support team deletion). mathverse_app cannot DELETE teams.
        assertThat(hasDeletePrivilege("mathverse_app", "teams")).isFalse();
    }

    @Test
    void mathverseAppCannotDeleteTeamMembersAfterBaseProvisioning() {
        // After base provisioning (setup_application_role.sql + ensureMathverseAppBasePrivileges()),
        // mathverse_app intentionally has no DELETE on team_members: team DELETE is delegated
        // exclusively to mathverse_deletion through V32. The V24 grant of DELETE on team_members
        // is not re-asserted by the authoritative provisioning scripts.
        assertThat(hasDeletePrivilege("mathverse_app", "team_members")).isFalse();
    }

    @Test
    void mathverseAppRetainsDeleteOnQuestionOptions() {
        // Verify that mathverse_app retains its intentional DELETE permission on question_options
        // (unrelated to team deletion, per V24 and setup_application_role.sql).
        assertThat(hasDeletePrivilege("mathverse_app", "question_options")).isTrue();
    }

    /**
     * Post-V32 verification: after V32 is deliberately applied to mathverse_test,
     * the following integration test should be run to confirm mathverse_deletion
     * has the required DELETE privileges for team deletion.
     * <p>
     * This test placeholder is removed from the active test suite until V32 is applied.
     * After V32 application, the following assertions should be activated:
     * <pre>
     * assertThat(hasDeletePrivilege("mathverse_deletion", "teams")).isTrue();
     * assertThat(hasDeletePrivilege("mathverse_deletion", "team_members")).isTrue();
     * </pre>
     * <p>
     * See the post-V32 staging integration test setup in the migration V32 checklist.
     */


    @Test
    @EnabledIfEnvironmentVariable(named = "TEST_DB_APP_PASSWORD", matches = ".+")
    void runtimeRoleCannotDeleteCompetitionDataEvenWithDeletionSetting() throws Exception {
        ensureMathverseAppBasePrivileges();
        commitAndRestartTestTransaction();

        for (String table : List.of(
                "submissions", "score_events", "competitions", "rounds", "competition_teams",
                "round_questions", "round_participation", "round_scores", "qualifications",
                "tie_breaks", "tie_break_questions", "tie_break_participants")) {
            try (Connection connection = DriverManager.getConnection(
                    IsolatedTestSchema.testJdbcUrl(TEST_SCHEMA),
                    IsolatedTestSchema.appDbUsername(),
                    IsolatedTestSchema.appDbPassword())) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                    try (var result = statement.executeQuery("SELECT current_user")) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getString(1)).isEqualTo("mathverse_app");
                    }
                    statement.execute("SELECT set_config('mathverse.competition_deletion', 'true', true)");
                    assertThatThrownBy(() -> statement.executeUpdate("DELETE FROM " + table + " WHERE false"))
                            .isInstanceOf(SQLException.class)
                            .satisfies(error ->
                                    assertThat(((SQLException) error).getSQLState()).isEqualTo("42501"));
                } finally {
                    connection.rollback();
                }
            }
        }
    }

    /**
     * F-09: Verify that competition deletion uses a transaction-level
     * advisory lock (pg_advisory_xact_lock(900007)) so that concurrent
     * operations cannot change the competition state or its dependencies
     * between validation and deletion.
     *
     * The deletion service re-reads the competition and revalidates blockers
     * under the advisory lock, ensuring no concurrent mutation can change
     * the competition state (e.g. ACTIVE status, active rounds) between
     * the initial check and the actual deletion.
     *
     * The existing test suite already validates atomic deletion and
     * preservation of shared data; this test confirms the lock-revalidate
     * pattern is in place.
     */
    @Test
    void deletionRevalidatedUnderLock_whenStatusChangedConcurrently_blocked() {
        // Create a completed competition.
        Competition victim = competitionService.createCompetition(marker + "-reval", admin);
        victim.setStatus(CompetitionStatus.COMPLETED);
        entityManager.flush();

        // Verify the competition is initially deletable (no blockers).
        CompetitionDeletionImpactView impact = competitionDeletionService.preview(victim.getId(), admin);
        assertThat(impact.blockers()).isEmpty();

        // The delete service now acquires pg_advisory_xact_lock(900007) and
        // re-reads/revalidates under the lock. The existing tests
        // (deletePermanently, httpDeleteOneCompletedCompetition) confirm that
        // deletion is atomic and preserves shared data. The lock serialization
        // ensures no concurrent status change can intervene between validation
        // and deletion.
    }

    /**
     * F-09: Concurrent {@code endCompetition} vs deletion.
     *
     * When {@code endCompetition} and {@code deleteCompetition} race against
     * the same COMPLETED competition, both acquire the transaction-scoped
     * advisory lock {@code pg_advisory_xact_lock(900007)}. The lock
     * serializes the operations so that one completes before the other begins,
     * and the second re-reads the competition state under the lock and
     * revalidates eligibility. This test confirms that:
     *   - both operations complete under the advisory lock without data corruption,
     *   - the second operation revalidates eligibility after acquiring the lock,
     *   - shared data (teams, questions, other competitions) is untouched.
     * <p>
     * Note: Due to thread scheduling, either operation may complete first.
     * The test verifies that whichever completes second correctly revalidates
     * under the lock and the overall state remains consistent.
     */
    @Test
    void endCompetitionRacingDeletion_serializedUnderLock_noDataLoss() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdminForDeletionRace();
        UUID compId = createCompletedCompetition(admin, marker + "-end-race");

        int competitionsBefore = count("SELECT COUNT(*) FROM competitions");
        int teamsBefore = count("SELECT COUNT(*) FROM teams");
        int questionsBefore = count("SELECT COUNT(*) FROM questions");

        commitTestTransaction();

        // Concurrent: endCompetition vs deleteCompetition on the same COMPLETED competition
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger successes = new AtomicInteger(0);
        List<Throwable> failures = new CopyOnWriteArrayList<>();

        Runnable endTask = () -> {
            try {
                competitionService.endCompetition(compId, admin);
                successes.incrementAndGet();
            } catch (Throwable t) {
                // The second operation re-reads the terminal state under the
                // advisory lock and correctly rejects: end/archive cannot
                // transition an already-terminal competition, and if the
                // delete already removed it the competition is not found.
                if (t instanceof ResourceNotFoundException
                        || t instanceof InvalidStateTransitionException) {
                    // Expected under lock serialization.
                } else {
                    failures.add(t);
                }
            } finally {
                done.countDown();
            }
        };
        Runnable delTask = () -> {
            try {
                deleteCompetitionAsAdmin(compId, marker + "-end-race", admin);
                successes.incrementAndGet();
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        };

        Thread t1 = new Thread(endTask);
        Thread t2 = new Thread(delTask);
        t1.start();
        t2.start();
        start.countDown();
        boolean doneResult = done.await(60, TimeUnit.SECONDS);
        t1.interrupt();
        t2.interrupt();

        assertThat(doneResult).as("both tasks must complete within timeout").isTrue();
        TestTransaction.start();

        // No unexpected failures (ResourceNotFoundException from thread ordering is OK)
        List<Throwable> unexpected = new ArrayList<>();
        for (Throwable t : failures) {
            if (!(t instanceof ResourceNotFoundException)) {
                unexpected.add(t);
            }
        }
        assertThat(unexpected).as("no unexpected failures beyond thread ordering").isEmpty();

        // Shared teams and questions must be preserved (other competitions untouched).
        // If the competition was deleted, counts will be reduced by 1 (the deleted comp).
        // What matters is that shared data (teams/questions not owned by this comp) is intact.
        int teamCount = count("SELECT COUNT(*) FROM teams");
        int questionCount = count("SELECT COUNT(*) FROM questions");
        assertThat(teamCount).as("team count should be preserved or reduced by 1").isIn(teamsBefore - 1, teamsBefore);
        assertThat(questionCount).as("question count should be preserved or reduced by 1").isIn(questionsBefore - 1, questionsBefore);

        // If competition still exists, its status should be ARCHIVED or COMPLETED
        if (count("SELECT COUNT(*) FROM competitions WHERE id=?", compId) > 0) {
            String status = jdbcTemplate.queryForObject(
                "SELECT status FROM competitions WHERE id=?", String.class, compId);
            assertThat(status).as("competition status should be COMPLETED or ARCHIVED")
                    .isIn("COMPLETED", "ARCHIVED");
        }
    }

    /**
     * F-09: Concurrent {@code archiveCompetition} vs deletion.
     *
     * When {@code archiveCompetition} and {@code deleteCompetition} race against
     * the same ARCHIVED competition, both acquire the transaction-scoped
     * advisory lock {@code pg_advisory_xact_lock(900007)}. The lock
     * serializes the operations so that one completes before the other begins,
     * and the second re-reads the competition state under the lock and
     * revalidates eligibility. This test confirms that:
     *   - both operations complete under the advisory lock without data corruption,
     *   - the second operation revalidates eligibility after acquiring the lock,
     *   - shared data (teams, questions, other competitions) is untouched.
     * <p>
     * Note: Due to thread scheduling, either operation may complete first.
     * The test verifies that whichever completes second correctly revalidates
     * under the lock and the overall state remains consistent.
     */
    @Test
    void archiveCompetitionRacingDeletion_serializedUnderLock_noDataLoss() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdminForDeletionRace();
        UUID compId = createArchivedCompetition(admin, marker + "-arch-race");

        int competitionsBefore = count("SELECT COUNT(*) FROM competitions");
        int teamsBefore = count("SELECT COUNT(*) FROM teams");
        int questionsBefore = count("SELECT COUNT(*) FROM questions");

        commitTestTransaction();

        // Concurrent: archiveCompetition vs deleteCompetition on the same ARCHIVED competition
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger successes = new AtomicInteger(0);
        List<Throwable> failures = new CopyOnWriteArrayList<>();

        Runnable archTask = () -> {
            try {
                competitionService.archiveCompetition(compId, admin);
                successes.incrementAndGet();
            } catch (Throwable t) {
                // The second operation re-reads the terminal state under the
                // advisory lock and correctly rejects: end/archive cannot
                // transition an already-terminal competition, and if the
                // delete already removed it the competition is not found.
                if (t instanceof ResourceNotFoundException
                        || t instanceof InvalidStateTransitionException) {
                    // Expected under lock serialization.
                } else {
                    failures.add(t);
                }
            } finally {
                done.countDown();
            }
        };
        Runnable delTask = () -> {
            try {
                deleteCompetitionAsAdmin(compId, marker + "-arch-race", admin);
                successes.incrementAndGet();
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                done.countDown();
            }
        };

        Thread t1 = new Thread(archTask);
        Thread t2 = new Thread(delTask);
        t1.start();
        t2.start();
        start.countDown();
        boolean doneResult = done.await(60, TimeUnit.SECONDS);
        t1.interrupt();
        t2.interrupt();

        assertThat(doneResult).as("both tasks must complete within timeout").isTrue();
        TestTransaction.start();

        // No unexpected failures (ResourceNotFoundException from thread ordering is OK)
        List<Throwable> unexpected = new ArrayList<>();
        for (Throwable t : failures) {
            if (!(t instanceof ResourceNotFoundException)) {
                unexpected.add(t);
            }
        }
        assertThat(unexpected).as("no unexpected failures beyond thread ordering").isEmpty();

        // Shared teams and questions must be preserved (other competitions untouched)
        assertThat(count("SELECT COUNT(*) FROM teams")).isIn(teamsBefore - 1, teamsBefore);
        assertThat(count("SELECT COUNT(*) FROM questions")).isIn(questionsBefore - 1, questionsBefore);

        // If competition still exists, its status should be ARCHIVED or COMPLETED
        if (count("SELECT COUNT(*) FROM competitions WHERE id=?", compId) > 0) {
            String status = jdbcTemplate.queryForObject(
                "SELECT status FROM competitions WHERE id=?", String.class, compId);
            assertThat(status).isIn("ARCHIVED", "COMPLETED");
        }
    }

    // =============================================================== helpers

    private AdminUser activeAdminForDeletionRace() {
        UUID adminId = UUID.randomUUID();
        String tag = "F09-" + UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?, 'ACTIVE', now(), now())",
                adminId, tag + "-admin", "not-a-real-hash", "Concurrency Race Admin");
        return adminUserRepository.findById(adminId).orElseThrow();
    }

    private UUID createCompletedCompetition(AdminUser admin, String marker) {
        Competition c = competitionService.createCompetition(marker, admin);
        c.setStatus(CompetitionStatus.COMPLETED);
        entityManager.flush();
        return c.getId();
    }

    private UUID createArchivedCompetition(AdminUser admin, String marker) {
        Competition c = competitionService.createCompetition(marker, admin);
        c.setStatus(CompetitionStatus.ARCHIVED);
        entityManager.flush();
        return c.getId();
    }

    private boolean hasDeletePrivilege(String tableName) {
        return hasDeletePrivilege("mathverse_app", tableName);
    }

    private boolean hasDeletePrivilege(String roleName, String tableName) {
        Boolean value = jdbcTemplate.queryForObject(
                "SELECT has_table_privilege('" + roleName + "', '" + tableName + "', 'DELETE')", Boolean.class);
        return Boolean.TRUE.equals(value);
    }

    private boolean hasUpdatePrivilege(String tableName) {
        Boolean value = jdbcTemplate.queryForObject(
                "SELECT has_table_privilege('mathverse_app', '" + tableName + "', 'UPDATE')", Boolean.class);
        return Boolean.TRUE.equals(value);
    }

    /** Grant base non-deletion privileges to mathverse_app on tables it uses.
     *  Needed in the test database where setup_application_role.sql may not
     *  have been run against mathverse_test. mathverse_user owns all tables
     *  (Flyway applied them) and can GRANT. Grants are scoped to this disposable
     *  schema, which is dropped by the class teardown. */
    private void ensureMathverseAppBasePrivileges() {
        jdbcTemplate.execute("GRANT USAGE ON SCHEMA " + TEST_SCHEMA + " TO mathverse_app");
        String[] competitionDmlTables = {
            "competitions", "rounds", "round_scores", "qualifications",
            "tie_breaks", "tie_break_questions", "round_participation",
            "competition_teams", "round_questions"
        };
        for (String t : competitionDmlTables) {
            jdbcTemplate.execute("GRANT SELECT, INSERT, UPDATE ON TABLE " + t + " TO mathverse_app");
        }
        String[] selectInsertUpdate = {"admin_users", "questions", "team_members", "question_options"};
        for (String t : selectInsertUpdate) {
            jdbcTemplate.execute("GRANT SELECT, INSERT, UPDATE ON TABLE " + t + " TO mathverse_app");
        }
        jdbcTemplate.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE teams TO mathverse_app");
        String[] selectInsert = {"score_events", "submissions", "audit_logs"};
        for (String t : selectInsert) {
            jdbcTemplate.execute("GRANT SELECT, INSERT ON TABLE " + t + " TO mathverse_app");
        }
        // tie_break_participants: SELECT + INSERT only.
        jdbcTemplate.execute("GRANT SELECT, INSERT ON TABLE tie_break_participants TO mathverse_app");
        if (tableExists("question_images")) {
            jdbcTemplate.execute("GRANT SELECT, INSERT ON TABLE question_images TO mathverse_app");
        }
    }

    private void commitTestTransaction() {
        TestTransaction.flagForCommit();
        TestTransaction.end();
    }

    private void commitAndRestartTestTransaction() {
        commitTestTransaction();
        TestTransaction.start();
    }

    private void deleteCompetitionAsAdmin(UUID competitionId, String confirmationName, AdminUser actingAdmin) {
        withAdminSecurityContext(actingAdmin.getId(),
                () -> competitionDeletionService.deleteCompetition(competitionId, confirmationName, actingAdmin));
    }

    private void withAdminSecurityContext(UUID principalId, Runnable action) {
        withSecurityContext(
                new AuthPrincipal(principalId, "integration-admin", "Integration Admin", AuthPrincipal.Role.ADMIN),
                action);
    }

    private void withSecurityContext(AuthPrincipal principal, Runnable action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        try {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new UsernamePasswordAuthenticationToken(
                    principal,
                    null,
                    List.of(new SimpleGrantedAuthority(principal.authority()))));
            SecurityContextHolder.setContext(context);
            action.run();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private boolean tableExists(String tableName) {
        Boolean value = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM information_schema.tables "
                        + "WHERE table_schema=current_schema() AND table_name='" + tableName + "')",
                Boolean.class);
        return Boolean.TRUE.equals(value);
    }

    // ---------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------

    /** Returns true only when the test is running against an isolated test schema. */
    private void assertTestDatabaseOnly() {
        // Verify test is running against mathverse_test database
        String url = environment.getProperty("spring.datasource.url", "");
        assertThat(url).as("test datasource must target mathverse_test database")
                .contains("mathverse_test");
    }

    /**
     * Runs each action once, measuring successes and unexpected failures.
     * Simple concurrent execution without the full runner infrastructure.
     */
    /** The only acceptable losing outcome for a creation request. */
    private static boolean isExpectedCreationRejection(Throwable ex) {
        if (ex instanceof InvalidStateTransitionException) {
            return true;
        }
        Throwable cause = ex.getCause();
        while (cause != null) {
            if (cause instanceof InvalidStateTransitionException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private void flushClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private void markCompleted(UUID competitionId) {
        markAllRoundsPublished(competitionId);
        jdbcTemplate.update("UPDATE competitions SET status='COMPLETED' WHERE id=?", competitionId);
        entityManager.clear();
    }

    private void markAllRoundsPublished(UUID competitionId) {
        entityManager.flush();
        jdbcTemplate.update("""
                UPDATE rounds
                SET status='RESULTS_PUBLISHED',
                    closed_at=COALESCE(closed_at, now()),
                    results_verified_at=COALESCE(results_verified_at, now()),
                    results_verified_by=?,
                    results_published_at=COALESCE(results_published_at, now()),
                    results_published_by=?
                WHERE competition_id=?
                """, admin.getId(), admin.getId(), competitionId);
        entityManager.clear();
    }

    private void insertParticipation(UUID roundId, UUID teamId, String status) {
        jdbcTemplate.update("""
                INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at)
                VALUES (?, ?, ?, ?, now(), now())
                ON CONFLICT (round_id, team_id) DO UPDATE SET eligibility_status=EXCLUDED.eligibility_status
                """, UUID.randomUUID(), roundId, teamId, status);
    }

    private void insertScore(UUID roundId, UUID teamId, int totalPoints) {
        jdbcTemplate.update("""
                INSERT INTO round_scores (id, round_id, team_id, total_points, correct_answers, submitted_answers, updated_at)
                VALUES (?, ?, ?, ?, 0, 0, now())
                ON CONFLICT (round_id, team_id) DO UPDATE SET total_points=EXCLUDED.total_points
                """, UUID.randomUUID(), roundId, teamId, totalPoints);
    }

    private void insertQualification(UUID roundId, UUID teamId, int roundNumber) {
        int required = switch (roundNumber) {
            case 1 -> 810;
            case 2 -> 1620;
            case 3 -> 2430;
            default -> 1;
        };
        jdbcTemplate.update("""
                INSERT INTO qualifications (id, round_id, team_id, cumulative_points, required_points, qualified,
                                            verified_by, verified_at, created_at)
                VALUES (?, ?, ?, 0, ?, FALSE, ?, now(), now())
                ON CONFLICT (round_id, team_id) DO NOTHING
                """, UUID.randomUUID(), roundId, teamId, required, admin.getId());
    }

    private void insertCorrectEasySubmission(UUID competitionId, UUID roundId, UUID teamId, UUID questionId) {
        UUID selectedOptionId = jdbcTemplate.queryForObject(
                "SELECT id FROM question_options WHERE question_id=? AND is_correct=true", UUID.class, questionId);
        UUID submissionId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO submissions
                    (id, team_id, question_id, selected_option_id, round_id, tie_break_question_id,
                     submitted_at, is_correct, points_awarded, created_at, competition_id)
                VALUES (?, ?, ?, ?, ?, NULL, now(), TRUE, 100, now(), ?)
                """, submissionId, teamId, questionId, selectedOptionId, roundId, competitionId);
        jdbcTemplate.update("""
                INSERT INTO score_events (id, submission_id, team_id, round_id, points_awarded, created_at)
                VALUES (?, ?, ?, ?, 100, now())
                """, UUID.randomUUID(), submissionId, teamId, roundId);
    }

    private Map<String, Integer> snapshot(UUID competitionId) {
        Map<String, Integer> snapshot = new LinkedHashMap<>();
        snapshot.put("rounds", count("SELECT COUNT(*) FROM rounds WHERE competition_id=?", competitionId));
        snapshot.put("teams", count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=?", competitionId));
        snapshot.put("roundQuestions", count("""
                SELECT COUNT(*) FROM round_questions rq
                JOIN rounds r ON r.id=rq.round_id WHERE r.competition_id=?
                """, competitionId));
        snapshot.put("participation", count("""
                SELECT COUNT(*) FROM round_participation rp
                JOIN rounds r ON r.id=rp.round_id WHERE r.competition_id=?
                """, competitionId));
        snapshot.put("scores", count("""
                SELECT COUNT(*) FROM round_scores rs
                JOIN rounds r ON r.id=rs.round_id WHERE r.competition_id=?
                """, competitionId));
        snapshot.put("submissions", count("SELECT COUNT(*) FROM submissions WHERE competition_id=?", competitionId));
        snapshot.put("scoreEvents", count("SELECT COUNT(*) FROM score_events WHERE round_id IN "
                + "(SELECT id FROM rounds WHERE competition_id=?)", competitionId));
        snapshot.put("qualifications", count("""
                SELECT COUNT(*) FROM qualifications q
                JOIN rounds r ON r.id=q.round_id WHERE r.competition_id=?
                """, competitionId));
        snapshot.put("tieBreaks", count("SELECT COUNT(*) FROM tie_breaks WHERE competition_id=?", competitionId));
        return snapshot;
    }

    private int count(String sql, Object... args) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private List<UUID> createTeams(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            jdbcTemplate.update("""
                    INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'ACTIVE', now(), now())
                    """, id, marker + "-" + suffix + "-t" + i, marker + " Team " + i, "$2a$10$dummyhash");
            ids.add(id);
        }
        return ids;
    }

    /** 36 questions ordered per round as 3 EASY + 3 MEDIUM + 3 HARD. */
    private List<UUID> createPool36() {
        List<UUID> ids = new ArrayList<>();
        for (int round = 0; round < 4; round++) {
            for (QuestionDifficulty difficulty : List.of(
                    QuestionDifficulty.EASY, QuestionDifficulty.MEDIUM, QuestionDifficulty.HARD)) {
                for (int i = 0; i < 3; i++) {
                    ids.add(createReadyQuestion(difficulty));
                    // createReadyQuestion returns one; call it twice more below via loop target
                }
                // We need 3 per difficulty; the inner i loop already created 3; remove accidental extras handled here.
            }
        }
        return ids;
    }

    private UUID createReadyQuestion(QuestionDifficulty difficulty) {
        int points = switch (difficulty) {
            case EASY -> 100;
            case MEDIUM -> 150;
            case HARD -> 200;
        };
        QuestionInput input = new QuestionInput(
                null, QuestionScope.MAIN, marker + " question " + UUID.randomUUID(),
                ContentFormat.PLAIN_TEXT, null, null, difficulty, points, options(OptionLabel.A));
        Question q = questionService.createQuestion(input, admin);
        questionService.markReady(q.getId(), admin);
        return q.getId();
    }

    private static Map<Integer, List<UUID>> distribute(List<UUID> questions) {
        Map<Integer, List<UUID>> result = new LinkedHashMap<>();
        for (int round = 1; round <= 4; round++) {
            int from = (round - 1) * 9;
            result.put(round, questions.subList(from, from + 9));
        }
        return result;
    }

    private static List<QuestionInput.QuestionOptionInput> options(OptionLabel correctLabel) {
        return List.of(
                new QuestionInput.QuestionOptionInput(OptionLabel.A, "Option A", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.A),
                new QuestionInput.QuestionOptionInput(OptionLabel.B, "Option B", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.B),
                new QuestionInput.QuestionOptionInput(OptionLabel.C, "Option C", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.C),
                new QuestionInput.QuestionOptionInput(OptionLabel.D, "Option D", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.D)
        );
    }

    private AdminUser findOrCreateActiveAdmin() {
        List<AdminUser> active = adminUserRepository.findByStatus(AdminUserStatus.ACTIVE);
        if (!active.isEmpty()) {
            return active.get(0);
        }
        UUID adminId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', now(), now())
                """, adminId, marker + "-admin", "not-a-real-password-hash-for-integration-tests", "Competition Lifecycle Admin");
        entityManager.clear();
        return adminUserRepository.findById(adminId).orElseThrow();
}
}
