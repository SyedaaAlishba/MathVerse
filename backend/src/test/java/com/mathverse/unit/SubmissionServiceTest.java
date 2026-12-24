package com.mathverse.unit;

import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionStatus;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.scoring.ScoreEvent;
import com.mathverse.scoring.ScoreEventRepository;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.submission.SubmissionResult;
import com.mathverse.submission.SubmissionService;
import com.mathverse.submission.TeamAcceptedSubmissionView;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

/** Unit tests for SubmissionService acceptance logic and integrity checks. */
@ExtendWith(MockitoExtension.class)
class SubmissionServiceTest {

    @Mock private SubmissionRepository submissionRepository;
    @Mock private QuestionRepository questionRepository;
    @Mock private QuestionOptionRepository questionOptionRepository;
    @Mock private RoundRepository roundRepository;
    @Mock private RoundScoreRepository roundScoreRepository;
    @Mock private TeamRepository teamRepository;
    @Mock private ScoreEventRepository scoreEventRepository;
    @Mock private RoundParticipationRepository roundParticipationRepository;
    @Mock private com.mathverse.round.RoundQuestionRepository roundQuestionRepository;
    @Mock private com.mathverse.question.QuestionService questionService;

    @InjectMocks private SubmissionService submissionService;

    @Mock private Team team;
    @Mock private Question question;
    @Mock private QuestionOption correctOption;
    @Mock private Round round;
    @Mock private Competition competition;
    @Mock private RoundParticipation participation;
    @Mock private Submission existingSubmission;
    @Mock private QuestionOption existingOption;

    // -- Authorization hardening: team question retrieval ------------------------

