package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundQuestion;
import com.mathverse.round.RoundQuestionRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class QuestionImageService {

    public static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    public static final String CONTENT_TYPE_PNG = "image/png";
    public static final String CONTENT_TYPE_JPEG = "image/jpeg";
    public static final String PUBLIC_PATH_PREFIX = "/api/v1/question-images/";

    private final QuestionImageRepository questionImageRepository;
    private final QuestionRepository questionRepository;
    private final RoundQuestionRepository roundQuestionRepository;
    private final RoundParticipationRepository roundParticipationRepository;
    private final TeamRepository teamRepository;
    private final AuditLogService auditLogService;
    private final Clock clock;

    @Autowired
    public QuestionImageService(
            QuestionImageRepository questionImageRepository,
            QuestionRepository questionRepository,
            RoundQuestionRepository roundQuestionRepository,
            RoundParticipationRepository roundParticipationRepository,
            TeamRepository teamRepository,
            AuditLogService auditLogService
    ) {
        this(questionImageRepository, questionRepository, roundQuestionRepository, roundParticipationRepository,
                teamRepository, auditLogService, Clock.systemUTC());
    }

    public QuestionImageService(
            QuestionImageRepository questionImageRepository,
            AuditLogService auditLogService,
            Clock clock
    ) {
        this(questionImageRepository, null, null, null, null, auditLogService, clock);
    }

    public QuestionImageService(
            QuestionImageRepository questionImageRepository,
            QuestionRepository questionRepository,
            RoundQuestionRepository roundQuestionRepository,
            RoundParticipationRepository roundParticipationRepository,
            TeamRepository teamRepository,
            AuditLogService auditLogService,
            Clock clock
    ) {
        this.questionImageRepository = Objects.requireNonNull(questionImageRepository, "questionImageRepository must not be null");
        this.questionRepository = questionRepository;
        this.roundQuestionRepository = roundQuestionRepository;
        this.roundParticipationRepository = roundParticipationRepository;
        this.teamRepository = teamRepository;
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public QuestionImageUploadResponse upload(byte[] bytes, String declaredContentType, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (bytes == null || bytes.length == 0) {
            throw new InvalidRequestException("Image file must not be empty");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw new InvalidRequestException("Image must not exceed 5 MB");
        }

        String contentType = normalizeContentType(declaredContentType);
        if (!CONTENT_TYPE_PNG.equals(contentType) && !CONTENT_TYPE_JPEG.equals(contentType)) {
            throw new InvalidRequestException("Image must be a PNG or JPEG file");
        }
        String detectedContentType = detectContentType(bytes);
        if (detectedContentType == null || !detectedContentType.equals(contentType)) {
            throw new InvalidRequestException("Image content does not match a valid PNG or JPEG file");
        }
        if (!canDecodeRasterImage(bytes)) {
            throw new InvalidRequestException("Image file is not a readable PNG or JPEG image");
        }

        byte[] storedBytes = bytes.clone();
        QuestionImage image = new QuestionImage(contentType, storedBytes, storedBytes.length, actingAdmin, Instant.now(clock));
        QuestionImage saved = questionImageRepository.save(image);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "QUESTION_IMAGE_UPLOADED",
                "QUESTION_IMAGE",
                saved.getId(),
                Map.of("content_type", contentType, "size_bytes", storedBytes.length)
        );
        return new QuestionImageUploadResponse(PUBLIC_PATH_PREFIX + saved.getId());
    }

    @Transactional(readOnly = true)
    public Optional<QuestionImage> findImage(UUID imageId) {
        if (imageId == null) {
            return Optional.empty();
        }
        return questionImageRepository.findById(imageId);
    }

    @Transactional(readOnly = true)
    public QuestionImage getImageForActiveTeam(UUID imageId, UUID teamId) {
        if (imageId == null || teamId == null) {
            throw new ResourceNotFoundException("Question image not found");
        }
        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ForbiddenOperationException("Authorized active Team is required"));
        if (team.getStatus() != TeamStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Team is required");
        }

        QuestionImage image = questionImageRepository.findById(imageId)
                .orElseThrow(() -> new ResourceNotFoundException("Question image not found"));

        String expectedMediaUrl = PUBLIC_PATH_PREFIX + imageId;
        List<Question> referencingQuestions = questionRepository.findByMediaUrl(expectedMediaUrl);
        if (referencingQuestions.isEmpty()) {
            // Unreferenced image UUID: do not expose existence.
            throw new ResourceNotFoundException("Question image not found");
        }

        boolean authorized = referencingQuestions.stream()
                .filter(q -> q.getStatus() == QuestionStatus.PUBLISHED)
                .anyMatch(q -> isQuestionAccessibleToTeam(q.getId(), teamId));

        if (!authorized) {
            // Unpublished/unassigned/inaccessible/ineligible: safe denial.
            throw new ResourceNotFoundException("Question image not found");
        }
        return image;
    }

    private boolean isQuestionAccessibleToTeam(UUID questionId, UUID teamId) {
        List<RoundQuestion> assignments = roundQuestionRepository.findByQuestionId(questionId);
        for (RoundQuestion assignment : assignments) {
            Round round = assignment.getRound();
            if (round == null || round.getId() == null) {
                continue;
            }
            Competition competition = round.getCompetition();
            if (competition == null || competition.getId() == null) {
                continue;
            }
            if (isCompetitionClosed(competition)) {
                continue;
            }
            Optional<RoundParticipation> participation =
                    roundParticipationRepository.findByRoundIdAndTeamId(round.getId(), teamId);
            if (participation.isEmpty()) {
                continue;
            }
            RoundParticipation rp = participation.get();
            if (rp.getEligibilityStatus() != EligibilityStatus.ELIGIBLE) {
                continue;
            }
            if (rp.getRound() == null || !round.getId().equals(rp.getRound().getId())) {
                continue;
            }
            if (rp.getRound().getCompetition() == null
                    || !competition.getId().equals(rp.getRound().getCompetition().getId())) {
                continue;
            }
            return true;
        }
        return false;
    }

    private static boolean isCompetitionClosed(Competition competition) {
        return competition.getStatus() == CompetitionStatus.COMPLETED
                || competition.getStatus() == CompetitionStatus.ARCHIVED;
    }

    private static String normalizeContentType(String contentType) {
        if (contentType == null) {
            return "";
        }
        String base = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return base;
    }

    private static String detectContentType(byte[] bytes) {
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4E
                && bytes[3] == 0x47
                && bytes[4] == 0x0D
                && bytes[5] == 0x0A
                && bytes[6] == 0x1A
                && bytes[7] == 0x0A) {
            return CONTENT_TYPE_PNG;
        }
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return CONTENT_TYPE_JPEG;
        }
        return null;
    }

    private static boolean canDecodeRasterImage(byte[] bytes) {
        String detectedContentType = detectContentType(bytes);
        if (detectedContentType == null) return false;
        String format = CONTENT_TYPE_PNG.equals(detectedContentType) ? "png" : "jpeg";
        java.util.Iterator<javax.imageio.ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
        if (!readers.hasNext()) return false;
        javax.imageio.ImageReader reader = readers.next();
        try (javax.imageio.stream.ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) return false;
            reader.setInput(input, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width <= 0 || height <= 0) return false;
            // Reject decompression bombs before allocating pixels; ordinary graphs are far below this cap.
            if (width > 20_000 || height > 20_000 || (long) width * height > 50_000_000L) return false;
            BufferedImage image = reader.read(0);
            return image != null && image.getWidth() > 0 && image.getHeight() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            reader.dispose();
        }
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }
}
