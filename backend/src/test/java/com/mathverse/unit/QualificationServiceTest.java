package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.Competition;
import com.mathverse.qualification.FinalizationSource;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.qualification.QualificationService;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link QualificationService}.
 * <p>
 * Verified behavior: cumulative 60% thresholds (R1→R2 810 / R2→R3 1620 / R3→R4 2430);
 * only qualified active teams advance; next-round {@link RoundParticipation} created only
 * for eligible teams; scores/qualification scoped to the correct competition; missing
 * scores count as zero; repeated execution never duplicates qualifications or
 * participation; lifecycle + transactional contracts preserved.
 */
@ExtendWith(MockitoExtension.class)
class QualificationServiceTest {

    @Mock private RoundRepository roundRepository;
    @Mock private RoundScoreRepository roundScoreRepository;
    @Mock private QualificationRepository qualificationRepository;
    @Mock private RoundParticipationRepository roundParticipationRepository;
    @Mock private AdminUserRepository adminUserRepository;
    @Mock private AuditLogService auditLogService;

    @InjectMocks private QualificationService qualificationService;

    private AdminUser admin;

    @BeforeEach
    void setUp() {
        admin = newEntity(AdminUser.class);
        ReflectionTestUtils.setField(admin, "id", UUID.randomUUID());
        admin.setStatus(AdminUserStatus.ACTIVE);
    }

    // ================================================================ fixtures

