package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionImage;
import com.mathverse.question.QuestionImageRepository;
import com.mathverse.question.QuestionImageService;
import com.mathverse.question.QuestionImageUploadResponse;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionStatus;
import com.mathverse.team.TeamStatus;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-PostgreSQL integration verification for the question-image flow.
 * Covers upload persistence, question media linkage, published/assigned access,
 * and DB-backed safe 404 denials. Runs only against {@code mathverse_test}.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class QuestionImageIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";

    @Autowired private QuestionImageService questionImageService;
    @Autowired private QuestionImageRepository questionImageRepository;
    @Autowired private QuestionService questionService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager entityManager;

    private AdminUser admin;
    private final String marker = "qimg-" + UUID.randomUUID();

    @BeforeEach
    void setUp() throws java.sql.SQLException {
        assertTestDatabaseOnly();
        admin = findOrCreateActiveAdmin();
    }

    @Test
    void completeFlow_upload_persist_link_publish_assign_andEligibleTeamRetrievesImage() throws Exception {
        UUID competitionId = insertCompetition(CompetitionStatus.ACTIVE, marker + "-competition");
        UUID roundId = insertRound(competitionId, 1, "READY");
        UUID teamId = insertTeam(marker + "-eligible", TeamStatus.ACTIVE);
        insertCompetitionTeam(competitionId, teamId);
        insertEligibleParticipation(roundId, teamId);

        byte[] png = createPngBytes();
        QuestionImageUploadResponse upload = questionImageService.upload(png, "image/png", admin);
        assertThat(upload.url()).startsWith(QuestionImageService.PUBLIC_PATH_PREFIX);

        UUID imageId = UUID.fromString(upload.url().substring(QuestionImageService.PUBLIC_PATH_PREFIX.length()));
        QuestionImage persisted = questionImageRepository.findById(imageId).orElseThrow();
        assertThat(persisted.getContentType()).isEqualTo("image/png");
        assertThat(persisted.getSizeBytes()).isEqualTo(png.length);
        assertThat(persisted.getData()).isEqualTo(png);

        // Create 9 valid MAIN questions; one references the uploaded image.
        createNineReadyMainQuestions(roundId, upload.url());
        List<Question> published = questionService.publishMainRoundQuestions(roundId, admin);
        assertThat(published).hasSize(9);
        assertThat(published).allMatch(q -> q.getStatus() == QuestionStatus.PUBLISHED);
        entityManager.flush();

        // The image-referencing question is assigned to the round and published.
        Integer linkedPublishedAssigned = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM questions q
                JOIN round_questions rq ON rq.question_id = q.id
                WHERE q.media_url = ? AND q.status = 'PUBLISHED' AND rq.round_id = ?
                """, Integer.class, upload.url(), roundId);
        assertThat(linkedPublishedAssigned).isOne();

        // Admin access path (controller uses findImage for admins) remains available.
        QuestionImage adminVisible = questionImageService.findImage(imageId).orElseThrow();
        assertThat(adminVisible.getContentType()).isEqualTo("image/png");
        assertThat(adminVisible.getData()).isEqualTo(png);

        // Eligible active team in the same competition can retrieve the image.
        QuestionImage teamVisible = questionImageService.getImageForActiveTeam(imageId, teamId);
        assertThat(teamVisible.getContentType()).isEqualTo("image/png");
        assertThat(teamVisible.getData()).isEqualTo(png);
    }

    @Test
    void getImageForActiveTeam_unreferencedImage_isSafelyMaskedAsNotFound() throws Exception {
        UUID teamId = insertTeam(marker + "-unref-team", TeamStatus.ACTIVE);
        byte[] png = createPngBytes();
        QuestionImageUploadResponse upload = questionImageService.upload(png, "image/png", admin);
        UUID imageId = imageIdFromUrl(upload.url());

        assertThatThrownBy(() -> questionImageService.getImageForActiveTeam(imageId, teamId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Question image not found");
    }

    @Test
    void getImageForActiveTeam_unpublishedQuestion_isSafelyMaskedAsNotFound() throws Exception {
        UUID competitionId = insertCompetition(CompetitionStatus.ACTIVE, marker + "-unpublished");
        UUID roundId = insertRound(competitionId, 1, "READY");
        UUID teamId = insertTeam(marker + "-unpublished-team", TeamStatus.ACTIVE);
        insertEligibleParticipation(roundId, teamId);

        byte[] png = createPngBytes();
        QuestionImageUploadResponse upload = questionImageService.upload(png, "image/png", admin);
        UUID imageId = imageIdFromUrl(upload.url());

        // Real service creates a DRAFT question and round_question assignment.
        Question created = questionService.createQuestion(mainInput(roundId, 100, QuestionDifficulty.EASY, upload.url(), marker + "-draft"), admin);
        entityManager.flush();
        assertThat(created.getStatus()).isEqualTo(QuestionStatus.DRAFT);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM round_questions WHERE round_id = ? AND question_id = ?",
                Integer.class, roundId, created.getId())).isOne();

        assertThatThrownBy(() -> questionImageService.getImageForActiveTeam(imageId, teamId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Question image not found");
    }

    @Test
    void getImageForActiveTeam_publishedButUnassignedQuestion_isSafelyMaskedAsNotFound() throws Exception {
        UUID competitionId = insertCompetition(CompetitionStatus.ACTIVE, marker + "-unassigned");
        UUID roundId = insertRound(competitionId, 1, "READY");
        UUID teamId = insertTeam(marker + "-unassigned-team", TeamStatus.ACTIVE);
        insertEligibleParticipation(roundId, teamId);

        byte[] png = createPngBytes();
        QuestionImageUploadResponse upload = questionImageService.upload(png, "image/png", admin);
        UUID imageId = imageIdFromUrl(upload.url());

        // Published question references the image but is not assigned via round_questions.
        UUID questionId = insertQuestionRow(null, QuestionStatus.PUBLISHED, upload.url(), "PUBLISHED unassigned " + marker);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM round_questions WHERE question_id = ?", Integer.class, questionId)).isZero();

        assertThatThrownBy(() -> questionImageService.getImageForActiveTeam(imageId, teamId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Question image not found");
    }

    @Test
    void getImageForActiveTeam_ineligibleTeam_isSafelyMaskedAsNotFound() throws Exception {
        UUID competitionId = insertCompetition(CompetitionStatus.ACTIVE, marker + "-ineligible");
        UUID roundId = insertRound(competitionId, 1, "READY");
        UUID eligibleTeamId = insertTeam(marker + "-eligible-setup", TeamStatus.ACTIVE);
        UUID ineligibleTeamId = insertTeam(marker + "-ineligible", TeamStatus.ACTIVE);
        insertEligibleParticipation(roundId, eligibleTeamId);
        // ineligible team has no ELIGIBLE participation row for this round

        UUID imageId = createPublishedAssignedImage(roundId, eligibleTeamId);

        assertThatThrownBy(() -> questionImageService.getImageForActiveTeam(imageId, ineligibleTeamId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Question image not found");

        // control: eligible team can still retrieve it
        assertThat(questionImageService.getImageForActiveTeam(imageId, eligibleTeamId).getData()).isNotEmpty();
    }

    @Test
    void getImageForActiveTeam_teamFromAnotherCompetition_isSafelyMaskedAsNotFound() throws Exception {
        UUID competitionA = insertCompetition(CompetitionStatus.ACTIVE, marker + "-comp-a");
        UUID roundA = insertRound(competitionA, 1, "READY");
        UUID teamA = insertTeam(marker + "-team-a", TeamStatus.ACTIVE);
        insertEligibleParticipation(roundA, teamA);

        UUID competitionB = insertCompetition(CompetitionStatus.ACTIVE, marker + "-comp-b");
        UUID roundB = insertRound(competitionB, 1, "READY");
        UUID teamB = insertTeam(marker + "-team-b", TeamStatus.ACTIVE);
        insertEligibleParticipation(roundB, teamB);

        UUID imageId = createPublishedAssignedImage(roundA, teamA);

        assertThatThrownBy(() -> questionImageService.getImageForActiveTeam(imageId, teamB))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Question image not found");
        // control: team from owning competition can retrieve it
        assertThat(questionImageService.getImageForActiveTeam(imageId, teamA).getData()).isNotEmpty();
    }

    @Test
    void getImageForActiveTeam_completedOrArchivedCompetition_isSafelyMaskedAsNotFound() throws Exception {
        assertClosedCompetitionDenies(CompetitionStatus.COMPLETED);
        assertClosedCompetitionDenies(CompetitionStatus.ARCHIVED);
    }

    private void assertClosedCompetitionDenies(CompetitionStatus status) throws Exception {
        UUID competitionId = insertCompetition(status, marker + "-" + status.name().toLowerCase());
        UUID roundId = insertRound(competitionId, 1, "READY");
        UUID teamId = insertTeam(marker + "-" + status.name().toLowerCase() + "-team", TeamStatus.ACTIVE);
        insertEligibleParticipation(roundId, teamId);

        byte[] png = createPngBytes();
        QuestionImageUploadResponse upload = questionImageService.upload(png, "image/png", admin);
        UUID imageId = imageIdFromUrl(upload.url());

        UUID questionId = insertQuestionRow(roundId, QuestionStatus.PUBLISHED, upload.url(), "closed " + status + " " + marker);
        insertRoundQuestion(roundId, questionId);

        assertThatThrownBy(() -> questionImageService.getImageForActiveTeam(imageId, teamId))
                .as("closed competition status %s must be denied", status)
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Question image not found");
    }

    // ---------------------------------------------------------------- helpers

    private UUID createPublishedAssignedImage(UUID roundId, UUID eligibleTeamId) throws Exception {
        // eligibleTeamId is unused except to make call sites explicit; access is checked by round participation.
        byte[] png = createPngBytes();
        QuestionImageUploadResponse upload = questionImageService.upload(png, "image/png", admin);
        UUID questionId = insertQuestionRow(roundId, QuestionStatus.PUBLISHED, upload.url(), "published assigned " + marker + " " + UUID.randomUUID());
        insertRoundQuestion(roundId, questionId);
        assertThat(eligibleTeamId).isNotNull();
        return imageIdFromUrl(upload.url());
    }

    private void createNineReadyMainQuestions(UUID roundId, String mediaUrlForFirst) {
        QuestionDifficulty[] difficulties = {
                QuestionDifficulty.EASY, QuestionDifficulty.EASY, QuestionDifficulty.EASY,
                QuestionDifficulty.MEDIUM, QuestionDifficulty.MEDIUM, QuestionDifficulty.MEDIUM,
                QuestionDifficulty.HARD, QuestionDifficulty.HARD, QuestionDifficulty.HARD
        };
        OptionLabel[] correctLabels = {OptionLabel.A, OptionLabel.B, OptionLabel.C, OptionLabel.D};
        for (int i = 0; i < 9; i++) {
            QuestionDifficulty difficulty = difficulties[i];
            int points = switch (difficulty) {
                case EASY -> 100;
                case MEDIUM -> 150;
                case HARD -> 200;
            };
            String mediaUrl = (i == 0) ? mediaUrlForFirst : null;
            QuestionInput input = mainInput(roundId, points, difficulty, mediaUrl, marker + " Q" + i);
            Question q = questionService.createQuestion(input, admin);
            questionService.markReady(q.getId(), admin);
        }
        entityManager.flush();
    }

    private QuestionInput mainInput(UUID roundId, int points, QuestionDifficulty difficulty, String mediaUrl, String text) {
        return new QuestionInput(
                roundId, QuestionScope.MAIN, text, ContentFormat.PLAIN_TEXT, mediaUrl, mediaUrl == null ? null : "Graph",
                difficulty, points, options(OptionLabel.A)
        );
    }

    private static List<QuestionInput.QuestionOptionInput> options(OptionLabel correctLabel) {
        return List.of(
                new QuestionInput.QuestionOptionInput(OptionLabel.A, "Option A", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.A),
                new QuestionInput.QuestionOptionInput(OptionLabel.B, "Option B", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.B),
                new QuestionInput.QuestionOptionInput(OptionLabel.C, "Option C", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.C),
                new QuestionInput.QuestionOptionInput(OptionLabel.D, "Option D", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.D)
        );
    }

    private UUID insertCompetition(CompetitionStatus status, String name) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, ?, now(), now(), false)
                """, id, name + "-" + UUID.randomUUID(), status.name());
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

    private UUID insertTeam(String loginPrefix, TeamStatus status) {
        UUID id = UUID.randomUUID();
        String uniqueLogin = loginPrefix + "-" + UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, ?, now(), now())
                """, id, uniqueLogin, loginPrefix + " Team", "$2a$10$integrationtestdummyhash", status.name());
        return id;
    }

    private void insertCompetitionTeam(UUID competitionId, UUID teamId) {
        jdbcTemplate.update("""
                INSERT INTO competition_teams (id, competition_id, team_id, created_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, now())
                ON CONFLICT (competition_id, team_id) DO NOTHING
                """, UUID.randomUUID(), competitionId, teamId);
    }

    private void insertEligibleParticipation(UUID roundId, UUID teamId) {
        jdbcTemplate.update("""
                INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, 'ELIGIBLE', now(), now())
                """, UUID.randomUUID(), roundId, teamId);
    }

    private UUID insertQuestionRow(UUID roundId, QuestionStatus status, String mediaUrl, String text) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO questions (id, round_id, question_scope, question_text, content_format,
                                       media_url, media_alt_text, difficulty, points, status, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, 'MAIN', ?, 'PLAIN_TEXT', ?, ?, 'EASY', 100, ?, now(), now())
                """, id, roundId, text, mediaUrl, mediaUrl == null ? null : "Graph", status.name());
        return id;
    }

    private void insertRoundQuestion(UUID roundId, UUID questionId) {
        jdbcTemplate.update("""
                INSERT INTO round_questions (id, round_id, question_id, created_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, now())
                ON CONFLICT (round_id, question_id) DO NOTHING
                """, UUID.randomUUID(), roundId, questionId);
    }

    private static UUID imageIdFromUrl(String url) {
        return UUID.fromString(url.substring(QuestionImageService.PUBLIC_PATH_PREFIX.length()));
    }

    private static byte[] createPngBytes() throws Exception {
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, 2, 2);
            graphics.setColor(Color.BLACK);
            graphics.drawLine(0, 0, 1, 1);
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) {
            throw new IllegalStateException("PNG writer unavailable");
        }
        return out.toByteArray();
    }

    private AdminUser findOrCreateActiveAdmin() {
        List<AdminUser> active = adminUserRepository.findByStatus(AdminUserStatus.ACTIVE);
        if (!active.isEmpty()) {
            return active.get(0);
        }
        UUID adminId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                """, adminId, marker + "-admin", "not-a-real-password-hash-for-integration-tests", "Question Image Admin");
        entityManager.clear();
        return adminUserRepository.findById(adminId).orElseThrow();
    }

    private void assertTestDatabaseOnly() throws java.sql.SQLException {
        try (var connection = jdbcTemplate.getDataSource().getConnection()) {
            String dataSourceUrl = connection.getMetaData().getURL();
            assertThat(dataSourceUrl)
                    .as("integration tests must run against mathverse_test only, never the dev database")
                    .isEqualTo(TEST_DATASOURCE_URL);
        }
    }
}
