package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionStatus;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.superover.PauseCause;
import com.mathverse.superover.SuperOverCreationRequest;
import com.mathverse.superover.SuperOverEligibilityView;
import com.mathverse.superover.SuperOverIneligibleTeamView;
import com.mathverse.superover.SuperOverService;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakQuestion;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.superover.TieBreakStatus;
import com.mathverse.team.TeamRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;

/** PostgreSQL integration coverage of the approved Super Over lifecycle on Flyway V1..V26. */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SuperOverServiceIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("super_over_service");
    private static final String TEST_DATASOURCE_URL = IsolatedTestSchema.testJdbcUrl(TEST_SCHEMA);
    private static final String TEST_FLYWAY_URL = IsolatedTestSchema.adminJdbcUrl();

    @Autowired private SuperOverService superOverService;
    @Autowired private QuestionService questionService;
    @Autowired private QuestionRepository questionRepository;
    @Autowired private QuestionOptionRepository questionOptionRepository;
    @Autowired private SubmissionRepository submissionRepository;
    @Autowired private TieBreakRepository tieBreakRepository;
    @Autowired private TieBreakQuestionRepository tieBreakQuestionRepository;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private RoundRepository roundRepository;
    @Autowired private TeamRepository teamRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private org.springframework.core.env.Environment environment;
    @Autowired private jakarta.persistence.EntityManager entityManager;

    @DynamicPropertySource
    static void registerIsolatedSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
    }

    @AfterAll
    static void dropIsolatedSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    @DynamicPropertySource
    static void flywayProps(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.url", () -> TEST_FLYWAY_URL);
        registry.add("spring.flyway.schemas", () -> TEST_SCHEMA);
        registry.add("spring.flyway.default-schema", () -> TEST_SCHEMA);
    }

    /** Test-owned fixture holding competition, round4, teams, admin, and prepared question IDs. */
    private record Fixture(UUID competitionId, UUID round4Id, List<UUID> teamIds, AdminUser admin,
                           List<UUID> preparedQuestionIds) {
    }

    @Test
    void verifiedMaxScoreAndCorrectCountTieRequiresAdminSelectionAndPublishesOnlySelectedQuestions() {
        Fixture f = fixture(3, 1000, 1000, 1000);
        setRound4CorrectAnswers(f, 4, 4, 2);
        List<UUID> selectedQuestions = publish(f, 2);
        List<UUID> participants = f.teamIds.subList(0, 2);

        TieBreak tieBreak = create(f, participants, 300);

        assertThat(tieBreak.getStatus()).isEqualTo(TieBreakStatus.READY);
        assertThat(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId()))
                .extracting(slot -> slot.getQuestion().getId()).containsExactlyElementsOf(selectedQuestions);
        assertThat(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId())).hasSize(2);
        assertThat(jdbcTemplate.queryForList(
                "SELECT team_id FROM tie_break_participants WHERE tie_break_id=? ORDER BY team_id",
                UUID.class, tieBreak.getId())).containsExactlyInAnyOrderElementsOf(participants);
        assertThat(questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER,
                com.mathverse.question.QuestionStatus.PUBLISHED)).hasSize(2);
        assertThat(questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER,
                com.mathverse.question.QuestionStatus.READY)).hasSize(3);
    }

    @Test
    void round4CorrectAnswerComparisonCanResolveMainScoreTieWithoutStartingSuperOver() {
        Fixture f = fixture(2, 1000, 1000);
        setRound4CorrectAnswers(f, 5, 4);
        List<UUID> ids = f.teamIds;
        SuperOverCreationRequest request = new SuperOverCreationRequest(f.competitionId, ids, 120);

        assertThatThrownBy(() -> superOverService.createSuperOver(request, f.admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("comparison resolved");
        assertThat(tieBreakRepository.findByCompetitionId(f.competitionId)).isEmpty();
    }

    // =====================================================================
    // Admin eligibility preview (discovery only; nothing auto-enrolled)
    // =====================================================================

    @Test
    void eligibilityPreviewListsTeamsStillTiedAtMaxAfterRound4CorrectAnswerComparison() {
        Fixture f = fixture(3, 1000, 1000, 1000);
        setRound4CorrectAnswers(f, 4, 4, 1);

        SuperOverEligibilityView view = superOverService.getSuperOverEligibility(f.competitionId, f.admin);

        assertThat(view.competitionId()).isEqualTo(f.competitionId);
        assertThat(view.round4Status()).isEqualTo(RoundStatus.RESULTS_VERIFIED);
        assertThat(view.maxCumulativeScore()).isEqualTo(1000);
        assertThat(view.round4CorrectAnswers()).isEqualTo(4);
        assertThat(view.eligibleTeams()).hasSize(2);
        assertThat(view.eligibleTeams())
                .extracting(com.mathverse.superover.SuperOverEligibilityTeamView::teamId)
                .containsExactlyInAnyOrder(f.teamIds.get(0), f.teamIds.get(1));
        assertThat(view.eligibleTeams()).allSatisfy(team -> {
            assertThat(team.teamName()).isNotBlank();
            assertThat(team.cumulativeScore()).isEqualTo(1000);
            assertThat(team.round4CorrectAnswers()).isEqualTo(4);
        });
        // read-only preview; no participants enrolled, no tie break created
        assertThat(tieBreakRepository.findByCompetitionId(f.competitionId)).isEmpty();
    }

    @Test
    void eligibilityPreviewRequiresRound4VerifiedOrPublished() {
        Fixture f = fixture(2, 1000, 1000);
        jdbcTemplate.update("UPDATE rounds SET status='RESULTS_PENDING' WHERE id=?", f.round4Id);
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> superOverService.getSuperOverEligibility(f.competitionId, f.admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("verified");
    }

    @Test
    void eligibilityPreviewSumsCumulativeScoresAcrossRounds1To4() {
        Fixture f = fixture(2, 350, 350); // Round 4 points=350; Rounds 1-3 below
        UUID r1 = jdbcTemplate.queryForObject("SELECT id FROM rounds WHERE competition_id=? AND round_number=1", UUID.class, f.competitionId);
        UUID r2 = jdbcTemplate.queryForObject("SELECT id FROM rounds WHERE competition_id=? AND round_number=2", UUID.class, f.competitionId);
        UUID r3 = jdbcTemplate.queryForObject("SELECT id FROM rounds WHERE competition_id=? AND round_number=3", UUID.class, f.competitionId);
        for (UUID roundId : List.of(r1, r2, r3)) {
            for (UUID teamId : f.teamIds) {
                jdbcTemplate.update("INSERT INTO round_scores (id,round_id,team_id,total_points,correct_answers,submitted_answers,updated_at) VALUES (?,?,?,?,0,0,now())",
                        UUID.randomUUID(), roundId, teamId, 500);
            }
        }
        entityManager.flush();
        entityManager.clear();

        SuperOverEligibilityView view = superOverService.getSuperOverEligibility(f.competitionId, f.admin);

        assertThat(view.maxCumulativeScore()).isEqualTo(1850);
        assertThat(view.eligibleTeams()).hasSize(2);
    }

    @Test
    void eligibilityPreviewRound4Published_isAvailable() {
        Fixture f = fixture(2, 1000, 1000);
        jdbcTemplate.update("UPDATE rounds SET status='RESULTS_PUBLISHED', results_published_at=now() WHERE id=?", f.round4Id);
        entityManager.flush();
        entityManager.clear();

        SuperOverEligibilityView view = superOverService.getSuperOverEligibility(f.competitionId, f.admin);
        assertThat(view.round4Status()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);
    }

    @Test
    void eligibilityPreviewRequiresActiveAdmin() {
        Fixture f = fixture(2, 1000, 1000);
        assertThatThrownBy(() -> superOverService.getSuperOverEligibility(f.competitionId, null))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    // =====================================================================

    @Test
    void selectedParticipantMustRemainTiedAfterRound4Comparison() {
        Fixture f = fixture(3, 1000, 1000, 1000);
        setRound4CorrectAnswers(f, 4, 4, 1);
        publish(f, 1);

        assertThatThrownBy(() -> superOverService.createSuperOver(
                new SuperOverCreationRequest(f.competitionId, List.of(f.teamIds.get(0), f.teamIds.get(2)), 120), f.admin))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("still tied");
        assertThat(tieBreakRepository.findByCompetitionId(f.competitionId)).isEmpty();
    }

    @Test
    void overallTimerStartsAllSelectedQuestionsTogetherAndHighestScoreBeatsEarlierLowerScore() {
        Fixture f = fixture(2, 1200, 1200);
        List<UUID> questionIds = publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 300);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();

        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        assertThat(slots).hasSize(2);
        assertThat(slots).allSatisfy(slot -> {
            assertThat(slot.getStartedAt()).isEqualTo(slots.get(0).getStartedAt());
            assertThat(slot.getDeadlineAt()).isEqualTo(slots.get(0).getDeadlineAt());
            assertThat(slot.getQuestion().getPoints()).isZero();
        });
        assertThat(slots).extracting(slot -> slot.getQuestion().getId()).containsExactlyElementsOf(questionIds);

        Instant submitted = Instant.now().minusSeconds(4);
        insertCorrectSubmission(slots.get(0), f.teamIds.get(1), submitted);
        insertCorrectSubmission(slots.get(0), f.teamIds.get(0), submitted.plusMillis(1));
        insertCorrectSubmission(slots.get(1), f.teamIds.get(0), submitted.plusMillis(2));
        expire(f, tieBreak.getId());

        superOverService.settleExpiredSuperOverSlots();
        entityManager.flush();
        entityManager.clear();

        TieBreak settled = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(settled.getStatus()).isEqualTo(TieBreakStatus.COMPLETED);
        assertThat(settled.getWinnerTeam().getId()).isEqualTo(f.teamIds.get(0));
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE tie_break_question_id IN (SELECT id FROM tie_break_questions WHERE tie_break_id=?) AND points_awarded=100", tieBreak.getId())).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE submission_id IN (SELECT id FROM submissions WHERE tie_break_question_id IN (SELECT id FROM tie_break_questions WHERE tie_break_id=?))", tieBreak.getId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM round_scores WHERE round_id=? AND total_points=1200", f.round4Id)).isEqualTo(2);
    }

    @Test
    void winnerSelection_onePublishedQuestionRequiresNoAttemptOnAnyOtherQuestion() {
        Fixture f = fixture(2, 1200, 1200);
        publish(f, 1); // only one published Super Over question
        TieBreak tieBreak = create(f, f.teamIds, 300);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        assertThat(slots).hasSize(1);
        Instant correctAt = Instant.now().minusSeconds(3);
        insertCorrectSubmission(slots.get(0), f.teamIds.get(1), correctAt);
        insertIncorrectSubmission(slots.get(0), f.teamIds.get(0), correctAt.minusMillis(1)); // incorrect does not count
        expire(f, tieBreak.getId());

        superOverService.settleExpiredSuperOverSlots();

        assertThat(tieBreakRepository.findById(tieBreak.getId()).orElseThrow().getStatus())
                .isEqualTo(TieBreakStatus.COMPLETED);
        assertThat(tieBreakRepository.findById(tieBreak.getId()).orElseThrow().getWinnerTeam().getId())
                .isEqualTo(f.teamIds.get(1));
    }

    @Test
    void winnerSelection_twoPublishedQuestionsCorrectCountBeatsUnansweredQuestionsAndIncorrectAnswers() {
        Fixture f = fixture(2, 1200, 1200);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 300);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        assertThat(slots).hasSize(2);
        Instant base = Instant.now().minusSeconds(4);
        insertCorrectSubmission(slots.get(0), f.teamIds.get(0), base);
        insertCorrectSubmission(slots.get(1), f.teamIds.get(0), base.plusMillis(1));
        insertIncorrectSubmission(slots.get(1), f.teamIds.get(1), base); // one incorrect + one unanswered is not a correct count
        expire(f, tieBreak.getId());

        superOverService.settleExpiredSuperOverSlots();

        assertThat(tieBreakRepository.findById(tieBreak.getId()).orElseThrow().getWinnerTeam().getId())
                .isEqualTo(f.teamIds.get(0));
    }

    @Test
    void winnerSelection_unequalCorrectAnswerCountsBeatEarlierAcceptedAt() {
        Fixture f = fixture(2, 1200, 1200);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 300);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        Instant base = Instant.now().minusSeconds(4);
        insertCorrectSubmission(slots.get(0), f.teamIds.get(1), base); // earlier, but only one correct
        insertCorrectSubmission(slots.get(0), f.teamIds.get(0), base.plusMillis(1)); // two correct
        insertCorrectSubmission(slots.get(1), f.teamIds.get(0), base.plusMillis(2));
        expire(f, tieBreak.getId());

        superOverService.settleExpiredSuperOverSlots();

        assertThat(tieBreakRepository.findById(tieBreak.getId()).orElseThrow().getWinnerTeam().getId())
                .isEqualTo(f.teamIds.get(0)); // correct count first; earliest acceptedAt only breaks equal counts
    }

    @Test
    void equalSuperOverScoresUseEarliestCorrectSubmissionAcrossBothQuestions() {
        Fixture f = fixture(2, 1200, 1200);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 300);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        Instant earliest = Instant.now().minusSeconds(3);
        insertCorrectSubmission(slots.get(1), f.teamIds.get(1), earliest);
        insertCorrectSubmission(slots.get(0), f.teamIds.get(0), earliest.plusMillis(1));
        expire(f, tieBreak.getId());

        superOverService.settleExpiredSuperOverSlots();

        assertThat(tieBreakRepository.findById(tieBreak.getId()).orElseThrow().getWinnerTeam().getId())
                .isEqualTo(f.teamIds.get(1));
        assertThat(count("SELECT COUNT(*) FROM round_scores WHERE round_id=? AND total_points=1200", f.round4Id)).isEqualTo(2);
    }

    @Test
    void tiedEarliestCorrectScoresBecomeUnresolvedAndAdminResolutionIsAudited() {
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 300);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        Instant sameTime = Instant.now().minusSeconds(3);
        insertCorrectSubmission(slots.get(0), f.teamIds.get(0), sameTime);
        insertCorrectSubmission(slots.get(1), f.teamIds.get(1), sameTime);
        expire(f, tieBreak.getId());
        superOverService.settleExpiredSuperOverSlots();
        entityManager.flush();
        entityManager.clear();

        assertThat(tieBreakRepository.findById(tieBreak.getId()).orElseThrow().getStatus())
                .isEqualTo(TieBreakStatus.UNRESOLVED);
        assertThatThrownBy(() -> superOverService.resolveSuperOver(tieBreak.getId(), f.admin, " ", f.teamIds.get(0)))
                .isInstanceOf(InvalidRequestException.class);
        TieBreak resolved = superOverService.resolveSuperOver(tieBreak.getId(), f.admin,
                "Organizer decision after equal Super Over outcome", f.teamIds.get(0));
        assertThat(resolved.getWinnerTeam().getId()).isEqualTo(f.teamIds.get(0));
        assertThat(resolved.getResolutionNote()).contains("Organizer decision");
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action='SUPER_OVER_RESOLVED' AND actor_admin_id=? AND entity_id=?", f.admin.getId(), tieBreak.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE submission_id IN (SELECT id FROM submissions WHERE tie_break_question_id IN (SELECT id FROM tie_break_questions WHERE tie_break_id=?))", tieBreak.getId())).isZero();
    }

    @Test
    void winnerSelection_incorrectAndPostDeadlineCorrectSubmissionsDoNotCount() {
        Fixture f = fixture(2, 1200, 1200);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 300);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        Instant base = Instant.now().minusSeconds(4);
        insertCorrectSubmission(slots.get(0), f.teamIds.get(0), base);
        insertIncorrectSubmission(slots.get(0), f.teamIds.get(1), base.minusMillis(1));
        expire(f, tieBreak.getId());
        // Team 1 has no pre-deadline correct answer; insert another correct answer explicitly after the shared deadline.
        insertCorrectSubmission(slots.get(1), f.teamIds.get(1), Instant.now());

        superOverService.settleExpiredSuperOverSlots();

        assertThat(tieBreakRepository.findById(tieBreak.getId()).orElseThrow().getWinnerTeam().getId())
                .isEqualTo(f.teamIds.get(0));
    }

    // =====================================================================
    // F-02: Super Over master question reuse across competitions
    // =====================================================================

    @Test
    void superOverMasterQuestionReusedAcrossDifferentCompetitions() {
        // Competition A: create a Super Over using the shared master question Q1.
        Fixture fA = fixture(2, 1200, 1200);
        List<UUID> publishedA = publish(fA, 1); // exactly one published master question (Q1)
        UUID q1 = publishedA.get(0);
        TieBreak soA = create(fA, fA.teamIds, 300);
        assertThat(soA.getStatus()).isEqualTo(TieBreakStatus.READY);
        List<TieBreakQuestion> slotsA = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(soA.getId());
        assertThat(slotsA).extracting(slot -> slot.getQuestion().getId()).containsExactly(q1);

        // Competition A's historical assignment is intact (still present, unmodified).
        assertThat(count("SELECT COUNT(*) FROM tie_break_questions WHERE tie_break_id=? AND question_id=?",
                soA.getId(), q1)).isEqualTo(1);

        // Competition B in the SAME schema reuses the SAME master question Q1.
        // No new questions are added: the bank stays at exactly 5 (Q1 published + Q2-Q5 ready).
        UUID competitionBId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused) VALUES (?,?, 'ACTIVE', now(), now(), false)",
                competitionBId, "SO-comp-B-" + UUID.randomUUID());
        UUID round4B = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status, created_at, updated_at, closed_at, results_verified_at) VALUES (?,?,4,'round-4',900, 'RESULTS_VERIFIED', now(), now(), now(), now())",
                round4B, competitionBId);
        UUID teamB1 = UUID.randomUUID();
        UUID teamB2 = UUID.randomUUID();
        for (UUID teamId : List.of(teamB1, teamB2)) {
            jdbcTemplate.update("INSERT INTO teams (id, team_login_id, team_name, registration_reference, password_hash, status, created_at, updated_at) VALUES (?,?,?,?,?, 'ACTIVE', now(), now())",
                    teamId, "team-b-" + teamId + "-" + UUID.randomUUID(), "Team B", "reg-b-" + teamId, "x");
            jdbcTemplate.update("INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at) VALUES (?,?,?, 'ELIGIBLE', now(), now())",
                    UUID.randomUUID(), round4B, teamId);
            jdbcTemplate.update("INSERT INTO round_scores (id, round_id, team_id, total_points, correct_answers, submitted_answers, updated_at) VALUES (?,?,?,1000,5,5,now())",
                    UUID.randomUUID(), round4B, teamId);
        }

        TieBreak soB = superOverService.createSuperOver(
                new SuperOverCreationRequest(competitionBId, List.of(teamB1, teamB2), 300), fA.admin);
        assertThat(soB.getStatus()).isEqualTo(TieBreakStatus.READY);
        assertThat(soB.getCompetition().getId()).isEqualTo(competitionBId);
        List<TieBreakQuestion> slotsB = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(soB.getId());
        assertThat(slotsB).extracting(slot -> slot.getQuestion().getId()).containsExactly(q1);

        // Same master question Q1 now appears in two different Super Overs (different tie_break_id).
        assertThat(soA.getId()).isNotEqualTo(soB.getId());
        assertThat(count("SELECT COUNT(*) FROM tie_break_questions WHERE question_id=?", q1)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM tie_break_questions WHERE tie_break_id=? AND question_id=?",
                soA.getId(), q1)).isEqualTo(1); // Competition A's historical assignment intact
        assertThat(count("SELECT COUNT(*) FROM tie_break_questions WHERE tie_break_id=? AND question_id=?",
                soB.getId(), q1)).isEqualTo(1); // Competition B's assignment present
    }

    @Test
    void duplicateQuestionAssignmentWithinOneSuperOverRejectedByDatabase() {
        Fixture f = fixture(2, 1200, 1200);
        publish(f, 2); // Q1 and Q2 published
        TieBreak so = create(f, f.teamIds, 300);
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(so.getId());
        assertThat(slots).hasSize(2);

        // Persisting the same question twice in the same Super Over violates
        // uq_tie_break_questions_tie_break_question (tie_break_id, question_id).
        TieBreakQuestion duplicate = BeanUtils.instantiateClass(TieBreakQuestion.class);
        duplicate.setTieBreak(so);
        duplicate.setQuestion(slots.get(0).getQuestion()); // same question as slot 0 (already assigned)
        duplicate.setQuestionNumber((short) 3); // unused number: only (tie_break_id, question_id) should conflict
        duplicate.setDurationSeconds(300);
        duplicate.setCreatedAt(Instant.now());

        assertThatThrownBy(() -> tieBreakQuestionRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // =====================================================================
    // Regression tests for pause-cause tracking (F-06)
    // =====================================================================

    @Test
    void independentPauseThenGlobalPauseThenGlobalResumePreservesIndependentPause() {
        // Tests: independent pause -> global pause -> global resume
        // After global resume, independently paused SO should remain PAUSED.
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 120);
        superOverService.startQuestion(tieBreak.getId(), f.admin);

        // Step 1: Independent pause
        superOverService.pauseSuperOver(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();
        TieBreak independentPaused = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(independentPaused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(independentPaused.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT);

        // Step 2: Global pause (should not affect already-independent-paused SO)
        Instant pausedAt = Instant.now();
        jdbcUpdateGlobalPaused(f.competitionId, true);
        superOverService.pauseForGlobalCompetition(f.competitionId, pausedAt);
        entityManager.flush();
        entityManager.clear();
        TieBreak globallyPaused = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(globallyPaused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(globallyPaused.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT); // preserved, not overwritten

        // Step 3: Global resume should preserve independently paused SO
        jdbcUpdateGlobalPaused(f.competitionId, false);
        Instant resumedAt = pausedAt.plusSeconds(8);
        superOverService.resumeForGlobalCompetition(f.competitionId, resumedAt);
        entityManager.flush();
        entityManager.clear();
        TieBreak afterGlobalResume = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(afterGlobalResume.getStatus()).isEqualTo(TieBreakStatus.PAUSED); // preserved, not resumed
        assertThat(afterGlobalResume.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT); // preserved
    }

    @Test
    void globalPauseThenAttemptedIndependentResumeIsRejected() {
        // Tests: global pause -> attempted independent resume -> rejected
        // Per requirement 4: Independent Resume must reject while competition.globalPaused is true.
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 120);
        superOverService.startQuestion(tieBreak.getId(), f.admin);

        // Step 1: Global pause
        jdbcUpdateGlobalPaused(f.competitionId, true);
        superOverService.pauseForGlobalCompetition(f.competitionId, Instant.now());
        entityManager.flush();
        entityManager.clear();

        // Step 2: Attempt independent resume should be rejected
        assertThatThrownBy(() -> superOverService.resumeSuperOver(tieBreak.getId(), f.admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("globally paused");

        // Step 3: SO should still be PAUSED with GLOBAL cause
        TieBreak stillPaused = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(stillPaused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(stillPaused.getPauseCause()).isEqualTo(PauseCause.GLOBAL);
    }

    @Test
    void globalPauseResumeWithoutIndependentPause() {
        // Tests: global pause/resume without independent pause
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 120);
        superOverService.startQuestion(tieBreak.getId(), f.admin);

        // Step 1: Global pause
        Instant pausedAt = Instant.now();
        jdbcUpdateGlobalPaused(f.competitionId, true);
        superOverService.pauseForGlobalCompetition(f.competitionId, pausedAt);
        entityManager.flush();
        entityManager.clear();
        TieBreak paused = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(paused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(paused.getPauseCause()).isEqualTo(PauseCause.GLOBAL);

        // Detach the paused snapshot so the resume below cannot mutate it in place.
        entityManager.clear();

        // Step 2: Global resume
        Instant resumedAt = pausedAt.plusSeconds(5);
        jdbcUpdateGlobalPaused(f.competitionId, false);
        superOverService.resumeForGlobalCompetition(f.competitionId, resumedAt);
        entityManager.flush();
        entityManager.clear();
        TieBreak resumed = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(resumed.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(resumed.getPauseCause()).isEqualTo(PauseCause.NONE);
        // Deadline should be shifted by the preserved remaining time
        long diffSeconds = Math.abs(Duration.between(paused.getDeadlineAt(), resumed.getDeadlineAt()).getSeconds());
        assertThat(diffSeconds).isGreaterThanOrEqualTo(4).isLessThanOrEqualTo(5);
    }

    @Test
    void independentPauseResumeWithoutGlobalPause() {
        // Tests: independent pause/resume without global pause
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 120);
        superOverService.startQuestion(tieBreak.getId(), f.admin);

        // Step 1: Independent pause
        TieBreak paused = superOverService.pauseSuperOver(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();
        assertThat(paused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(paused.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT);

        // Step 2: Independent resume (globalPaused is false)
        TieBreak resumed = superOverService.resumeSuperOver(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();
        assertThat(resumed.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(resumed.getPauseCause()).isEqualTo(PauseCause.NONE);
        assertThat(resumed.getRemainingSecondsAtPause()).isNull();
        assertThat(resumed.getPausedAt()).isNull();
    }

    @Test
    void timerPreservationAcrossOverlappingPauseCauses() {
        // Tests: timer preservation across overlapping pause causes
        // When a SO is independently paused and then globally paused,
        // the remaining timer should be preserved accurately.
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 300); // 5-minute timer
        superOverService.startQuestion(tieBreak.getId(), f.admin);

        // Step 1: Independent pause at ~2 minutes remaining
        superOverService.pauseSuperOver(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();
        TieBreak independentPaused = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(independentPaused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(independentPaused.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT);
        assertThat(independentPaused.getRemainingSecondsAtPause()).isPositive();

        // Step 2: Global pause while independently paused
        jdbcUpdateGlobalPaused(f.competitionId, true);
        superOverService.pauseForGlobalCompetition(f.competitionId, Instant.now());
        entityManager.flush();
        entityManager.clear();
        TieBreak overlappingPaused = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(overlappingPaused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(overlappingPaused.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT); // preserved

        // Step 3: Global resume should preserve independent pause
        jdbcUpdateGlobalPaused(f.competitionId, false);
        superOverService.resumeForGlobalCompetition(f.competitionId, Instant.now());
        entityManager.flush();
        entityManager.clear();
        TieBreak afterGlobalResume = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(afterGlobalResume.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(afterGlobalResume.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT); // still independent

        // Step 4: Independent resume after global is cleared
        TieBreak independentlyResumed = superOverService.resumeSuperOver(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();
        assertThat(independentlyResumed.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(independentlyResumed.getPauseCause()).isEqualTo(PauseCause.NONE);
    }

    // =====================================================================
    // F-06 Option 4: legacy NULL pause-cause recovery
    // =====================================================================

    @Test
    void legacyNullPauseCauseIsNeverResumedAutomatically() {
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 120);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        superOverService.pauseSuperOver(tieBreak.getId(), f.admin);

        // Simulate a pre-V26 row whose cause was never tracked. Flush/clear first so a
        // later flush cannot write the still-managed INDEPENDENT cause back over NULL.
        entityManager.flush();
        entityManager.clear();
        jdbcTemplate.update("UPDATE tie_breaks SET pause_cause=NULL WHERE id=?", tieBreak.getId());

        TieBreak legacy = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(legacy.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(legacy.getPauseCause()).isNull();
        assertThat(superOverService.getAdminView(tieBreak.getId()).pauseCause()).isNull();

        assertThatThrownBy(() -> superOverService.resumeSuperOver(tieBreak.getId(), f.admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("pause cause is unresolved");

        // The global resume path only touches rows whose cause is GLOBAL.
        superOverService.resumeForGlobalCompetition(f.competitionId, Instant.now());
        superOverService.settleExpiredSuperOverSlots();
        entityManager.flush();
        entityManager.clear();

        TieBreak stillPaused = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(stillPaused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(stillPaused.getPauseCause()).isNull();
    }

    @Test
    void legacyNullPauseCauseRecoveredAsIndependentIsAuditedAndResumesNormally() {
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 120);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        superOverService.pauseSuperOver(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();
        jdbcTemplate.update("UPDATE tie_breaks SET pause_cause=NULL WHERE id=?", tieBreak.getId());

        TieBreak recovered = superOverService.recoverLegacyPauseCause(
                tieBreak.getId(), f.admin, PauseCause.INDEPENDENT);
        entityManager.flush();
        entityManager.clear();

        assertThat(recovered.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(recovered.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT);
        assertThat(superOverService.getAdminView(tieBreak.getId()).pauseCause()).isEqualTo(PauseCause.INDEPENDENT);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND actor_admin_id=? AND entity_id=?",
                SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED, f.admin.getId(), tieBreak.getId()))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND actor_admin_id=? AND entity_id=?",
                SuperOverService.AUDIT_SUPER_OVER_RESUMED, f.admin.getId(), tieBreak.getId()))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT details->>'selected_pause_cause' FROM audit_logs WHERE action=? AND entity_id=?",
                String.class, SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED, tieBreak.getId()))
                .isEqualTo("INDEPENDENT");

        // Existing independent resume rules apply after recovery.
        TieBreak resumed = superOverService.resumeSuperOver(tieBreak.getId(), f.admin);

        assertThat(resumed.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(resumed.getPauseCause()).isEqualTo(PauseCause.NONE);
    }

    @Test
    void legacyNullPauseCauseRecoveredAsGlobalWhileCompetitionStillPausedStaysPaused() {
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 120);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        superOverService.pauseSuperOver(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();
        jdbcTemplate.update("UPDATE tie_breaks SET pause_cause=NULL WHERE id=?", tieBreak.getId());
        jdbcUpdateGlobalPaused(f.competitionId, true);

        TieBreak beforeRecovery = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        Instant pausedAt = beforeRecovery.getPausedAt();
        Instant originalDeadline = beforeRecovery.getDeadlineAt();

        TieBreak recovered = superOverService.recoverLegacyPauseCause(
                tieBreak.getId(), f.admin, PauseCause.GLOBAL);
        entityManager.flush();
        entityManager.clear();

        assertThat(recovered.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(recovered.getPauseCause()).isEqualTo(PauseCause.GLOBAL);
        assertThat(recovered.getPausedAt()).isEqualTo(pausedAt);
        assertThat(recovered.getDeadlineAt()).isEqualTo(originalDeadline);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND actor_admin_id=? AND entity_id=?",
                SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED, f.admin.getId(), tieBreak.getId()))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND actor_admin_id=? AND entity_id=?",
                SuperOverService.AUDIT_SUPER_OVER_RESUMED, f.admin.getId(), tieBreak.getId()))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT details->>'selected_pause_cause' FROM audit_logs WHERE action=? AND entity_id=?",
                String.class, SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED, tieBreak.getId()))
                .isEqualTo("GLOBAL");

        // Independent resume rejects a GLOBAL pause while the competition is still globally paused.
        assertThatThrownBy(() -> superOverService.resumeSuperOver(tieBreak.getId(), f.admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("globally paused");

        // The existing global resume path resumes the classified GLOBAL pause.
        jdbcUpdateGlobalPaused(f.competitionId, false);
        superOverService.resumeForGlobalCompetition(f.competitionId, Instant.now());
        entityManager.flush();
        entityManager.clear();

        TieBreak resumed = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(resumed.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(resumed.getPauseCause()).isEqualTo(PauseCause.NONE);
    }

    @Test
    void legacyNullPauseCauseRecoveredAsGlobalWhenCompetitionAlreadyResumedAutoResumesWithTimerAndAudit() {
        Fixture f = fixture(2, 900, 900);
        publish(f, 2);
        TieBreak tieBreak = create(f, f.teamIds, 120);
        superOverService.startQuestion(tieBreak.getId(), f.admin);
        superOverService.pauseSuperOver(tieBreak.getId(), f.admin);
        entityManager.flush();
        entityManager.clear();

        // Simulate a legacy pause whose clock froze 10 seconds ago with 90 seconds left,
        // while the competition has already been globally resumed (globalPaused = false).
        jdbcTemplate.update(
                "UPDATE tie_breaks SET pause_cause=NULL, paused_at=now() - interval '10 seconds', "
                        + "remaining_seconds_at_pause=100, deadline_at=now() + interval '90 seconds' WHERE id=?",
                tieBreak.getId());
        TieBreak beforeRecovery = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        Instant originalDeadline = beforeRecovery.getDeadlineAt();

        TieBreak recovered = superOverService.recoverLegacyPauseCause(
                tieBreak.getId(), f.admin, PauseCause.GLOBAL);
        Instant recoveredAt = recovered.getUpdatedAt();
        Instant newDeadline = recovered.getDeadlineAt();
        entityManager.flush();
        entityManager.clear();

        TieBreak resumed = tieBreakRepository.findById(tieBreak.getId()).orElseThrow();
        assertThat(resumed.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(resumed.getPauseCause()).isEqualTo(PauseCause.NONE);
        assertThat(resumed.getPausedAt()).isNull();
        assertThat(resumed.getRemainingSecondsAtPause()).isNull();
        assertThat(resumed.getDeadlineAt()).isEqualTo(newDeadline);
        assertThat(resumed.getDeadlineAt()).isAfter(originalDeadline);
        // The preserved ~100s remainder is restored relative to recovery time (within DB precision).
        assertThat(Math.abs(Duration.between(recoveredAt.plusSeconds(100), resumed.getDeadlineAt()).toMillis()))
                .isLessThanOrEqualTo(1_000L);
        assertThat(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId()))
                .isNotEmpty()
                .allSatisfy(slot -> assertThat(slot.getDeadlineAt()).isEqualTo(resumed.getDeadlineAt()));

        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND actor_admin_id=? AND entity_id=?",
                SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED, f.admin.getId(), tieBreak.getId()))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT details->>'selected_pause_cause' FROM audit_logs WHERE action=? AND entity_id=?",
                String.class, SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED, tieBreak.getId()))
                .isEqualTo("GLOBAL");
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND actor_admin_id=? AND entity_id=?",
                SuperOverService.AUDIT_SUPER_OVER_RESUMED, f.admin.getId(), tieBreak.getId()))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT details->>'new_deadline_at' FROM audit_logs WHERE action=? AND entity_id=?",
                String.class, SuperOverService.AUDIT_SUPER_OVER_RESUMED, tieBreak.getId()))
                .isEqualTo(resumed.getDeadlineAt().toString());
    }

    private int count(String sql, Object... args) {
        entityManager.flush();
        Number result = jdbcTemplate.queryForObject(sql, Number.class, args);
        return result == null ? 0 : result.intValue();
    }

    private void jdbcUpdateGlobalPaused(UUID competitionId, boolean globalPaused) {
        jdbcTemplate.update("UPDATE competitions SET global_paused=? WHERE id=?", globalPaused, competitionId);
    }

    /** Set round4 correct answers for each team. */
    private void setRound4CorrectAnswers(Fixture f, int... correctPerTeam) {
        for (int i = 0; i < f.teamIds.size(); i++) {
            jdbcTemplate.update("UPDATE round_scores SET correct_answers=?, submitted_answers=? WHERE round_id=? AND team_id=?",
                    correctPerTeam[i], correctPerTeam[i], f.round4Id, f.teamIds.get(i));
        }
    }

    /** Publish N selected Super Over questions (1 or 2). */
    private List<UUID> publish(Fixture f, int count) {
        return questionService.publishSuperOverQuestions(
                jdbcTemplate.queryForList(
                        "SELECT id FROM questions WHERE question_scope='SUPER_OVER' AND status='READY' ORDER BY created_at ASC, id ASC",
                        UUID.class).subList(0, count),
                f.admin).stream().map(Question::getId).toList();
    }

    /** Create a tie break with given participants and duration. */
    private TieBreak create(Fixture f, List<UUID> participants, int durationSeconds) {
        var request = new SuperOverCreationRequest(f.competitionId, participants, durationSeconds);
        return superOverService.createSuperOver(request, f.admin);
    }

    /** Expire the tie break by moving the shared deadline into the past before settlement. */
    private void expire(Fixture f, UUID tieBreakId) {
        jdbcTemplate.update("UPDATE tie_breaks SET deadline_at = now() - interval '1 second' WHERE id=?", tieBreakId);
        jdbcTemplate.update("UPDATE tie_break_questions SET deadline_at = now() - interval '1 second' WHERE tie_break_id=?", tieBreakId);
        entityManager.flush();
        entityManager.clear();
    }

    /** Insert a correct submission for the given team and slot. */
    private void insertCorrectSubmission(TieBreakQuestion slot, UUID teamId, Instant submittedAt) {
        insertSubmission(slot, teamId, submittedAt, true);
    }

    /** Insert an incorrect submission for the given team and slot. */
    private void insertIncorrectSubmission(TieBreakQuestion slot, UUID teamId, Instant submittedAt) {
        insertSubmission(slot, teamId, submittedAt, false);
    }

    private void insertSubmission(TieBreakQuestion slot, UUID teamId, Instant submittedAt, boolean correct) {
        UUID questionId = jdbcTemplate.queryForObject(
                "SELECT question_id FROM tie_break_questions WHERE id=?", UUID.class, slot.getId());
        UUID optionId = jdbcTemplate.queryForObject(
                "SELECT id FROM question_options WHERE question_id=? AND is_correct=? ORDER BY option_label LIMIT 1",
                UUID.class, questionId, correct);
        UUID competitionId = jdbcTemplate.queryForObject(
                "SELECT tb.competition_id FROM tie_break_questions tbq JOIN tie_breaks tb ON tb.id=tbq.tie_break_id WHERE tbq.id=?",
                UUID.class, slot.getId());
        java.sql.Timestamp ts = java.sql.Timestamp.from(submittedAt);
        jdbcTemplate.update(
                "INSERT INTO submissions (id, team_id, question_id, selected_option_id, tie_break_question_id, submitted_at, is_correct, points_awarded, created_at, competition_id) VALUES (?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), teamId, questionId, optionId, slot.getId(), ts, correct, correct ? 100 : 0, ts, competitionId);
    }

    /** Fixture factory: creates a test-owned isolated-schema fixture. */
    private Fixture fixture(int teams, int... correctPerTeam) {
        String tag = "SOC-" + UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused) VALUES (?,?, 'ACTIVE', now(), now(), false)",
                competitionId, tag);
        UUID adminId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at) VALUES (?,?,?,?, 'ACTIVE', now(), now())",
                adminId, "admin-" + UUID.randomUUID(), "not-a-real-hash", "Test Admin");
        AdminUser admin = adminUserRepository.findById(adminId).orElseThrow();

        UUID round4 = UUID.randomUUID();
        java.sql.Timestamp ts = java.sql.Timestamp.from(Instant.now());
        for (int n = 1; n <= 4; n++) {
            UUID roundId = n == 4 ? round4 : UUID.randomUUID();
            jdbcTemplate.update(
                    "INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status, created_at, updated_at, closed_at, results_verified_at) VALUES (?,?,?,?,900, 'RESULTS_VERIFIED', now(), now(), ?, ?)",
                    roundId, competitionId, n, "round-" + n, ts, ts);
        }
        List<UUID> teamIds = new ArrayList<>();
        for (int i = 0; i < teams; i++) {
            UUID teamId = UUID.randomUUID();
            teamIds.add(teamId);
            jdbcTemplate.update("INSERT INTO teams (id, team_login_id, team_name, registration_reference, password_hash, status, created_at, updated_at) VALUES (?,?,?,?,?, 'ACTIVE', now(), now())",
                    teamId, "team-" + i + "-" + UUID.randomUUID(), "Team " + i,
                    "reg-" + teamId + "-" + UUID.randomUUID(), "x");
            jdbcTemplate.update("INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at) VALUES (?,?,?, 'ELIGIBLE', now(), now())",
                    UUID.randomUUID(), round4, teamId);
            jdbcTemplate.update("INSERT INTO round_scores (id, round_id, team_id, total_points, correct_answers, submitted_answers, updated_at) VALUES (?,?,?,?,0,0,now())",
                    UUID.randomUUID(), round4, teamId, correctPerTeam.length > i ? correctPerTeam[i] : 0);
        }

        // Create the five prepared READY Super Over questions. Each test publishes
        // the one or two questions it needs, because publication requires exactly
        // five READY questions to still be present.
        List<UUID> preparedQuestionIds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Question q = questionService.createQuestion(new QuestionInput(
                    null, QuestionScope.SUPER_OVER, "so-" + i, ContentFormat.PLAIN_TEXT, null, null,
                    QuestionDifficulty.HARD, 0,
                    List.of(
                            new QuestionInput.QuestionOptionInput(OptionLabel.A, String.valueOf(i + 1), ContentFormat.PLAIN_TEXT, null, null, true),
                            new QuestionInput.QuestionOptionInput(OptionLabel.B, String.valueOf(i + 2), ContentFormat.PLAIN_TEXT, null, null, false),
                            new QuestionInput.QuestionOptionInput(OptionLabel.C, String.valueOf(i + 3), ContentFormat.PLAIN_TEXT, null, null, false),
                            new QuestionInput.QuestionOptionInput(OptionLabel.D, String.valueOf(i + 4), ContentFormat.PLAIN_TEXT, null, null, false)
                    )), admin);
            preparedQuestionIds.add(q.getId());
            questionService.markReady(q.getId(), admin);
        }

        return new Fixture(competitionId, round4, teamIds, admin, preparedQuestionIds);
    }

    /** Test marking a published Super Over question back to READY. */
    @Test
    void markPublishedBackToReady_movesPublishedToReady() {
        // Given: 5 READY questions, publish 2
        Fixture f = fixture(2);
        List<UUID> publishedIds = publish(f, 2);

        // When: mark one published question back to READY
        Question publishedQuestion = questionRepository.findById(publishedIds.get(0))
                .orElseThrow();
        assertThat(publishedQuestion.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);

        questionService.markPublishedBackToReady(publishedIds.get(0), f.admin);

        // Then: the question should now be READY
        Question updated = questionRepository.findById(publishedIds.get(0))
                .orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(QuestionStatus.READY);

        // And: the other published question remains PUBLISHED
        Question otherPublished = questionRepository.findById(publishedIds.get(1))
                .orElseThrow();
        assertThat(otherPublished.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);

        // And: we now have 4 READY + 1 PUBLISHED, allowing Super Over creation
        long readyCount = questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER, QuestionStatus.READY).size();
        long publishedCount = questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER, QuestionStatus.PUBLISHED).size();
        assertThat(readyCount).isEqualTo(4);
        assertThat(publishedCount).isEqualTo(1);
    }

    /** Test that Super Over creation works with exactly 2 PUBLISHED and 3 READY questions. */
    @Test
    void createSuperOver_withTwoPublishedAndThreeReady_succeeds() {
        // Given: 5 SUPER_OVER questions, 2 published and 3 ready
        Fixture f = fixture(2);
        List<UUID> publishedIds = publish(f, 2);

        // When: create Super Over with 2 published questions
        var request = new SuperOverCreationRequest(f.competitionId, f.teamIds.subList(0, 2), 120);
        TieBreak tieBreak = superOverService.createSuperOver(request, f.admin);

        // Then: creation should succeed
        assertThat(tieBreak).isNotNull();
        assertThat(tieBreak.getStatus()).isEqualTo(TieBreakStatus.READY);
    }

    /** Test marking all published questions back to READY when needed. */
    @Test
    void markPublishedBackToReady_allThreePublished_movesToReady() {
        // Given: 5 READY questions, publish 2 (max allowed by publish validation)
        Fixture f = fixture(2);
        List<UUID> publishedIds = publish(f, 2);

        // When: mark all published questions back to READY
        for (UUID id : publishedIds) {
            questionService.markPublishedBackToReady(id, f.admin);
        }

        // Then: all should be READY
        for (UUID id : publishedIds) {
            Question q = questionRepository.findById(id).orElseThrow();
            assertThat(q.getStatus()).isEqualTo(QuestionStatus.READY);
        }

        // And: all 5 are READY, 0 are PUBLISHED
        long readyCount = questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER, QuestionStatus.READY).size();
        long publishedCount = questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER, QuestionStatus.PUBLISHED).size();
        assertThat(readyCount).isEqualTo(5);
        assertThat(publishedCount).isEqualTo(0);
    }

    /** Regression: equal cumulative scores but different Round 4 correct-answer counts.
     * Only teams with the maximum Round 4 correct answers remain eligible;
     * others are listed as ineligible with a tiebreaker reason. */
    @Test
    void eligibilityPreview_equalScoresDifferentRound4CorrectAnswers_onlyMaxCorrectRemainEligible() {
        // Given: 3 teams tied at max cumulative score (1000 each) but different R4 correct answers
        Fixture f = fixture(3, 1000, 1000, 1000);
        setRound4CorrectAnswers(f, 6, 4, 4); // team 0 has 6 correct; teams 1 and 2 have 4 correct

        SuperOverEligibilityView view = superOverService.getSuperOverEligibility(f.competitionId, f.admin);

        // Max cumulative score is 1000 for all; max R4 correct among tied is 6
        assertThat(view.maxCumulativeScore()).isEqualTo(1000);
        assertThat(view.round4CorrectAnswers()).isEqualTo(6);

        // Only team 0 remains eligible (highest R4 correct answers)
        assertThat(view.eligibleTeams()).hasSize(1);
        assertThat(view.eligibleTeams().get(0).teamId()).isEqualTo(f.teamIds.get(0));
        assertThat(view.eligibleTeams().get(0).cumulativeScore()).isEqualTo(1000);
        assertThat(view.eligibleTeams().get(0).round4CorrectAnswers()).isEqualTo(6);

        // Teams 1 and 2 are ineligible: lost Round 4 tiebreaker
        assertThat(view.ineligibleTeams()).hasSize(2);
        assertThat(view.ineligibleTeams())
                .extracting(SuperOverIneligibleTeamView::teamId)
                .containsExactlyInAnyOrder(f.teamIds.get(1), f.teamIds.get(2));
        view.ineligibleTeams().forEach(t -> {
            assertThat(t.cumulativeScore()).isEqualTo(1000);
            assertThat(t.round4CorrectAnswers()).isEqualTo(4);
            assertThat(t.reason()).contains("Lost Round 4 tiebreaker");
        });

        // Creation with fewer than 2 eligible teams must be rejected
        assertThatThrownBy(() -> superOverService.createSuperOver(
                new SuperOverCreationRequest(f.competitionId, f.teamIds, 120), f.admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("resolved the maximum-score tie");
        assertThat(tieBreakRepository.findByCompetitionId(f.competitionId)).isEmpty();
    }
}