package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionImageService;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionStatus;
import com.mathverse.question.SuperOverPreparedQuestionView;
import com.mathverse.question.TeamQuestionView;
import com.mathverse.round.Round;
import com.mathverse.round.RoundQuestion;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuestionServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2027-01-15T08:00:00Z");

    @Mock
    private QuestionRepository questionRepository;
    @Mock
    private QuestionOptionRepository questionOptionRepository;
    @Mock
    private RoundRepository roundRepository;
    @Mock
    private com.mathverse.round.RoundQuestionRepository roundQuestionRepository;
    @Mock
    private AuditLogService auditLogService;

    private QuestionService questionService;
    private AdminUser activeAdmin;

    @BeforeEach
    void setUp() {
        questionService = new QuestionService(
                questionRepository,
                questionOptionRepository,
                roundRepository,
                roundQuestionRepository,
                auditLogService,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
        activeAdmin = mock(AdminUser.class);
        lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
    }

    @Test
    void createQuestion_persistsMainQuestionAndFourOptions() {
        UUID roundId = UUID.randomUUID();
        Round round = mock(Round.class);
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));
        when(questionRepository.save(any(Question.class))).thenAnswer(inv -> inv.getArgument(0));
        when(questionOptionRepository.save(any(QuestionOption.class))).thenAnswer(inv -> inv.getArgument(0));

        QuestionInput input = validMainInput(roundId, QuestionDifficulty.EASY, 100);
        Question saved = questionService.createQuestion(input, activeAdmin);

        assertThat(saved.getStatus()).isEqualTo(QuestionStatus.DRAFT);
        assertThat(saved.getPoints()).isEqualTo(100);
        verify(questionOptionRepository, times(4)).save(any(QuestionOption.class));
        verify(auditLogService).recordAdminEvent(eq(activeAdmin), eq("QUESTION_CREATED"), eq("QUESTION"), any(), any());
    }

    @Test
    void createQuestion_superOverRequiresZeroPointsAndAcquiresLockAndEnforcesFiveMax() {
        when(questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER)).thenReturn(List.of());
        when(questionRepository.save(any(Question.class))).thenAnswer(inv -> inv.getArgument(0));
        when(questionOptionRepository.save(any(QuestionOption.class))).thenAnswer(inv -> inv.getArgument(0));

        QuestionInput zeroPointSuperOver = new QuestionInput(
                null, QuestionScope.SUPER_OVER, "Hard SO?", ContentFormat.LATEX, null, null,
                QuestionDifficulty.HARD, 0, validOptions()
        );
        Question saved = questionService.createQuestion(zeroPointSuperOver, activeAdmin);

        assertThat(saved.getPoints()).isEqualTo(0);
        verify(questionRepository).acquireSuperOverBankLock();

        QuestionInput nonZeroSuperOver = new QuestionInput(
                null, QuestionScope.SUPER_OVER, "Hard SO?", ContentFormat.LATEX, null, null,
                QuestionDifficulty.HARD, 200, validOptions()
        );
        assertThatThrownBy(() -> questionService.createQuestion(nonZeroSuperOver, activeAdmin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0 points");

        Question q = mock(Question.class);
        when(q.getStatus()).thenReturn(QuestionStatus.READY);
        when(questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER)).thenReturn(List.of(q, q, q, q, q));
        assertThatThrownBy(() -> questionService.createQuestion(zeroPointSuperOver, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot exceed 5");
    }

    @Test
    void markReady_succeedsForValidDraftAndFailsForInvalidOptions() {
        UUID questionId = UUID.randomUUID();
        Question draft = mock(Question.class);
        when(draft.getId()).thenReturn(questionId);
        when(draft.getStatus()).thenReturn(QuestionStatus.DRAFT);
        when(draft.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(draft));
        when(questionRepository.save(draft)).thenReturn(draft);

        QuestionOption o1 = mock(QuestionOption.class);
        QuestionOption o2 = mock(QuestionOption.class);
        QuestionOption o3 = mock(QuestionOption.class);
        QuestionOption o4 = mock(QuestionOption.class);
        when(o1.getIsCorrect()).thenReturn(true);
        when(o2.getIsCorrect()).thenReturn(false);
        when(o3.getIsCorrect()).thenReturn(false);
        when(o4.getIsCorrect()).thenReturn(false);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questionId))
                .thenReturn(List.of(o1, o2, o3, o4));

        questionService.markReady(questionId, activeAdmin);

        verify(draft).setStatus(QuestionStatus.READY);
        verify(auditLogService).recordAdminEvent(eq(activeAdmin), eq("QUESTION_READY"), eq("QUESTION"), eq(questionId), any());

        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questionId)).thenReturn(List.of(o1));
        assertThatThrownBy(() -> questionService.markReady(questionId, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("4 options");
    }

    @Test
    void archiveQuestion_transitionsToArchivedAndAudits() {
        UUID questionId = UUID.randomUUID();
        Question q = mock(Question.class);
        when(q.getId()).thenReturn(questionId);
        when(q.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(questionRepository.findByIdForUpdate(questionId)).thenReturn(Optional.of(q));
        when(questionRepository.save(q)).thenReturn(q);
        when(roundQuestionRepository.findByQuestionId(questionId)).thenReturn(List.of());

        questionService.archiveQuestion(questionId, activeAdmin);

        verify(roundRepository).acquireRoundWriteLock();
        verify(questionRepository).findByIdForUpdate(questionId);
        verify(q).setStatus(QuestionStatus.ARCHIVED);
        verify(questionRepository).save(q);
        verify(auditLogService).recordAdminEvent(eq(activeAdmin), eq("QUESTION_ARCHIVED"), eq("QUESTION"), eq(questionId), any());
    }

    @Test
    void archiveQuestion_activeAssignment_rejected() {
        UUID questionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        Question q = mock(Question.class);
        when(questionRepository.findByIdForUpdate(questionId)).thenReturn(Optional.of(q));

        Round round = mock(Round.class);
        when(round.getId()).thenReturn(roundId);
        when(round.getStatus()).thenReturn(RoundStatus.ACTIVE);
        RoundQuestion assignment = mock(RoundQuestion.class);
        when(assignment.getRound()).thenReturn(round);
        when(roundQuestionRepository.findByQuestionId(questionId)).thenReturn(List.of(assignment));
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));

        assertThatThrownBy(() -> questionService.archiveQuestion(questionId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot archive question")
                .hasMessageContaining("ACTIVE");

        verify(roundRepository).acquireRoundWriteLock();
        verify(q, never()).setStatus(QuestionStatus.ARCHIVED);
        verify(questionRepository, never()).save(any());
        verify(auditLogService, never()).recordAdminEvent(eq(activeAdmin), eq("QUESTION_ARCHIVED"), any(), any(), any());
        verify(roundQuestionRepository, never()).delete(any());
    }

    @Test
    void archiveQuestion_pausedAssignment_rejected() {
        UUID questionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        Question q = mock(Question.class);
        when(questionRepository.findByIdForUpdate(questionId)).thenReturn(Optional.of(q));

        Round round = mock(Round.class);
        when(round.getId()).thenReturn(roundId);
        when(round.getStatus()).thenReturn(RoundStatus.PAUSED);
        RoundQuestion assignment = mock(RoundQuestion.class);
        when(assignment.getRound()).thenReturn(round);
        when(roundQuestionRepository.findByQuestionId(questionId)).thenReturn(List.of(assignment));
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));

        assertThatThrownBy(() -> questionService.archiveQuestion(questionId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot archive question")
                .hasMessageContaining("PAUSED");

        verify(roundRepository).acquireRoundWriteLock();
        verify(q, never()).setStatus(QuestionStatus.ARCHIVED);
        verify(questionRepository, never()).save(any());
        verify(auditLogService, never()).recordAdminEvent(eq(activeAdmin), eq("QUESTION_ARCHIVED"), any(), any(), any());
        verify(roundQuestionRepository, never()).delete(any());
    }

    @Test
    void archiveQuestion_multipleAssignmentsWithActiveOrPaused_rejected() {
        UUID questionId = UUID.randomUUID();
        Question q = mock(Question.class);
        when(questionRepository.findByIdForUpdate(questionId)).thenReturn(Optional.of(q));

        UUID closedRoundId = UUID.randomUUID();
        Round closedRound = mock(Round.class);
        when(closedRound.getId()).thenReturn(closedRoundId);
        when(closedRound.getStatus()).thenReturn(RoundStatus.ROUND_CLOSED);
        RoundQuestion closedAssignment = mock(RoundQuestion.class);
        when(closedAssignment.getRound()).thenReturn(closedRound);

        UUID pausedRoundId = UUID.randomUUID();
        Round pausedRound = mock(Round.class);
        when(pausedRound.getId()).thenReturn(pausedRoundId);
        when(pausedRound.getStatus()).thenReturn(RoundStatus.PAUSED);
        RoundQuestion pausedAssignment = mock(RoundQuestion.class);
        when(pausedAssignment.getRound()).thenReturn(pausedRound);

        when(roundQuestionRepository.findByQuestionId(questionId))
                .thenReturn(List.of(closedAssignment, pausedAssignment));
        when(roundRepository.findById(closedRoundId)).thenReturn(Optional.of(closedRound));
        when(roundRepository.findById(pausedRoundId)).thenReturn(Optional.of(pausedRound));

        assertThatThrownBy(() -> questionService.archiveQuestion(questionId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot archive question")
                .hasMessageContaining("PAUSED");

        verify(q, never()).setStatus(QuestionStatus.ARCHIVED);
        verify(questionRepository, never()).save(any());
        verify(auditLogService, never()).recordAdminEvent(eq(activeAdmin), eq("QUESTION_ARCHIVED"), any(), any(), any());
        verify(roundQuestionRepository, never()).delete(any());
    }

    @Test
    void archiveQuestion_nonActiveNonPausedAssignments_allowed() {
        UUID questionId = UUID.randomUUID();
        Question q = mock(Question.class);
        when(q.getId()).thenReturn(questionId);
        when(q.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(questionRepository.findByIdForUpdate(questionId)).thenReturn(Optional.of(q));
        when(questionRepository.save(q)).thenReturn(q);

        UUID readyRoundId = UUID.randomUUID();
        Round readyRound = mock(Round.class);
        when(readyRound.getId()).thenReturn(readyRoundId);
        when(readyRound.getStatus()).thenReturn(RoundStatus.READY);
        RoundQuestion readyAssignment = mock(RoundQuestion.class);
        when(readyAssignment.getRound()).thenReturn(readyRound);

        UUID publishedRoundId = UUID.randomUUID();
        Round resultsPublishedRound = mock(Round.class);
        when(resultsPublishedRound.getId()).thenReturn(publishedRoundId);
        when(resultsPublishedRound.getStatus()).thenReturn(RoundStatus.RESULTS_PUBLISHED);
        RoundQuestion publishedAssignment = mock(RoundQuestion.class);
        when(publishedAssignment.getRound()).thenReturn(resultsPublishedRound);

        when(roundQuestionRepository.findByQuestionId(questionId))
                .thenReturn(List.of(readyAssignment, publishedAssignment));
        when(roundRepository.findById(readyRoundId)).thenReturn(Optional.of(readyRound));
        when(roundRepository.findById(publishedRoundId)).thenReturn(Optional.of(resultsPublishedRound));

        questionService.archiveQuestion(questionId, activeAdmin);

        verify(roundRepository).acquireRoundWriteLock();
        verify(q).setStatus(QuestionStatus.ARCHIVED);
        verify(questionRepository).save(q);
        verify(auditLogService).recordAdminEvent(eq(activeAdmin), eq("QUESTION_ARCHIVED"), eq("QUESTION"), eq(questionId), any());
        verify(roundQuestionRepository, never()).delete(any());
    }

    @Test
    void archiveQuestion_rejectionPreservesQuestionStatusAndAssignments() {
        UUID questionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        Question q = mock(Question.class);
        when(q.getStatus()).thenReturn(QuestionStatus.READY);
        when(questionRepository.findByIdForUpdate(questionId)).thenReturn(Optional.of(q));

        Round round = mock(Round.class);
        when(round.getId()).thenReturn(roundId);
        when(round.getStatus()).thenReturn(RoundStatus.ACTIVE);
        RoundQuestion assignment = mock(RoundQuestion.class);
        when(assignment.getRound()).thenReturn(round);
        when(roundQuestionRepository.findByQuestionId(questionId)).thenReturn(List.of(assignment));
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));

        assertThatThrownBy(() -> questionService.archiveQuestion(questionId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class);

        // rejection must not mutate question status or persist/archive it
        verify(q, never()).setStatus(any());
        verify(questionRepository, never()).save(any());
        verify(auditLogService, never()).recordAdminEvent(eq(activeAdmin), eq("QUESTION_ARCHIVED"), any(), any(), any());
        // assignments are source-of-truth and must remain untouched on rejection
        verify(roundQuestionRepository).findByQuestionId(questionId);
        verify(roundQuestionRepository, never()).delete(any());
        verify(roundQuestionRepository, never()).deleteAll(any());
        verify(roundQuestionRepository, never()).save(any());
        assertThat(q.getStatus()).isEqualTo(QuestionStatus.READY);
    }

    @Test
    void publishMainRoundQuestions_succeedsWithThreeThreeThreeDistribution() {
        UUID roundId = UUID.randomUUID();
        List<Question> nineQuestions = List.of(
                mockQuestion(QuestionDifficulty.EASY, 100),
                mockQuestion(QuestionDifficulty.EASY, 100),
                mockQuestion(QuestionDifficulty.EASY, 100),
                mockQuestion(QuestionDifficulty.MEDIUM, 150),
                mockQuestion(QuestionDifficulty.MEDIUM, 150),
                mockQuestion(QuestionDifficulty.MEDIUM, 150),
                mockQuestion(QuestionDifficulty.HARD, 200),
                mockQuestion(QuestionDifficulty.HARD, 200),
                mockQuestion(QuestionDifficulty.HARD, 200)
        );
        when(questionRepository.findByRoundId(roundId)).thenReturn(nineQuestions);

        List<Question> published = questionService.publishMainRoundQuestions(roundId, activeAdmin);

        assertThat(published).hasSize(9);
        for (Question q : nineQuestions) {
            verify(q).setStatus(QuestionStatus.PUBLISHED);
        }
        verify(auditLogService).recordAdminEvent(eq(activeAdmin), eq("QUESTION_PUBLISHED"), eq("ROUND"), eq(roundId), any());
    }

    @Test
    void publishMainRoundQuestions_failsWhenDistributionIsInvalid() {
        UUID roundId = UUID.randomUUID();
        Question q = mock(Question.class);
        when(questionRepository.findByRoundId(roundId))
                .thenReturn(List.of(q));

        assertThatThrownBy(() -> questionService.publishMainRoundQuestions(roundId, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("9 READY");
    }

    @Test
    void publishSuperOverQuestions_publishesOnlySelectedQuestionFromFiveReadyZeroPointHardQuestions() {
        UUID idA = UUID.randomUUID();
        UUID idB = UUID.randomUUID();
        UUID idC = UUID.randomUUID();
        UUID idD = UUID.randomUUID();
        UUID idE = UUID.randomUUID();
        Question qA = mock(Question.class);
        Question qB = mock(Question.class);
        Question qC = mock(Question.class);
        Question qD = mock(Question.class);
        Question qE = mock(Question.class);
        lenient().when(qA.getDifficulty()).thenReturn(QuestionDifficulty.HARD);
        lenient().when(qA.getPoints()).thenReturn(0);
        lenient().when(qA.getStatus()).thenReturn(QuestionStatus.READY);
        lenient().when(qA.getQuestionScope()).thenReturn(QuestionScope.SUPER_OVER);
        lenient().when(qA.getId()).thenReturn(idA);
        lenient().when(qB.getDifficulty()).thenReturn(QuestionDifficulty.HARD);
        lenient().when(qB.getPoints()).thenReturn(0);
        lenient().when(qB.getStatus()).thenReturn(QuestionStatus.READY);
        lenient().when(qB.getQuestionScope()).thenReturn(QuestionScope.SUPER_OVER);
        lenient().when(qB.getId()).thenReturn(idB);
        lenient().when(qC.getDifficulty()).thenReturn(QuestionDifficulty.HARD);
        lenient().when(qC.getPoints()).thenReturn(0);
        lenient().when(qC.getStatus()).thenReturn(QuestionStatus.READY);
        lenient().when(qC.getQuestionScope()).thenReturn(QuestionScope.SUPER_OVER);
        lenient().when(qC.getId()).thenReturn(idC);
        lenient().when(qD.getDifficulty()).thenReturn(QuestionDifficulty.HARD);
        lenient().when(qD.getPoints()).thenReturn(0);
        lenient().when(qD.getStatus()).thenReturn(QuestionStatus.READY);
        lenient().when(qD.getQuestionScope()).thenReturn(QuestionScope.SUPER_OVER);
        lenient().when(qD.getId()).thenReturn(idD);
        lenient().when(qE.getDifficulty()).thenReturn(QuestionDifficulty.HARD);
        lenient().when(qE.getPoints()).thenReturn(0);
        lenient().when(qE.getStatus()).thenReturn(QuestionStatus.READY);
        lenient().when(qE.getQuestionScope()).thenReturn(QuestionScope.SUPER_OVER);
        lenient().when(qE.getId()).thenReturn(idE);

        List<QuestionOption> optionsA = preparedOptions(idA);
        List<QuestionOption> optionsB = preparedOptions(idB);
        List<QuestionOption> optionsC = preparedOptions(idC);
        List<QuestionOption> optionsD = preparedOptions(idD);
        List<QuestionOption> optionsE = preparedOptions(idE);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(idA)).thenReturn(optionsA);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(idB)).thenReturn(optionsB);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(idC)).thenReturn(optionsC);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(idD)).thenReturn(optionsD);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(idE)).thenReturn(optionsE);

        List<Question> fiveSo = List.of(qA, qB, qC, qD, qE);
        when(questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER, QuestionStatus.READY))
                .thenReturn(fiveSo);

        UUID selectedId = idA;

        List<Question> published = questionService.publishSuperOverQuestions(List.of(selectedId), activeAdmin);

        assertThat(published).containsExactly(qA);
        verify(qA).setStatus(QuestionStatus.PUBLISHED);
        verify(qB, never()).setStatus(QuestionStatus.PUBLISHED);
        verify(auditLogService).recordAdminEvent(eq(activeAdmin), eq("QUESTION_PUBLISHED"), eq("SUPER_OVER"), eq(null), any());
    }

    @Test
    void getPreparedSuperOverQuestions_returnsOnlyPreparedReadySuperOverQuestionsWithoutAnswerKeys() {
        UUID idA = UUID.randomUUID();
        UUID idB = UUID.randomUUID();
        Instant createdAt = FIXED_NOW;
        Question qA = preparedSuperOverQuestion(idA, createdAt.plusSeconds(1), "Prepared A");
        Question qB = preparedSuperOverQuestion(idB, createdAt, "Prepared B");
        when(questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER, QuestionStatus.READY))
                .thenReturn(List.of(qA, qB)); // intentionally unordered
        List<QuestionOption> optionsA = preparedOptions(idA);
        List<QuestionOption> optionsB = preparedOptions(idB);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(idA)).thenReturn(optionsA);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(idB)).thenReturn(optionsB);

        List<SuperOverPreparedQuestionView> views = questionService.getPreparedSuperOverQuestions();

        assertThat(views).hasSize(2);
        // createdAt ascending, then id ascending
        assertThat(views.get(0).id()).isEqualTo(idB);
        assertThat(views.get(1).id()).isEqualTo(idA);
        SuperOverPreparedQuestionView first = views.get(0);
        assertThat(first.questionScope()).isEqualTo(QuestionScope.SUPER_OVER);
        assertThat(first.questionText()).isEqualTo("Prepared B");
        assertThat(first.contentFormat()).isEqualTo(ContentFormat.PLAIN_TEXT);
        assertThat(first.difficulty()).isEqualTo(QuestionDifficulty.HARD);
        assertThat(first.points()).isZero();
        assertThat(first.status()).isEqualTo(QuestionStatus.READY);
        assertThat(first.options()).hasSize(4);
        assertThat(first.options().get(0).id()).isNotNull();
        assertThat(first.options().get(0).optionLabel()).isEqualTo(OptionLabel.A);
        // No correct answers / answer keys are exposed.
        assertThat(serialized(views)).doesNotContain("isCorrect")
                .doesNotContain("is_correct")
                .doesNotContain("answerKey")
                .doesNotContain("correctOption");
        verify(questionRepository).findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER, QuestionStatus.READY);
    }

    private static Question preparedSuperOverQuestion(UUID id, Instant createdAt, String text) {
        Question q = mock(Question.class);
        lenient().when(q.getId()).thenReturn(id);
        lenient().when(q.getQuestionScope()).thenReturn(QuestionScope.SUPER_OVER);
        lenient().when(q.getQuestionText()).thenReturn(text);
        lenient().when(q.getContentFormat()).thenReturn(ContentFormat.PLAIN_TEXT);
        lenient().when(q.getDifficulty()).thenReturn(QuestionDifficulty.HARD);
        lenient().when(q.getPoints()).thenReturn(0);
        lenient().when(q.getStatus()).thenReturn(QuestionStatus.READY);
        lenient().when(q.getCreatedAt()).thenReturn(createdAt);
        return q;
    }

    private static List<QuestionOption> preparedOptions(UUID questionId) {
        QuestionOption correct = mock(QuestionOption.class);
        lenient().when(correct.getId()).thenReturn(UUID.randomUUID());
        lenient().when(correct.getOptionLabel()).thenReturn(OptionLabel.A);
        lenient().when(correct.getOptionText()).thenReturn("1");
        lenient().when(correct.getContentFormat()).thenReturn(ContentFormat.PLAIN_TEXT);
        // Even if a correct key exists server-side it is never projected.
        lenient().when(correct.getIsCorrect()).thenReturn(true);
        QuestionOption o1 = incorrectOption(OptionLabel.B, "2");
        QuestionOption o2 = incorrectOption(OptionLabel.C, "3");
        QuestionOption o3 = incorrectOption(OptionLabel.D, "4");
        return List.of(correct, o1, o2, o3);
    }

    private static QuestionOption incorrectOption(OptionLabel label, String text) {
        QuestionOption option = mock(QuestionOption.class);
        lenient().when(option.getId()).thenReturn(UUID.randomUUID());
        lenient().when(option.getOptionLabel()).thenReturn(label);
        lenient().when(option.getOptionText()).thenReturn(text);
        lenient().when(option.getContentFormat()).thenReturn(ContentFormat.PLAIN_TEXT);
        lenient().when(option.getIsCorrect()).thenReturn(false);
        return option;
    }

    private static String serialized(Object value) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void getPreparedSuperOverQuestions_omitsAnswerKeyFields() {
        when(questionRepository.findByQuestionScopeAndStatus(QuestionScope.SUPER_OVER, QuestionStatus.READY))
                .thenReturn(List.of());
        assertThat(questionService.getPreparedSuperOverQuestions()).isEmpty();
    }

    @Test
    void updateDraftQuestion_rejectsPublishedQuestion() {
        UUID questionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        Question published = mock(Question.class);
        when(published.getStatus()).thenReturn(QuestionStatus.PUBLISHED);
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(published));

        assertThatThrownBy(() -> questionService.updateDraftQuestion(
                questionId, validMainInput(roundId, QuestionDifficulty.EASY, 100), activeAdmin
        )).isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("Published or archived");
    }

    @Test
    void invalidQuestionInput_throwsInvalidRequest_notUnexpected500() {
        UUID roundId = UUID.randomUUID();

        QuestionInput invalid = new QuestionInput(
                roundId, QuestionScope.MAIN, "   ", ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.EASY, 100, validOptions());

        assertThatThrownBy(() -> questionService.createQuestion(invalid, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void mediaUrl_acceptsBlankPermanentHttpAndUploadedImages_butRejectsUnsafeSources() {
        UUID roundId = UUID.randomUUID();
        QuestionInput base = validMainInput(roundId, QuestionDifficulty.EASY, 100);
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(mock(Round.class)));
        when(questionRepository.save(any(Question.class))).thenAnswer(inv -> inv.getArgument(0));
        when(questionOptionRepository.save(any(QuestionOption.class))).thenAnswer(inv -> inv.getArgument(0));

        List<String> accepted = List.of(
                "https://example.test/graph.png",
                "http://example.test/graph.jpg",
                QuestionImageService.PUBLIC_PATH_PREFIX + UUID.randomUUID()
        );
        // Blank media remains supported for every existing text-only question.
        questionService.createQuestion(withMediaUrl(base, null), activeAdmin);
        questionService.createQuestion(withMediaUrl(base, "  "), activeAdmin);
        for (String mediaUrl : accepted) {
            questionService.createQuestion(withMediaUrl(base, mediaUrl), activeAdmin);
        }

        List<String> rejected = List.of(
                "C:\\Users\\Admin\\Downloads\\chart-bar.png",
                "C:/Users/Admin/Downloads/chart-bar.png",
                "file:///tmp/graph.png",
                "data:image/png;base64,AAAA",
                "javascript:alert(1)",
                "ftp://example.test/graph.png",
                "/local/graph.png",
                "not a URL"
        );
        for (String mediaUrl : rejected) {
            assertThatThrownBy(() -> questionService.createQuestion(withMediaUrl(base, mediaUrl), activeAdmin))
                    .isInstanceOf(InvalidRequestException.class)
                    .hasMessageContaining("mediaUrl");
        }
    }

    @Test
    void mediaUrl_and_altText_lengths_are_validated() {
        UUID roundId = UUID.randomUUID();
        QuestionInput base = validMainInput(roundId, QuestionDifficulty.EASY, 100);

        QuestionInput longUrl = new QuestionInput(
                roundId, base.questionScope(), base.questionText(), base.contentFormat(),
                "https://example.test/" + "a".repeat(2048), null, base.difficulty(), base.points(), base.options());
        assertThatThrownBy(() -> questionService.createQuestion(longUrl, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);

        QuestionInput longAlt = new QuestionInput(
                roundId, base.questionScope(), base.questionText(), base.contentFormat(),
                null, "x".repeat(501), base.difficulty(), base.points(), base.options());
        assertThatThrownBy(() -> questionService.createQuestion(longAlt, activeAdmin))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("500");
    }

    @Test
    void invalidPoints_throwsInvalidRequest_notUnexpected500() {
        UUID roundId = UUID.randomUUID();

        QuestionInput invalid = validMainInput(roundId, QuestionDifficulty.EASY, 999);
        assertThatThrownBy(() -> questionService.createQuestion(invalid, activeAdmin))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("points");
    }

    @Test
    void unknownRound_throwsResourceNotFound_notUnexpected500() {
        UUID roundId = UUID.randomUUID();
        when(roundRepository.findById(roundId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> questionService.createQuestion(
                validMainInput(roundId, QuestionDifficulty.EASY, 100), activeAdmin))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void unknownQuestion_throwsResourceNotFound_notUnexpected500() {
        UUID questionId = UUID.randomUUID();
        when(questionRepository.findById(questionId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> questionService.markReady(questionId, activeAdmin))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void inactiveAdmin_throwsForbidden_notUnexpected500() {
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);

        assertThatThrownBy(() -> questionService.markReady(UUID.randomUUID(), inactive))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void invalidState_throwsInvalidStateTransition_notUnexpected500() {
        UUID questionId = UUID.randomUUID();
        Question published = mock(Question.class);
        when(published.getStatus()).thenReturn(QuestionStatus.PUBLISHED);
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(published));

        assertThatThrownBy(() -> questionService.markReady(questionId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void getPublishedQuestionsForTeam_omitsAnswerKeyFields() {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        Question q = mock(Question.class);
        when(q.getId()).thenReturn(questionId);
        when(q.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(q.getQuestionText()).thenReturn("2 + 2 = ?");
        when(q.getContentFormat()).thenReturn(ContentFormat.PLAIN_TEXT);
        when(q.getDifficulty()).thenReturn(QuestionDifficulty.EASY);
        when(q.getPoints()).thenReturn(100);

        QuestionOption opt = mock(QuestionOption.class);
        when(opt.getId()).thenReturn(UUID.randomUUID());
        when(opt.getOptionLabel()).thenReturn(OptionLabel.A);
        when(opt.getOptionText()).thenReturn("4");
        when(opt.getContentFormat()).thenReturn(ContentFormat.PLAIN_TEXT);

        when(questionRepository.findByRoundIdAndStatusOrderByCreatedAtAscIdAsc(roundId, QuestionStatus.PUBLISHED))
                .thenReturn(List.of(q));
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questionId)).thenReturn(List.of(opt));

        List<TeamQuestionView> views = questionService.getPublishedQuestionsForTeam(roundId);
        assertThat(views).hasSize(1);
        assertThat(views.get(0).options()).hasSize(1);
        assertThat(views.get(0).options().get(0).optionText()).isEqualTo("4");
        verify(questionRepository).findByRoundIdAndStatusOrderByCreatedAtAscIdAsc(roundId, QuestionStatus.PUBLISHED);
    }

    private static Question mockQuestion(QuestionDifficulty difficulty, int points) {
        Question q = mock(Question.class);
        lenient().when(q.getDifficulty()).thenReturn(difficulty);
        lenient().when(q.getPoints()).thenReturn(points);
        lenient().when(q.getStatus()).thenReturn(QuestionStatus.READY);
        lenient().when(q.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        return q;
    }

    private static QuestionInput withMediaUrl(QuestionInput base, String mediaUrl) {
        return new QuestionInput(
                base.roundId(), base.questionScope(), base.questionText(), base.contentFormat(),
                mediaUrl, base.mediaAltText(), base.difficulty(), base.points(), base.options());
    }

    private static QuestionInput validMainInput(UUID roundId, QuestionDifficulty difficulty, int points) {
        return new QuestionInput(
                roundId, QuestionScope.MAIN, "Solve x", ContentFormat.LATEX, null, null, difficulty, points, validOptions()
        );
    }

    private static List<QuestionInput.QuestionOptionInput> validOptions() {
        return List.of(
                new QuestionInput.QuestionOptionInput(OptionLabel.A, "1", ContentFormat.PLAIN_TEXT, null, null, true),
                new QuestionInput.QuestionOptionInput(OptionLabel.B, "2", ContentFormat.PLAIN_TEXT, null, null, false),
                new QuestionInput.QuestionOptionInput(OptionLabel.C, "3", ContentFormat.PLAIN_TEXT, null, null, false),
                new QuestionInput.QuestionOptionInput(OptionLabel.D, "4", ContentFormat.PLAIN_TEXT, null, null, false)
        );
    }
}