    @Test
    void getPublishedQuestionsForRound_activeEligibleTeamInCorrectCompetition_isAllowed() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));
        when(round.getId()).thenReturn(roundId);
        when(round.getCompetition()).thenReturn(competition);
        when(competition.getId()).thenReturn(competitionId);
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(Optional.of(participation));
        when(participation.getEligibilityStatus()).thenReturn(EligibilityStatus.ELIGIBLE);
        when(participation.getRound()).thenReturn(round);
        when(questionService.getPublishedQuestionsForTeam(roundId)).thenReturn(List.of());

        assertThat(submissionService.getPublishedQuestionsForRound(roundId, teamId)).isEmpty();
        verify(questionService).getPublishedQuestionsForTeam(roundId);
    }

    @Test
    void getPublishedQuestionsForRound_inactiveTeam_isForbidden() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        when(team.getStatus()).thenReturn(TeamStatus.INACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));

        assertThrows(ForbiddenOperationException.class,
                () -> submissionService.getPublishedQuestionsForRound(roundId, teamId));
    }

    @Test
    void getPublishedQuestionsForRound_eliminatedTeam_isForbidden() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(Optional.of(participation));
        when(participation.getEligibilityStatus()).thenReturn(EligibilityStatus.ELIMINATED);

        assertThrows(ForbiddenOperationException.class,
                () -> submissionService.getPublishedQuestionsForRound(roundId, teamId));
    }

    @Test
    void getPublishedQuestionsForRound_otherCompetition_isForbidden() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID roundCompetitionId = UUID.randomUUID();
        UUID participationCompetitionId = UUID.randomUUID();
        Round participationRound = org.mockito.Mockito.mock(Round.class);
        Competition participationCompetition = org.mockito.Mockito.mock(Competition.class);

        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));
        when(round.getCompetition()).thenReturn(competition);
        when(competition.getId()).thenReturn(roundCompetitionId);
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(Optional.of(participation));
        when(participation.getEligibilityStatus()).thenReturn(EligibilityStatus.ELIGIBLE);
        when(participation.getRound()).thenReturn(participationRound);
        when(participationRound.getId()).thenReturn(roundId);
        when(participationRound.getCompetition()).thenReturn(participationCompetition);
        when(participationCompetition.getId()).thenReturn(participationCompetitionId);

        assertThrows(ForbiddenOperationException.class,
                () -> submissionService.getPublishedQuestionsForRound(roundId, teamId));
    }

    @Test
    void getAcceptedSubmissionsForRound_returnsOnlyAuthenticatedTeamsAcceptedSelections() {
        UUID teamId = UUID.randomUUID();
        UUID otherTeamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Submission submission = mock(Submission.class);
        Question submittedQuestion = mock(Question.class);
        QuestionOption selectedOption = mock(QuestionOption.class);
        RoundParticipation eligibleParticipation = mock(RoundParticipation.class);
        Round participationRound = mock(Round.class);
        Competition roundCompetition = mock(Competition.class);

        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));
        when(round.getCompetition()).thenReturn(roundCompetition);
        when(roundCompetition.getId()).thenReturn(competitionId);
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId))
                .thenReturn(Optional.of(eligibleParticipation));
        when(eligibleParticipation.getEligibilityStatus()).thenReturn(EligibilityStatus.ELIGIBLE);
        when(eligibleParticipation.getRound()).thenReturn(participationRound);
        when(participationRound.getId()).thenReturn(roundId);
        when(participationRound.getCompetition()).thenReturn(roundCompetition);
        when(submissionRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(List.of(submission));
        when(submission.getQuestion()).thenReturn(submittedQuestion);
        when(submittedQuestion.getId()).thenReturn(questionId);
        when(submission.getSelectedOption()).thenReturn(selectedOption);
        when(selectedOption.getId()).thenReturn(selectedOptionId);

        List<TeamAcceptedSubmissionView> result = submissionService.getAcceptedSubmissionsForRound(roundId, teamId);

        assertThat(result).containsExactly(new TeamAcceptedSubmissionView(questionId, selectedOptionId, "ACCEPTED"));
        verify(submissionRepository).findByRoundIdAndTeamId(roundId, teamId);
        verify(submissionRepository, never()).findByRoundIdAndTeamId(roundId, otherTeamId);
    }

    @Test
    void getAcceptedSubmissionsForRound_ineligibleTeamIsForbiddenWithoutReadingSubmissions() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(round));
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId))
                .thenReturn(Optional.of(participation));
        when(participation.getEligibilityStatus()).thenReturn(EligibilityStatus.ELIMINATED);

        assertThrows(ForbiddenOperationException.class,
                () -> submissionService.getAcceptedSubmissionsForRound(roundId, teamId));
        verify(submissionRepository, never()).findByRoundIdAndTeamId(any(), any());
    }

    // -- Existing acceptance + scoring coverage --------------------------------

    @Test
    void acceptSubmission_firstSubmission_returnsResult() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidNewSubmission(teamId, roundId, questionId, selectedOptionId, true, QuestionDifficulty.EASY);
        stubSavedSubmission(questionId);

        SubmissionResult result = call(teamId, roundId, questionId, selectedOptionId);

        assertThat(result.alreadyAccepted()).isFalse();
        assertThat(result.submissionId()).isNotNull();
        assertThat(result.questionId()).isEqualTo(questionId);
        assertThat(result.acceptedAt()).isNotNull();

        verify(submissionRepository).save(any(Submission.class));
        verify(scoreEventRepository).save(argThat(se ->
                se.getPointsAwarded() != null && se.getPointsAwarded() == 100
        ));
        verify(roundScoreRepository).save(argThat(rs ->
                rs.getTotalPoints() != null && rs.getTotalPoints() == 100
                        && rs.getCorrectAnswers() == 1
                        && rs.getSubmittedAnswers() == 1
        ));
    }

    @Test
    void acceptSubmission_correctAnswer_easy_100Points() {
        verifyCorrectDifficulty(QuestionDifficulty.EASY, 100);
    }

    @Test
    void acceptSubmission_correctAnswer_medium_150Points() {
        verifyCorrectDifficulty(QuestionDifficulty.MEDIUM, 150);
    }

    @Test
    void acceptSubmission_correctAnswer_hard_200Points() {
        verifyCorrectDifficulty(QuestionDifficulty.HARD, 200);
    }

    private void verifyCorrectDifficulty(QuestionDifficulty difficulty, int points) {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidNewSubmission(teamId, roundId, questionId, selectedOptionId, true, difficulty);
        stubSavedSubmission(questionId);

        SubmissionResult result = call(teamId, roundId, questionId, selectedOptionId);

        assertThat(result.alreadyAccepted()).isFalse();
        verify(scoreEventRepository).save(argThat(se ->
                se.getPointsAwarded() != null && se.getPointsAwarded() == points
        ));
        verify(roundScoreRepository).save(argThat(rs ->
                rs.getTotalPoints() != null && rs.getTotalPoints() == points
                        && rs.getCorrectAnswers() == 1
                        && rs.getSubmittedAnswers() == 1
        ));
    }

    @Test
    void acceptSubmission_incorrectAnswer_zeroPoints() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidNewSubmission(teamId, roundId, questionId, selectedOptionId, false, QuestionDifficulty.MEDIUM);
        stubSavedSubmission(questionId);

        SubmissionResult result = call(teamId, roundId, questionId, selectedOptionId);

        assertThat(result.alreadyAccepted()).isFalse();
        verify(scoreEventRepository, never()).save(any());
        verify(roundScoreRepository).save(argThat(rs ->
                rs.getTotalPoints() != null && rs.getTotalPoints() == 0
                        && rs.getCorrectAnswers() == 0
                        && rs.getSubmittedAnswers() == 1
        ));
    }

    @Test
    void acceptSubmission_exactlyOneScoreEventPerAcceptedCorrectAnswer() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidNewSubmission(teamId, roundId, questionId, selectedOptionId, true, QuestionDifficulty.EASY);
        stubSavedSubmission(questionId);

        call(teamId, roundId, questionId, selectedOptionId);

        verify(submissionRepository, times(1)).save(any(Submission.class));
        verify(scoreEventRepository, times(1)).save(any(ScoreEvent.class));
        verify(roundScoreRepository, times(1)).save(any(RoundScore.class));
    }

    // -- Rejection coverage ----------------------------------------------------

    @Test
    void acceptSubmission_nullRound_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(question));
        when(question.getId()).thenReturn(questionId);
        when(round.getId()).thenReturn(roundId);
        when(round.getCompetition()).thenReturn(competition);
        when(competition.getId()).thenReturn(UUID.randomUUID());
        when(roundQuestionRepository.existsByRoundIdAndQuestionId(roundId, questionId)).thenReturn(false);

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));

        assertThat(ex.getMessage()).contains("Question does not belong to round");
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_inactiveRound_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(round.getStatus()).thenReturn(RoundStatus.ROUND_CLOSED);

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));

        assertThat(ex.getMessage()).contains("Submissions only accepted when round is ACTIVE");
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_deadlinePassed_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(round.getStatus()).thenReturn(RoundStatus.ACTIVE);
        when(competition.getGlobalPaused()).thenReturn(false);
        when(round.getDeadlineAt()).thenReturn(Instant.now().minusSeconds(60));

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));

        assertThat(ex.getMessage()).contains("Submission deadline has passed");
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_wrongOptionForQuestion_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(question.getStatus()).thenReturn(QuestionStatus.PUBLISHED);
        when(round.getStatus()).thenReturn(RoundStatus.ACTIVE);
        when(competition.getGlobalPaused()).thenReturn(false);
        when(round.getDeadlineAt()).thenReturn(Instant.now().plusSeconds(60));

        Question differentQuestion = mock(Question.class);
        when(differentQuestion.getId()).thenReturn(UUID.randomUUID());
        QuestionOption wrongOption = mock(QuestionOption.class);
        when(wrongOption.getQuestion()).thenReturn(differentQuestion);
        when(questionOptionRepository.findById(selectedOptionId)).thenReturn(Optional.of(wrongOption));

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));

        assertThat(ex.getMessage()).contains("does not belong to this question");
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_nullSelectedOption_throwsValidation() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();

        InvalidRequestException ex = assertThrows(InvalidRequestException.class,
                () -> submissionService.acceptSubmission(teamId, roundId, questionId, null));

        assertThat(ex.getMessage()).contains("selectedOptionId");
        verifyNoInteractions(teamRepository, roundRepository, questionRepository, questionOptionRepository,
                submissionRepository, scoreEventRepository, roundScoreRepository, roundParticipationRepository);
    }

    // -- Round/question/competition matching ----------------------------------

    @Test
    void acceptSubmission_wrongRoundQuestionPairing_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(question));
        when(question.getId()).thenReturn(questionId);
        when(round.getId()).thenReturn(roundId);
        when(round.getCompetition()).thenReturn(competition);
        when(competition.getId()).thenReturn(UUID.randomUUID());
        when(roundQuestionRepository.existsByRoundIdAndQuestionId(roundId, questionId)).thenReturn(false);

        assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_wrongQuestionId_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(question));
        when(question.getId()).thenReturn(UUID.randomUUID());

        assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_wrongRoundId_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(round.getId()).thenReturn(UUID.randomUUID());
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(question));
        when(question.getId()).thenReturn(questionId);

        assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_wrongCompetition_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(round.getId()).thenReturn(roundId);
        when(round.getCompetition()).thenReturn(competition);
        when(competition.getId()).thenReturn(UUID.randomUUID());
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(question));
        when(question.getId()).thenReturn(questionId);
        when(roundQuestionRepository.existsByRoundIdAndQuestionId(roundId, questionId)).thenReturn(false);

        assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_wrongCompetitionTeam_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        Round participationRound = mock(Round.class);
        Competition otherCompetition = mock(Competition.class);
        when(participationRound.getId()).thenReturn(roundId);
        when(participationRound.getCompetition()).thenReturn(otherCompetition);
        when(otherCompetition.getId()).thenReturn(UUID.randomUUID());
        when(participation.getRound()).thenReturn(participationRound);
        // findByRoundIdAndTeamId would not return this in PostgreSQL; verify the
        // service's explicit competition match independently.
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId))
                .thenReturn(Optional.of(participation));

        assertThrows(ForbiddenOperationException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));
        assertNoScoringSideEffects();
    }

    // -- Team verification -----------------------------------------------------

    @Test
    void acceptSubmission_inactiveTeam_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(team.getStatus()).thenReturn(TeamStatus.INACTIVE);

        assertThrows(ForbiddenOperationException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_ineligibleTeam_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        stubMatchWithoutParticipation(roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(Optional.empty());

        assertThrows(ForbiddenOperationException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_eliminatedTeam_throws() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        stubMatchWithoutParticipation(roundId, questionId);
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId))
                .thenReturn(Optional.of(participation));
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(participation.getEligibilityStatus()).thenReturn(EligibilityStatus.ELIMINATED);

        assertThrows(ForbiddenOperationException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));
        assertNoScoringSideEffects();
    }

    // -- Accepted retries / idempotency ---------------------------------------

    @Test
    void acceptSubmission_duplicateSubmission_returnsAlreadyAccepted() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        Instant submittedAt = Instant.now().minusSeconds(5);

        stubExistingRetry(teamId, roundId, questionId, selectedOptionId,
                submissionId, submittedAt);

        SubmissionResult result = call(teamId, roundId, questionId, selectedOptionId);

        assertThat(result.alreadyAccepted()).isTrue();
        assertThat(result.submissionId()).isEqualTo(submissionId);
        assertThat(result.questionId()).isEqualTo(questionId);
        assertThat(result.acceptedAt()).isEqualTo(submittedAt);
        verify(submissionRepository, never()).save(any());
        verify(scoreEventRepository, never()).save(any());
        verify(roundScoreRepository, never()).save(any());
    }

    @Test
    void acceptSubmission_idempotent_reSubmission_sameAnswer() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubExistingRetry(teamId, roundId, questionId, selectedOptionId,
                UUID.randomUUID(), Instant.now().minusSeconds(1));

        SubmissionResult result = call(teamId, roundId, questionId, selectedOptionId);

        assertThat(result.alreadyAccepted()).isTrue();
        verify(submissionRepository, times(0)).save(any(Submission.class));
        verify(scoreEventRepository, times(0)).save(any());
        verify(roundScoreRepository, times(0)).save(any());
    }

    @Test
    void acceptSubmission_differentOptionRetry_returnsConflict() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID originallyAcceptedOptionId = UUID.randomUUID();
        UUID retryOptionId = UUID.randomUUID();

        stubConflictingRetry(teamId, roundId, questionId, originallyAcceptedOptionId);

        ConflictException ex = assertThrows(ConflictException.class,
                () -> call(teamId, roundId, questionId, retryOptionId));

        assertThat(ex.status().value()).isEqualTo(409);
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_newAnswer_whenCompetitionPaused_isRejected() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(round.getStatus()).thenReturn(RoundStatus.ACTIVE);
        when(competition.getGlobalPaused()).thenReturn(true);

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));

        assertThat(ex.getMessage()).contains("global pause");
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_retryAfterPause_returnsExistingAcceptedSubmission() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubExistingRetry(teamId, roundId, questionId, selectedOptionId,
                UUID.randomUUID(), Instant.now().minusSeconds(1));
        // Pause would reject a NEW submission, but must not reject an accepted retry.

        SubmissionResult result = call(teamId, roundId, questionId, selectedOptionId);

        assertThat(result.alreadyAccepted()).isTrue();
        verify(competition, never()).getGlobalPaused();
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_retryAfterClosure_returnsExistingAcceptedSubmission() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubExistingRetry(teamId, roundId, questionId, selectedOptionId,
                UUID.randomUUID(), Instant.now().minusSeconds(1));

        SubmissionResult result = call(teamId, roundId, questionId, selectedOptionId);

        assertThat(result.alreadyAccepted()).isTrue();
        verify(round, never()).getStatus();
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_retryAfterDeadline_returnsExistingAcceptedSubmission() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubExistingRetry(teamId, roundId, questionId, selectedOptionId,
                UUID.randomUUID(), Instant.now().minusSeconds(1));

        SubmissionResult result = call(teamId, roundId, questionId, selectedOptionId);

        assertThat(result.alreadyAccepted()).isTrue();
        verify(round, never()).getDeadlineAt();
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_differentOptionRetryAfterClosure_returnsConflictNotClosure() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID retryOptionId = UUID.randomUUID();

        stubConflictingRetry(teamId, roundId, questionId, UUID.randomUUID());

        ConflictException ex = assertThrows(ConflictException.class,
                () -> call(teamId, roundId, questionId, retryOptionId));

        assertThat(ex.status().value()).isEqualTo(409);
        verify(round, never()).getStatus();
        verify(competition, never()).getGlobalPaused();
        verify(round, never()).getDeadlineAt();
        assertNoScoringSideEffects();
    }

    @Test
    void acceptSubmission_afterCompetitionCompleted_isRejected() {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();

        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(competition.getStatus()).thenReturn(CompetitionStatus.COMPLETED);

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> call(teamId, roundId, questionId, selectedOptionId));

        assertThat(ex.getMessage()).contains("competition has ended");
        assertNoScoringSideEffects();
    }

    // -- Helpers ---------------------------------------------------------------

    private SubmissionResult call(UUID teamId, UUID roundId, UUID questionId, UUID selectedOptionId) {
        return submissionService.acceptSubmission(teamId, roundId, questionId, selectedOptionId);
    }

    private void stubValidTeam(UUID teamId) {
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
    }

    private void stubMatch(UUID teamId, UUID roundId, UUID questionId) {
        stubMatchWithoutParticipation(roundId, questionId);
        when(roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId))
                .thenReturn(Optional.of(participation));
        when(participation.getEligibilityStatus()).thenReturn(EligibilityStatus.ELIGIBLE);
        when(participation.getRound()).thenReturn(round);
    }

    private void stubMatchWithoutParticipation(UUID roundId, UUID questionId) {
        stubQuestionRoundMatch(roundId, questionId);
        when(round.getCompetition()).thenReturn(competition);
        when(competition.getId()).thenReturn(UUID.randomUUID());
    }

    private void stubQuestionRoundMatch(UUID roundId, UUID questionId) {
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(round.getId()).thenReturn(roundId);
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(question));
        when(question.getId()).thenReturn(questionId);
        when(roundQuestionRepository.existsByRoundIdAndQuestionId(roundId, questionId)).thenReturn(true);
    }

    private void stubValidNewSubmission(
            UUID teamId,
            UUID roundId,
            UUID questionId,
            UUID selectedOptionId,
            boolean correct,
            QuestionDifficulty difficulty
    ) {
        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(team.getId()).thenReturn(teamId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(question.getStatus()).thenReturn(QuestionStatus.PUBLISHED);
        if (correct) {
            when(question.getDifficulty()).thenReturn(difficulty);
        }
        when(round.getStatus()).thenReturn(RoundStatus.ACTIVE);
        when(round.getDeadlineAt()).thenReturn(Instant.now().plusSeconds(60));
        when(competition.getGlobalPaused()).thenReturn(false);
        when(questionOptionRepository.findById(selectedOptionId)).thenReturn(Optional.of(correctOption));
        when(correctOption.getQuestion()).thenReturn(question);
        when(correctOption.getIsCorrect()).thenReturn(correct);
    }

    private void stubSavedSubmission(UUID questionId) {
        Submission savedSubmission = mock(Submission.class);
        when(savedSubmission.getId()).thenReturn(UUID.randomUUID());
        when(savedSubmission.getQuestion()).thenReturn(question);
        when(savedSubmission.getSubmittedAt()).thenReturn(Instant.now());
        when(submissionRepository.save(any(Submission.class))).thenReturn(savedSubmission);
    }

    private void stubExistingRetry(
            UUID teamId,
            UUID roundId,
            UUID questionId,
            UUID acceptedOptionId,
            UUID submissionId,
            Instant submittedAt
    ) {
        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(existingOption.getId()).thenReturn(acceptedOptionId);
        when(existingSubmission.getSelectedOption()).thenReturn(existingOption);
        when(existingSubmission.getId()).thenReturn(submissionId);
        when(existingSubmission.getQuestion()).thenReturn(question);
        when(existingSubmission.getSubmittedAt()).thenReturn(submittedAt);
        when(submissionRepository.findByCompetitionIdAndTeamIdAndQuestionId(competition.getId(), teamId, questionId))
                .thenReturn(Optional.of(existingSubmission));
    }

    private void stubConflictingRetry(UUID teamId, UUID roundId, UUID questionId, UUID acceptedOptionId) {
        stubValidTeam(teamId);
        stubMatch(teamId, roundId, questionId);
        when(question.getQuestionScope()).thenReturn(QuestionScope.MAIN);
        when(existingOption.getId()).thenReturn(acceptedOptionId);
        when(existingSubmission.getSelectedOption()).thenReturn(existingOption);
        when(submissionRepository.findByCompetitionIdAndTeamIdAndQuestionId(competition.getId(), teamId, questionId))
                .thenReturn(Optional.of(existingSubmission));
    }

    private void assertNoScoringSideEffects() {
        verify(submissionRepository, never()).save(any());
        verify(scoreEventRepository, never()).save(any());
        verify(roundScoreRepository, never()).save(any());
    }
}
