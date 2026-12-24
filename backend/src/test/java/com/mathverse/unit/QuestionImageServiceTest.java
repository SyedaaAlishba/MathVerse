package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.question.QuestionImage;
import com.mathverse.question.QuestionImageRepository;
import com.mathverse.question.QuestionImageService;
import com.mathverse.question.QuestionImageUploadResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuestionImageServiceTest {

    @Mock
    private QuestionImageRepository questionImageRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private AdminUser activeAdmin;

    private QuestionImageService service;

    @BeforeEach
    void setUp() {
        service = new QuestionImageService(
                questionImageRepository,
                auditLogService,
                Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC)
        );
        org.mockito.Mockito.lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
    }

    @Test
    void upload_validPng_storesValidatedImageAndAuditsSafeMetadata() throws Exception {
        byte[] png = validPng();
        UUID imageId = UUID.randomUUID();
        QuestionImage saved = mock(QuestionImage.class);
        when(saved.getId()).thenReturn(imageId);
        when(questionImageRepository.save(any(QuestionImage.class))).thenReturn(saved);

        QuestionImageUploadResponse response = service.upload(png, "image/png", activeAdmin);

        assertThat(response.url()).isEqualTo("/api/v1/question-images/" + imageId);
        ArgumentCaptor<QuestionImage> captor = ArgumentCaptor.forClass(QuestionImage.class);
        verify(questionImageRepository).save(captor.capture());
        QuestionImage persisted = captor.getValue();
        assertThat(persisted.getContentType()).isEqualTo("image/png");
        assertThat(persisted.getData()).isEqualTo(png);
        assertThat(persisted.getSizeBytes()).isEqualTo(png.length);
        assertThat(persisted.getCreatedBy()).isSameAs(activeAdmin);
        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin), eq("QUESTION_IMAGE_UPLOADED"), eq("QUESTION_IMAGE"), eq(imageId), anyMap());
    }

    @Test
    void upload_validJpeg_storesImage() throws Exception {
        byte[] jpeg = validJpeg();
        QuestionImage saved = mock(QuestionImage.class);
        when(saved.getId()).thenReturn(UUID.randomUUID());
        when(questionImageRepository.save(any(QuestionImage.class))).thenReturn(saved);

        service.upload(jpeg, "image/jpeg", activeAdmin);

        ArgumentCaptor<QuestionImage> captor = ArgumentCaptor.forClass(QuestionImage.class);
        verify(questionImageRepository).save(captor.capture());
        assertThat(captor.getValue().getContentType()).isEqualTo("image/jpeg");
    }

    @Test
    void upload_rejectsEmptyOversizedWrongTypeMagicMalformedAndMismatchedImages() throws Exception {
        assertInvalid(null, "image/png");
        assertInvalid(new byte[0], "image/png");
        assertInvalid(new byte[QuestionImageService.MAX_IMAGE_BYTES + 1], "image/png");
        assertInvalid(validPng(), "image/jpeg");
        assertInvalid(validPng(), "image/svg+xml");
        assertInvalid(validPng(), "image/gif");
        assertInvalid(validPng(), null);
        assertInvalid(new byte[]{1, 2, 3, 4}, "image/png");
        assertInvalid("<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(), "image/svg+xml");
        byte[] truncatedPng = java.util.Arrays.copyOf(validPng(), 32);
        assertInvalid(truncatedPng, "image/png");
        verify(questionImageRepository, never()).save(any());
    }

    @Test
    void upload_rejectsInactiveAdmin() throws Exception {
        when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        assertThatThrownBy(() -> service.upload(validPng(), "image/png", activeAdmin))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(questionImageRepository, never()).save(any());
    }

    @Test
    void findImage_returnsOnlyRequestedStoredImage() {
        UUID imageId = UUID.randomUUID();
        QuestionImage image = mock(QuestionImage.class);
        when(questionImageRepository.findById(imageId)).thenReturn(Optional.of(image));

        assertThat(service.findImage(imageId)).contains(image);
        assertThat(service.findImage(null)).isEmpty();
    }

    @Test
    void getImageForActiveTeam_returnsImage_whenPublishedAssignedEligibleAndCompetitionOpen() {
        UUID imageId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        com.mathverse.team.TeamRepository teamRepository = mock(com.mathverse.team.TeamRepository.class);
        com.mathverse.question.QuestionRepository questionRepository = mock(com.mathverse.question.QuestionRepository.class);
        com.mathverse.round.RoundQuestionRepository roundQuestionRepository = mock(com.mathverse.round.RoundQuestionRepository.class);
        com.mathverse.round.RoundParticipationRepository roundParticipationRepository = mock(com.mathverse.round.RoundParticipationRepository.class);
        QuestionImageService svc = new QuestionImageService(questionImageRepository, questionRepository, roundQuestionRepository, roundParticipationRepository, teamRepository, auditLogService, Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC));

        com.mathverse.team.Team team = mock(com.mathverse.team.Team.class);
        when(team.getStatus()).thenReturn(com.mathverse.team.TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));

        QuestionImage image = mock(QuestionImage.class);
        when(questionImageRepository.findById(imageId)).thenReturn(Optional.of(image));

        com.mathverse.question.Question question = mock(com.mathverse.question.Question.class);
        when(question.getId()).thenReturn(questionId);
        when(question.getStatus()).thenReturn(com.mathverse.question.QuestionStatus.PUBLISHED);
        when(questionRepository.findByMediaUrl("/api/v1/question-images/" + imageId)).thenReturn(java.util.List.of(question));

        com.mathverse.round.RoundQuestion rq = mock(com.mathverse.round.RoundQuestion.class);
        com.mathverse.round.Round round = mock(com.mathverse.round.Round.class);
        com.mathverse.competition.Competition competition = mock(com.mathverse.competition.Competition.class);
        when(rq.getRound()).thenReturn(round);
        when(round.getId()).thenReturn(roundId);
        when(round.getCompetition()).thenReturn(competition);
        when(competition.getId()).thenReturn(competitionId);
        when(competition.getStatus()).thenReturn(com.mathverse.competition.CompetitionStatus.ACTIVE);
        when(roundQuestionRepository.findByQuestionId(questionId)).thenReturn(java.util.List.of(rq));

        com.mathverse.round.RoundParticipation participation = mock(com.mathverse.round.RoundParticipation.class);
        when(participation.getEligibilityStatus()).thenReturn(com.mathverse.round.EligibilityStatus.ELIGIBLE);
        when(participation.getRound()).thenReturn(round);
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(Optional.of(participation));

        assertThat(svc.getImageForActiveTeam(imageId, teamId)).isSameAs(image);
    }

    @Test
    void getImageForActiveTeam_deniesUnreferencedUnpublishedUnassignedIneligibleAndInaccessible() {
        UUID imageId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        com.mathverse.team.TeamRepository teamRepository = mock(com.mathverse.team.TeamRepository.class);
        com.mathverse.question.QuestionRepository questionRepository = mock(com.mathverse.question.QuestionRepository.class);
        com.mathverse.round.RoundQuestionRepository roundQuestionRepository = mock(com.mathverse.round.RoundQuestionRepository.class);
        com.mathverse.round.RoundParticipationRepository roundParticipationRepository = mock(com.mathverse.round.RoundParticipationRepository.class);
        QuestionImageService svc = new QuestionImageService(questionImageRepository, questionRepository, roundQuestionRepository, roundParticipationRepository, teamRepository, auditLogService, Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC));

        com.mathverse.team.Team team = mock(com.mathverse.team.Team.class);
        when(team.getStatus()).thenReturn(com.mathverse.team.TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        QuestionImage image = mock(QuestionImage.class);
        when(questionImageRepository.findById(imageId)).thenReturn(Optional.of(image));
        String url = "/api/v1/question-images/" + imageId;

        // unreferenced
        when(questionRepository.findByMediaUrl(url)).thenReturn(java.util.List.of());
        assertThatThrownBy(() -> svc.getImageForActiveTeam(imageId, teamId)).isInstanceOf(com.mathverse.common.ResourceNotFoundException.class);

        // unpublished
        com.mathverse.question.Question draft = mock(com.mathverse.question.Question.class);
        when(draft.getStatus()).thenReturn(com.mathverse.question.QuestionStatus.DRAFT);
        when(questionRepository.findByMediaUrl(url)).thenReturn(java.util.List.of(draft));
        assertThatThrownBy(() -> svc.getImageForActiveTeam(imageId, teamId)).isInstanceOf(com.mathverse.common.ResourceNotFoundException.class);

        // unassigned (published but no round_questions)
        com.mathverse.question.Question published = mock(com.mathverse.question.Question.class);
        when(published.getId()).thenReturn(questionId);
        when(published.getStatus()).thenReturn(com.mathverse.question.QuestionStatus.PUBLISHED);
        when(questionRepository.findByMediaUrl(url)).thenReturn(java.util.List.of(published));
        when(roundQuestionRepository.findByQuestionId(questionId)).thenReturn(java.util.List.of());
        assertThatThrownBy(() -> svc.getImageForActiveTeam(imageId, teamId)).isInstanceOf(com.mathverse.common.ResourceNotFoundException.class);

        // ineligible (no ELIGIBLE participation)
        com.mathverse.round.RoundQuestion rq = mock(com.mathverse.round.RoundQuestion.class);
        com.mathverse.round.Round round = mock(com.mathverse.round.Round.class);
        com.mathverse.competition.Competition competition = mock(com.mathverse.competition.Competition.class);
        when(rq.getRound()).thenReturn(round);
        when(round.getId()).thenReturn(roundId);
        when(round.getCompetition()).thenReturn(competition);
        when(competition.getId()).thenReturn(competitionId);
        when(competition.getStatus()).thenReturn(com.mathverse.competition.CompetitionStatus.ACTIVE);
        when(roundQuestionRepository.findByQuestionId(questionId)).thenReturn(java.util.List.of(rq));
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> svc.getImageForActiveTeam(imageId, teamId)).isInstanceOf(com.mathverse.common.ResourceNotFoundException.class);

        // inaccessible/closed competition
        when(competition.getStatus()).thenReturn(com.mathverse.competition.CompetitionStatus.COMPLETED);
        assertThatThrownBy(() -> svc.getImageForActiveTeam(imageId, teamId)).isInstanceOf(com.mathverse.common.ResourceNotFoundException.class);
    }

    private void assertInvalid(byte[] bytes, String contentType) {
        assertThatThrownBy(() -> service.upload(bytes, contentType, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
    }

    private static byte[] validPng() throws Exception {
        return validImage("png");
    }

    private static byte[] validJpeg() throws Exception {
        return validImage("jpeg");
    }

    private static byte[] validImage(String format) throws Exception {
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
                image.setRGB(x, y, 0x336699);
            }
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, format, output)) throw new IllegalStateException("No ImageIO writer for " + format);
        return output.toByteArray();
    }
}