    private static <T> T newEntity(Class<T> type) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to instantiate " + type.getName(), e);
        }
    }

    private static Competition competition(UUID id) {
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(id);
        return competition;
    }

    private static Round round(UUID id, Competition competition, int roundNumber, RoundStatus status) {
        Round round = newEntity(Round.class);
        ReflectionTestUtils.setField(round, "id", id);
        round.setCompetition(competition);
        round.setRoundNumber((short) roundNumber);
        round.setRoundName("Round " + roundNumber);
        round.setDurationSeconds(600);
        round.setStatus(status);
        return round;
    }

    private static Team team(UUID id, TeamStatus status) {
        Team team = newEntity(Team.class);
        ReflectionTestUtils.setField(team, "id", id);
        team.setStatus(status);
        team.setTeamName("Team " + id);
        return team;
    }

    private static RoundScore score(Round round, Team team, int totalPoints) {
        RoundScore score = new RoundScore();
        score.setRound(round);
        score.setTeam(team);
        score.setTotalPoints(totalPoints);
        score.setCorrectAnswers(0);
        score.setSubmittedAnswers(0);
        score.setUpdatedAt(Instant.now());
        return score;
    }

    // ================================================================ thresholds

    @Test
    void thresholds_are810_1620_2430_andRound4HasNoQualification() {
        assertThat(QualificationService.qualificationThresholdForRound(1)).isEqualTo(810);
        assertThat(QualificationService.qualificationThresholdForRound(2)).isEqualTo(1620);
        assertThat(QualificationService.qualificationThresholdForRound(3)).isEqualTo(2430);
        assertThat(QualificationService.QUALIFICATION_THRESHOLD_ROUND_1).isEqualTo(810);
        assertThat(QualificationService.QUALIFICATION_THRESHOLD_ROUND_2).isEqualTo(1620);
        assertThat(QualificationService.QUALIFICATION_THRESHOLD_ROUND_3).isEqualTo(2430);
        assertThrows(InvalidStateTransitionException.class, () -> QualificationService.qualificationThresholdForRound(4));
        assertThrows(InvalidStateTransitionException.class, () -> QualificationService.qualificationThresholdForRound(0));
    }

    @Test
    void round1_teamAt810Qualifies_teamAt809DoesNot() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.ROUND_CLOSED);
        Round round2 = round(UUID.randomUUID(), competition, 2, RoundStatus.READY);

        UUID qualifiedTeamId = UUID.randomUUID();
        UUID eliminatedTeamId = UUID.randomUUID();
        Team qualifiedTeam = team(qualifiedTeamId, TeamStatus.ACTIVE);
        Team eliminatedTeam = team(eliminatedTeamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1, round2));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of(
                score(round1, qualifiedTeam, 810),
                score(round1, eliminatedTeam, 809)));
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of(
                new RoundParticipation(round1, qualifiedTeam, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now()),
                new RoundParticipation(round1, eliminatedTeam, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.of(round2));
        when(qualificationRepository.findByRoundIdAndTeamId(eq(round1Id), any())).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round2.getId(), qualifiedTeamId)).thenReturn(Optional.empty());
        when(roundParticipationRepository.save(any(RoundParticipation.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRound(round1Id, admin);

        assertThat(result).hasSize(2);

        Qualification qualified = result.stream().filter(q -> q.getTeam().getId().equals(qualifiedTeamId)).findFirst().orElseThrow();
        assertThat(qualified.getQualified()).isTrue();
        assertThat(qualified.getCumulativePoints()).isEqualTo(810);
        assertThat(qualified.getRequiredPoints()).isEqualTo(810);
        assertThat(qualified.getVerifiedBy()).isSameAs(admin);
        assertThat(qualified.getVerifiedAt()).isNotNull();
        assertThat(qualified.getRound()).isSameAs(round1);

        Qualification eliminated = result.stream().filter(q -> q.getTeam().getId().equals(eliminatedTeamId)).findFirst().orElseThrow();
        assertThat(eliminated.getQualified()).isFalse();
        assertThat(eliminated.getCumulativePoints()).isEqualTo(809);
        assertThat(eliminated.getRequiredPoints()).isEqualTo(810);

        // Only qualified active team advances into round 2.
        verify(roundParticipationRepository).save(org.mockito.ArgumentMatchers.argThat(p ->
                p.getRound().getId().equals(round2.getId())
                        && p.getTeam().getId().equals(qualifiedTeamId)
                        && p.getEligibilityStatus() == EligibilityStatus.ELIGIBLE
                        && p.getCreatedAt() != null
                        && p.getUpdatedAt() != null));
        verify(roundParticipationRepository, never()).save(org.mockito.ArgumentMatchers.argThat(p ->
                p.getTeam().getId().equals(eliminatedTeamId)));
    }

    @Test
    void round2_cumulativeAcrossRounds_threshold1620() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        UUID round2Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(round2Id, competition, 2, RoundStatus.ROUND_CLOSED);
        Round round3 = round(UUID.randomUUID(), competition, 3, RoundStatus.READY);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round2Id)).thenReturn(Optional.of(round2));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId))
                .thenReturn(List.of(round1, round2, round3));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of(score(round1, team, 810)));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round2Id)).thenReturn(List.of(score(round2, team, 810)));
        when(roundParticipationRepository.findByRoundId(round2Id)).thenReturn(List.of(
                new RoundParticipation(round2, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 3)).thenReturn(Optional.of(round3));
        when(qualificationRepository.findByRoundIdAndTeamId(round2Id, teamId)).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round3.getId(), teamId)).thenReturn(Optional.empty());
        when(roundParticipationRepository.save(any(RoundParticipation.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRound(round2Id, admin);

        assertThat(result).hasSize(1);
        Qualification qualification = result.get(0);
        assertThat(qualification.getCumulativePoints()).isEqualTo(1620); // 810 + 810 across rounds
        assertThat(qualification.getRequiredPoints()).isEqualTo(1620);
        assertThat(qualification.getQualified()).isTrue();
        verify(roundParticipationRepository).save(org.mockito.ArgumentMatchers.argThat(p ->
                p.getRound().getId().equals(round3.getId()) && p.getTeam().getId().equals(teamId)));
    }

    @Test
    void round3_cumulativeAcrossRounds_threshold2430() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        UUID round2Id = UUID.randomUUID();
        UUID round3Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(round2Id, competition, 2, RoundStatus.RESULTS_PUBLISHED);
        Round round3 = round(round3Id, competition, 3, RoundStatus.ROUND_CLOSED);
        Round round4 = round(UUID.randomUUID(), competition, 4, RoundStatus.READY);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round3Id)).thenReturn(Optional.of(round3));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId))
                .thenReturn(List.of(round1, round2, round3, round4));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of(score(round1, team, 810)));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round2Id)).thenReturn(List.of(score(round2, team, 810)));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round3Id)).thenReturn(List.of(score(round3, team, 809)));
        when(roundParticipationRepository.findByRoundId(round3Id)).thenReturn(List.of(
                new RoundParticipation(round3, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 4)).thenReturn(Optional.of(round4));
        when(qualificationRepository.findByRoundIdAndTeamId(round3Id, teamId)).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRound(round3Id, admin);

        assertThat(result).hasSize(1);
        Qualification qualification = result.get(0);
        assertThat(qualification.getCumulativePoints()).isEqualTo(2429); // 810 + 810 + 809
        assertThat(qualification.getRequiredPoints()).isEqualTo(2430);
        assertThat(qualification.getQualified()).isFalse();
        verify(roundParticipationRepository, never()).save(any(RoundParticipation.class));
    }

    @Test
    void round3_exactly2430Qualifies() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round3Id = UUID.randomUUID();
        Round round3 = round(round3Id, competition, 3, RoundStatus.ROUND_CLOSED);
        Round round4 = round(UUID.randomUUID(), competition, 4, RoundStatus.READY);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round3Id)).thenReturn(Optional.of(round3));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round3, round4));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round3Id)).thenReturn(List.of(score(round3, team, 2430)));
        when(roundParticipationRepository.findByRoundId(round3Id)).thenReturn(List.of(
                new RoundParticipation(round3, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 4)).thenReturn(Optional.of(round4));
        when(qualificationRepository.findByRoundIdAndTeamId(round3Id, teamId)).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round4.getId(), teamId)).thenReturn(Optional.empty());
        when(roundParticipationRepository.save(any(RoundParticipation.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRound(round3Id, admin);

        assertThat(result.get(0).getQualified()).isTrue();
        assertThat(result.get(0).getCumulativePoints()).isEqualTo(2430);
        verify(roundParticipationRepository).save(any(RoundParticipation.class));
    }

    // ================================================================ automatic (SYSTEM) finalization

    @Test
    void qualifyRoundAutomatically_verifiedByNull_finalizationSourceSystem() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.ROUND_CLOSED);
        Round round2 = round(UUID.randomUUID(), competition, 2, RoundStatus.READY);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1, round2));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of(score(round1, team, 810)));
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of(
                new RoundParticipation(round1, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.of(round2));
        when(qualificationRepository.findByRoundIdAndTeamId(eq(round1Id), any())).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round2.getId(), teamId)).thenReturn(Optional.empty());
        when(roundParticipationRepository.save(any(RoundParticipation.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRoundAutomatically(round1Id);

        assertThat(result).hasSize(1);
        Qualification qualification = result.get(0);
        assertThat(qualification.getQualified()).isTrue();
        assertThat(qualification.getCumulativePoints()).isEqualTo(810);
        assertThat(qualification.getRequiredPoints()).isEqualTo(810);
        // No Admin verifier: verified_by is null, source is SYSTEM.
        assertThat(qualification.getVerifiedBy()).isNull();
        assertThat(qualification.getFinalizationSource()).isEqualTo(FinalizationSource.SYSTEM);
        assertThat(qualification.getVerifiedAt()).isNotNull();

        // Team advances to round 2.
        verify(roundParticipationRepository).save(org.mockito.ArgumentMatchers.argThat(p ->
                p.getRound().getId().equals(round2.getId())
                        && p.getTeam().getId().equals(teamId)
                        && p.getEligibilityStatus() == EligibilityStatus.ELIGIBLE));

        // System audit, not admin audit.
        verify(auditLogService).recordSystemEvent(
                eq("QUALIFICATION_FINALIZED"), eq("ROUND"), eq(round1Id), any());
        // recordAdminEvent must NOT be called for SYSTEM finalization.
        verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());
    }

    @Test
    void qualifyRoundAutomatically_recordsSystemAudit_withAutomaticFlagReplacedBySource() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.ROUND_CLOSED);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of(score(round1, team, 810)));
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of(
                new RoundParticipation(round1, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.empty());
        when(qualificationRepository.findByRoundIdAndTeamId(eq(round1Id), any())).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));

        qualificationService.qualifyRoundAutomatically(round1Id);

        // Audit details must carry finalization_source=SYSTEM (replacing the old 'automatic' flag).
        verify(auditLogService).recordSystemEvent(
                eq("QUALIFICATION_FINALIZED"), eq("ROUND"), eq(round1Id),
                argThat(details -> "SYSTEM".equals(details.get("finalization_source"))));
    }

    // ================================================================ inactive teams

    @Test
    void inactiveTeam_isNotQualifiedAndDoesNotAdvance_evenAboveThreshold() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.ROUND_CLOSED);
        Round round2 = round(UUID.randomUUID(), competition, 2, RoundStatus.READY);

        UUID inactiveTeamId = UUID.randomUUID();
        Team inactiveTeam = team(inactiveTeamId, TeamStatus.INACTIVE);

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1, round2));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id))
                .thenReturn(List.of(score(round1, inactiveTeam, 5000)));
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of(
                new RoundParticipation(round1, inactiveTeam, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.of(round2));

        List<Qualification> result = qualificationService.qualifyRound(round1Id, admin);

        assertThat(result).isEmpty();
        verify(qualificationRepository, never()).save(any(Qualification.class));
        verify(roundParticipationRepository, never()).save(any(RoundParticipation.class));
    }

    // ================================================================ missing scores

    @Test
    void missingScores_countAsZero_andDoNotAdvance() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.ROUND_CLOSED);
        Round round2 = round(UUID.randomUUID(), competition, 2, RoundStatus.READY);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1, round2));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of()); // no score rows
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of(
                new RoundParticipation(round1, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.of(round2));
        when(qualificationRepository.findByRoundIdAndTeamId(round1Id, teamId)).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRound(round1Id, admin);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getCumulativePoints()).isZero();
        assertThat(result.get(0).getQualified()).isFalse();
        assertThat(result.get(0).getRequiredPoints()).isEqualTo(810);
        verify(roundParticipationRepository, never()).save(any(RoundParticipation.class));
    }

    // ================================================================ competition scoping

    @Test
    void scoresAreScopedToCorrectCompetition() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.ROUND_CLOSED);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        // Repository only ever returns rounds for THIS competition; scores are read per round id.
        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of(score(round1, team, 810)));
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of(
                new RoundParticipation(round1, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.empty());
        when(qualificationRepository.findByRoundIdAndTeamId(round1Id, teamId)).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRound(round1Id, admin);

        verify(roundRepository).findByCompetitionIdOrderByRoundNumberAsc(competitionId);
        verify(roundRepository).findByCompetitionIdAndRoundNumber(competitionId, (short) 2);
        verify(roundScoreRepository, never()).findCumulativePointsByActiveTeams(any()); // no cross-competition aggregate
        assertThat(result.get(0).getCumulativePoints()).isEqualTo(810);
    }

    @Test
    void laterRoundsInSameCompetitionAreNotCounted() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.ROUND_CLOSED);
        UUID round2Id = UUID.randomUUID();
        Round round2 = round(round2Id, competition, 2, RoundStatus.READY);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1, round2));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of(score(round1, team, 810)));
        // round 2 score must not leak into round-1 cumulative... round 2 filtered out by round_number <= 1
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of(
                new RoundParticipation(round1, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.of(round2));
        when(qualificationRepository.findByRoundIdAndTeamId(round1Id, teamId)).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round2Id, teamId)).thenReturn(Optional.empty());
        when(roundParticipationRepository.save(any(RoundParticipation.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRound(round1Id, admin);

        assertThat(result.get(0).getCumulativePoints()).isEqualTo(810); // only round 1 counted
        verify(roundScoreRepository, never()).findByRoundIdOrderByTotalPointsDesc(round2Id); // round 2 not scanned
    }

    // ================================================================ repeat execution

    @Test
    void repeatExecution_doesNotDuplicateQualificationOrParticipation() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition, 1, RoundStatus.RESULTS_PUBLISHED);
        UUID round2Id = UUID.randomUUID();
        Round round2 = round(round2Id, competition, 2, RoundStatus.READY);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        // Existing qualification + existing next-round participation (already finalized once).
        Qualification existingQualification = newEntity(Qualification.class);
        ReflectionTestUtils.setField(existingQualification, "id", UUID.randomUUID());
        existingQualification.setRound(round1);
        existingQualification.setTeam(team);
        existingQualification.setCumulativePoints(810);
        existingQualification.setRequiredPoints(810);
        existingQualification.setQualified(true);
        existingQualification.setVerifiedBy(admin);
        existingQualification.setVerifiedAt(Instant.now());
        existingQualification.setCreatedAt(Instant.now());

        RoundParticipation existingParticipation =
                new RoundParticipation(round2, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now());

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1, round2));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of(score(round1, team, 810)));
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of(
                new RoundParticipation(round1, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.of(round2));
        when(qualificationRepository.findByRoundIdAndTeamId(round1Id, teamId)).thenReturn(Optional.of(existingQualification));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round2Id, teamId)).thenReturn(Optional.of(existingParticipation));

        List<Qualification> result = qualificationService.qualifyRound(round1Id, admin);

        assertThat(result).hasSize(1);
        assertThat(result.get(0)).isSameAs(existingQualification);
        verify(qualificationRepository, never()).save(any(Qualification.class));
        verify(roundParticipationRepository, never()).save(any(RoundParticipation.class));
        verifyNoInteractions(auditLogService); // nothing new finalized
    }

    // ================================================================ lifecycle & guards

    @Test
    void round4_isRejected_noFurtherMainQualification() {
        UUID competitionId = UUID.randomUUID();
        UUID round4Id = UUID.randomUUID();
        Round round4 = round(round4Id, competition(competitionId), 4, RoundStatus.ROUND_CLOSED);

        when(roundRepository.findById(round4Id)).thenReturn(Optional.of(round4));

        assertThrows(InvalidStateTransitionException.class, () -> qualificationService.qualifyRound(round4Id, admin));
        verifyNoInteractions(qualificationRepository);
        verifyNoInteractions(roundParticipationRepository);
    }

    @Test
    void activeRound_isRejected() {
        UUID competitionId = UUID.randomUUID();
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition(competitionId), 1, RoundStatus.ACTIVE);

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));

        assertThrows(InvalidStateTransitionException.class, () -> qualificationService.qualifyRound(round1Id, admin));
        verify(qualificationRepository, never()).save(any());
        verify(roundParticipationRepository, never()).save(any());
    }

    @Test
    void inactiveAdmin_isRejected() {
        AdminUser inactiveAdmin = newEntity(AdminUser.class);
        inactiveAdmin.setStatus(AdminUserStatus.INACTIVE);

        assertThrows(ForbiddenOperationException.class,
                () -> qualificationService.qualifyRound(UUID.randomUUID(), inactiveAdmin));
        verifyNoInteractions(roundRepository);
    }

    @Test
    void nullAdmin_isRejected() {
        assertThrows(ForbiddenOperationException.class,
                () -> qualificationService.qualifyRound(UUID.randomUUID(), (AdminUser) null));
        verifyNoInteractions(roundRepository);
    }

    @Test
    void unknownRound_isRejected() {
        UUID roundId = UUID.randomUUID();
        when(roundRepository.findById(roundId)).thenReturn(Optional.empty());

        assertThrows(com.mathverse.common.ResourceNotFoundException.class,
                () -> qualificationService.qualifyRound(roundId, admin));
    }

    @Test
    void missingNextRound_stillFinalizesQualification_noParticipation() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId);
        UUID round3Id = UUID.randomUUID();
        Round round3 = round(round3Id, competition, 3, RoundStatus.ROUND_CLOSED);

        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, TeamStatus.ACTIVE);

        when(roundRepository.findById(round3Id)).thenReturn(Optional.of(round3));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round3));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round3Id)).thenReturn(List.of(score(round3, team, 2430)));
        when(roundParticipationRepository.findByRoundId(round3Id)).thenReturn(List.of(
                new RoundParticipation(round3, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 4)).thenReturn(Optional.empty());
        when(qualificationRepository.findByRoundIdAndTeamId(round3Id, teamId)).thenReturn(Optional.empty());
        when(qualificationRepository.save(any(Qualification.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Qualification> result = qualificationService.qualifyRound(round3Id, admin);

        assertThat(result.get(0).getQualified()).isTrue();
        verify(roundParticipationRepository, never()).save(any(RoundParticipation.class));
    }

    @Test
    void verifyRoundResults_alias_delegatesToQualifyRound() {
        UUID competitionId = UUID.randomUUID();
        UUID round1Id = UUID.randomUUID();
        Round round1 = round(round1Id, competition(competitionId), 1, RoundStatus.ROUND_CLOSED);

        when(roundRepository.findById(round1Id)).thenReturn(Optional.of(round1));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId)).thenReturn(List.of(round1));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round1Id)).thenReturn(List.of());
        when(roundParticipationRepository.findByRoundId(round1Id)).thenReturn(List.of());
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2)).thenReturn(Optional.empty());

        assertThat(qualificationService.verifyRoundResults(round1Id, admin)).isEmpty();
        verify(roundRepository).findById(round1Id);
    }
}
