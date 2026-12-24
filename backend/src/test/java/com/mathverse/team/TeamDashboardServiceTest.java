package com.mathverse.team;

import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.leaderboard.LeaderboardService;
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
import static org.mockito.Mockito.when;

/**
 * Focused unit tests for {@link TeamDashboardService}: server-authoritative
 * state, pause, participation, current-round selection, correct competition,
 * published-only results, per-round + cumulative points, qualification status
 * (QUALIFIED / ELIMINATED / NOT_APPLICABLE; round 4 no further qualification;
 * thresholds preserved 810 / 1620 / 2430), no unpublished exposure.
 */
@ExtendWith(MockitoExtension.class)
class TeamDashboardServiceTest {

    @Mock private TeamCompetitionResolver teamCompetitionResolver;
    @Mock private RoundRepository roundRepository;
    @Mock private RoundParticipationRepository roundParticipationRepository;
    @Mock private RoundScoreRepository roundScoreRepository;
    @Mock private QualificationRepository qualificationRepository;
    @Mock private LeaderboardService leaderboardService;

    @InjectMocks private TeamDashboardService service;

    private UUID teamId;
    private Competition competition;
    private Team team;

    @BeforeEach
    void setUp() {
        teamId = UUID.randomUUID();
        competition = competition(UUID.randomUUID(), "MathVerse Cup");
        team = team(teamId, "Team Alpha", "TEAM-001");
    }

    // ------------------------------------------------------------------ GET /team/state

    @Test
    void state_activeRound_returnsServerTimeDeadlineRemainingParticipationPaused() {
        Round round = round(competition, 1, "Mind Maze", RoundStatus.ACTIVE);
        Instant deadlineAt = Instant.now().plusSeconds(120);
        round.setDeadlineAt(deadlineAt);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round.getId(), teamId))
                .thenReturn(Optional.of(new RoundParticipation(
                        round, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));

        TeamStateView view = service.getState(teamId);

        assertThat(view.serverTime()).isNotNull();
        assertThat(view.round()).isNotNull();
        assertThat(view.round().roundId()).isEqualTo(round.getId());
        assertThat(view.round().roundNumber()).isEqualTo(1);
        assertThat(view.round().name()).isEqualTo("Mind Maze");
        assertThat(view.round().status()).isEqualTo("ACTIVE");
        assertThat(view.round().deadlineAt()).isEqualTo(deadlineAt);
        assertThat(view.round().remainingSeconds()).isPositive();
        assertThat(view.round().remainingSeconds()).isLessThanOrEqualTo(120);
        assertThat(view.participation().status()).isEqualTo("ELIGIBLE");
        assertThat(view.paused()).isFalse();
    }

    @Test
    void state_pausedRound_returnsPreservedRemainingSecondsAndGlobalPaused() {
        Round round = round(competition, 2, "Algebra Arena", RoundStatus.PAUSED);
        round.setRemainingSecondsAtPause(420);
        competition.setGlobalPaused(true);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round));
        // No participation row -> NOT_PARTICIPATING, never invented eligibility.

        TeamStateView view = service.getState(teamId);

        assertThat(view.round().status()).isEqualTo("PAUSED");
        assertThat(view.round().remainingSeconds()).isEqualTo(420);
        assertThat(view.round().roundId()).isNull();
        assertThat(view.participation().status()).isEqualTo("NOT_PARTICIPATING");
        assertThat(view.paused()).isTrue();
    }

    @Test
    void state_eliminatedInRound3_returnsEliminationNotNextRoundWaiting() {
        // R1/R2 qualified, R3 eliminated, R4 ready for other teams; this team
        // has NO participation row in R4. Elimination must come from persisted
        // Qualification records, not frontend inference or a waiting message.
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.RESULTS_PUBLISHED);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.RESULTS_PUBLISHED);
        Round round4 = round(competition, 4, "Data Detectives", RoundStatus.READY);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3, round4));
        when(qualificationRepository.findByRoundIdAndTeamId(round3.getId(), teamId))
                .thenReturn(Optional.of(qualification(round3, team, 2400, 2430, false)));
        // No R4 participation; no R4 qualification.

        TeamStateView view = service.getState(teamId);

        assertThat(view.round()).isNotNull();
        assertThat(view.round().roundNumber()).isEqualTo(4); // shared current round
        assertThat(view.round().status()).isEqualTo("READY");
        assertThat(view.participation()).isNotNull();
        assertThat(view.participation().status()).isEqualTo("ELIMINATED");
        assertThat(view.participation().eliminatedAtRoundNumber()).isEqualTo(3);
        assertThat(view.participation().eliminatedAtRoundName()).isEqualTo("Number Quest");
        assertThat(view.participation().cumulativePoints()).isEqualTo(2400);
        assertThat(view.participation().requiredPoints()).isEqualTo(2430);
    }

    @Test
    void state_eliminatedInRound3_whenRound3PublishedCurrent_overridesStaleEligibleParticipation() {
        // round_participation is not reset to ELIMINATED after evaluation; the
        // persisted Qualification record decides whether this team advanced.
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.RESULTS_PUBLISHED);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.RESULTS_PUBLISHED);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round3.getId(), teamId))
                .thenReturn(Optional.of(participation(round3, EligibilityStatus.ELIGIBLE)));
        when(qualificationRepository.findByRoundIdAndTeamId(round3.getId(), teamId))
                .thenReturn(Optional.of(qualification(round3, team, 2400, 2430, false)));

        TeamStateView view = service.getState(teamId);

        assertThat(view.participation().status()).isEqualTo("ELIMINATED");
        assertThat(view.participation().eliminatedAtRoundNumber()).isEqualTo(3);
    }

    @Test
    void state_eliminatedInRound1_returnsEliminationNotNextRoundWaiting() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.READY);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.READY);
        Round round4 = round(competition, 4, "Data Detectives", RoundStatus.READY);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3, round4));
        when(qualificationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(qualification(round1, team, 500, 810, false)));

        TeamStateView view = service.getState(teamId);

        assertThat(view.participation().status()).isEqualTo("ELIMINATED");
        assertThat(view.participation().eliminatedAtRoundNumber()).isEqualTo(1);
        assertThat(view.participation().eliminatedAtRoundName()).isEqualTo("Mind Maze");
    }

    @Test
    void state_eliminatedInRound2_returnsEliminationNotNextRoundWaiting() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.RESULTS_PUBLISHED);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.READY);
        Round round4 = round(competition, 4, "Data Detectives", RoundStatus.READY);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3, round4));
        when(qualificationRepository.findByRoundIdAndTeamId(round2.getId(), teamId))
                .thenReturn(Optional.of(qualification(round2, team, 1500, 1620, false)));

        TeamStateView view = service.getState(teamId);

        assertThat(view.participation().status()).isEqualTo("ELIMINATED");
        assertThat(view.participation().eliminatedAtRoundNumber()).isEqualTo(2);
    }

    @Test
    void state_eliminatedTeam_alsoSeesEliminationWhenCompetitionCompleted() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.RESULTS_PUBLISHED);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.RESULTS_PUBLISHED);
        Round round4 = round(competition, 4, "Data Detectives", RoundStatus.RESULTS_PUBLISHED);
        competition.setStatus(CompetitionStatus.COMPLETED);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3, round4));
        when(qualificationRepository.findByRoundIdAndTeamId(round3.getId(), teamId))
                .thenReturn(Optional.of(qualification(round3, team, 2400, 2430, false)));
        // R4 published for other teams; no participation/qualification for this team.

        TeamStateView view = service.getState(teamId);

        assertThat(view.competitionStatus()).isEqualTo("COMPLETED");
        assertThat(view.participation().status()).isEqualTo("ELIMINATED");
        assertThat(view.participation().eliminatedAtRoundNumber()).isEqualTo(3);
    }

    @Test
    void state_eliminatedTeamStillSeesOwnParticipationStatus() {
        Round round = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round.getId(), teamId))
                .thenReturn(Optional.of(new RoundParticipation(
                        round, team, EligibilityStatus.ELIMINATED, Instant.now(), Instant.now())));

        TeamStateView view = service.getState(teamId);

        assertThat(view.participation().status()).isEqualTo("ELIMINATED");
    }

    @Test
    void state_picksEarliestUnpublishedRound_whenNoActiveRound() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.READY);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.READY);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round2.getId(), teamId))
                .thenReturn(Optional.of(new RoundParticipation(
                        round2, team, EligibilityStatus.ELIGIBLE, Instant.now(), Instant.now())));

        TeamStateView view = service.getState(teamId);

        assertThat(view.round().roundNumber()).isEqualTo(2);
        assertThat(view.round().name()).isEqualTo("Algebra Arena");
        assertThat(view.round().status()).isEqualTo("READY");
        assertThat(view.round().remainingSeconds()).isZero();
        assertThat(view.round().roundId()).isNull();
    }

    @Test
    void state_noApplicableRound_returnsNullRoundIdSafely() {
        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of());

        TeamStateView view = service.getState(teamId);

        assertThat(view.round()).isNull();
        assertThat(view.participation().status()).isEqualTo("NOT_PARTICIPATING");
    }

    // ------------------------------------------------------------------ GET /team/results

    @Test
    void results_returnsOnlyPublishedOwnRoundTotals_cumulativePoints_qualification() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.RESULTS_PUBLISHED);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.RESULTS_PUBLISHED);
        Round round4 = round(competition, 4, "Data Detectives", RoundStatus.RESULTS_PUBLISHED);

        Qualification qualified = qualification(round1, team, 950, 810, true);
        Qualification eliminated = qualification(round2, team, 1350, 1620, false);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3, round4));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(participation(round1, EligibilityStatus.ELIGIBLE)));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round2.getId(), teamId))
                .thenReturn(Optional.of(participation(round2, EligibilityStatus.ELIMINATED)));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round3.getId(), teamId))
                .thenReturn(Optional.empty());
        when(roundParticipationRepository.findByRoundIdAndTeamId(round4.getId(), teamId))
                .thenReturn(Optional.empty());
        when(roundScoreRepository.findByTeamId(teamId)).thenReturn(List.of(
                score(round1, team, 950),
                score(round2, team, 400),
                score(round3, team, 999),   // no participation row: unplayed round hidden
                score(round4, team, 500))); // no participation row: unplayed round hidden
        when(qualificationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(qualified));
        when(qualificationRepository.findByRoundIdAndTeamId(round2.getId(), teamId))
                .thenReturn(Optional.of(eliminated));

        List<TeamRoundResultView> results = service.getResults(teamId);

        assertThat(results).hasSize(2);

        TeamRoundResultView first = results.get(0);
        assertThat(first.roundId()).isEqualTo(round1.getId());
        assertThat(first.roundNumber()).isEqualTo(1);
        assertThat(first.status()).isEqualTo("RESULTS_PUBLISHED");
        assertThat(first.totalPoints()).isEqualTo(950);
        assertThat(first.cumulativePoints()).isEqualTo(950);
        assertThat(first.qualification().status()).isEqualTo("QUALIFIED");
        assertThat(first.qualification().threshold()).isEqualTo(810);

        TeamRoundResultView second = results.get(1);
        assertThat(second.roundNumber()).isEqualTo(2);
        assertThat(second.totalPoints()).isEqualTo(400);
        assertThat(second.cumulativePoints()).isEqualTo(1350);
        assertThat(second.qualification().status()).isEqualTo("ELIMINATED");
        assertThat(second.qualification().threshold()).isEqualTo(1620);
    }

    @Test
    void results_round4Published_hasNoFurtherMainQualification_cumulativeIncludesAllPublished() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.RESULTS_PUBLISHED);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.RESULTS_PUBLISHED);
        Round round4 = round(competition, 4, "Data Detectives", RoundStatus.RESULTS_PUBLISHED);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3, round4));
        for (Round round : List.of(round1, round2, round3, round4)) {
            when(roundParticipationRepository.findByRoundIdAndTeamId(round.getId(), teamId))
                    .thenReturn(Optional.of(participation(round, EligibilityStatus.ELIGIBLE)));
        }
        when(roundScoreRepository.findByTeamId(teamId)).thenReturn(List.of(
                score(round1, team, 950),
                score(round2, team, 750),
                score(round3, team, 900),
                score(round4, team, 700)));
        // Qualification for rounds 1-3 exists; round 4 has none.
        when(qualificationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(qualification(round1, team, 950, 810, true)));
        when(qualificationRepository.findByRoundIdAndTeamId(round2.getId(), teamId))
                .thenReturn(Optional.of(qualification(round2, team, 1700, 1620, true)));
        when(qualificationRepository.findByRoundIdAndTeamId(round3.getId(), teamId))
                .thenReturn(Optional.of(qualification(round3, team, 2600, 2430, true)));

        List<TeamRoundResultView> results = service.getResults(teamId);

        assertThat(results).hasSize(4);
        assertThat(results.get(3).roundNumber()).isEqualTo(4);
        assertThat(results.get(3).totalPoints()).isEqualTo(700);
        assertThat(results.get(3).cumulativePoints()).isEqualTo(3300);
        assertThat(results.get(3).qualification().status()).isEqualTo("NOT_APPLICABLE");
        assertThat(results.get(3).qualification().threshold()).isNull();
    }

    @Test
    void results_excludesScoresFromOtherCompetitions() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Competition otherCompetition = competition(UUID.randomUUID(), "Other Cup");
        Round otherRound = round(otherCompetition, 1, "Other Round", RoundStatus.RESULTS_PUBLISHED);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(participation(round1, EligibilityStatus.ELIGIBLE)));
        when(roundScoreRepository.findByTeamId(teamId)).thenReturn(List.of(
                score(round1, team, 100),
                score(otherRound, team, 900)));
        // Qualification for round1 not required for this test; absence yields NOT_APPLICABLE.

        List<TeamRoundResultView> results = service.getResults(teamId);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).totalPoints()).isEqualTo(100);
        assertThat(results.get(0).cumulativePoints()).isEqualTo(100);
    }

    @Test
    void results_noPublishedRounds_returnsEmpty() {
        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round(competition, 1, "Mind Maze", RoundStatus.ACTIVE)));
        when(roundScoreRepository.findByTeamId(teamId)).thenReturn(List.of());

        assertThat(service.getResults(teamId)).isEmpty();
    }

    @Test
    void results_eliminatedAfterRound1_hidesEveryUnplayedRoundEvenIfPublishedOrScored() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.RESULTS_PUBLISHED);
        Round round3 = round(competition, 3, "Number Quest", RoundStatus.RESULTS_PUBLISHED);
        Round round4 = round(competition, 4, "Data Detectives", RoundStatus.RESULTS_PUBLISHED);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2, round3, round4));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(participation(round1, EligibilityStatus.ELIMINATED)));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round2.getId(), teamId))
                .thenReturn(Optional.empty());
        when(roundParticipationRepository.findByRoundIdAndTeamId(round3.getId(), teamId))
                .thenReturn(Optional.empty());
        when(roundParticipationRepository.findByRoundIdAndTeamId(round4.getId(), teamId))
                .thenReturn(Optional.empty());
        when(roundScoreRepository.findByTeamId(teamId)).thenReturn(List.of(
                score(round1, team, 500), score(round2, team, 1200), score(round3, team, 600)));
        when(qualificationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(qualification(round1, team, 500, 810, false)));

        List<TeamRoundResultView> results = service.getResults(teamId);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).roundNumber()).isEqualTo(1);
        assertThat(results.get(0).totalPoints()).isEqualTo(500);
        assertThat(results.get(0).cumulativePoints()).isEqualTo(500);
        assertThat(results.get(0).qualification().status()).isEqualTo("ELIMINATED");
    }

    @Test
    void results_playedRoundWithZeroPoints_remainsVisible() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);

        stubActiveTeamAndCompetition();
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(participation(round1, EligibilityStatus.ELIMINATED)));
        when(roundScoreRepository.findByTeamId(teamId)).thenReturn(List.of(score(round1, team, 0)));
        when(qualificationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(qualification(round1, team, 0, 810, false)));

        List<TeamRoundResultView> results = service.getResults(teamId);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).totalPoints()).isZero();
        assertThat(results.get(0).cumulativePoints()).isZero();
        assertThat(results.get(0).qualification().status()).isEqualTo("ELIMINATED");
    }

    // ------------------------------------------------------------------ current competition + dashboard

    @Test
    void currentCompetition_returnsOwnCompetitionDiscovery() {
        stubActiveTeamAndCompetition();
        competition.setStatus(CompetitionStatus.ACTIVE);
        competition.setGlobalPaused(true);

        CurrentCompetitionView view = service.getCurrentCompetition(teamId);

        assertThat(view.competitionId()).isEqualTo(competition.getId());
        assertThat(view.name()).isEqualTo("MathVerse Cup");
        assertThat(view.status()).isEqualTo("ACTIVE");
        assertThat(view.paused()).isTrue();
    }

    @Test
    void dashboard_aggregatesOwnStateResultsCumulativeQualificationLeaderboardPublicOnly() {
        Round round1 = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round round2 = round(competition, 2, "Algebra Arena", RoundStatus.READY);

        stubActiveTeamAndCompetition();
        // getState reads rounds.
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId()))
                .thenReturn(List.of(round1, round2));
        // getResults reads rounds (fresh query) + own scores + qualification.
        when(roundParticipationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(participation(round1, EligibilityStatus.ELIGIBLE)));
        when(roundParticipationRepository.findByRoundIdAndTeamId(round2.getId(), teamId))
                .thenReturn(Optional.of(participation(round2, EligibilityStatus.ELIGIBLE)));
        when(roundScoreRepository.findByTeamId(teamId)).thenReturn(List.of(score(round1, team, 950)));
        when(qualificationRepository.findByRoundIdAndTeamId(round1.getId(), teamId))
                .thenReturn(Optional.of(qualification(round1, team, 950, 810, true)));
        when(leaderboardService.getLeaderboardForTeam(teamId, competition.getId()))
                .thenReturn(List.of(new com.mathverse.leaderboard.LeaderboardEntry(
                        teamId, "Team Alpha", 950, 1)));

        TeamDashboardView view = service.getDashboard(teamId);

        assertThat(view.team().teamId()).isEqualTo(teamId);
        assertThat(view.team().teamName()).isEqualTo("Team Alpha");
        assertThat(view.team().loginId()).isEqualTo("TEAM-001");
        assertThat(view.competition().competitionId()).isEqualTo(competition.getId());
        assertThat(view.competition().name()).isEqualTo("MathVerse Cup");
        assertThat(view.competition().paused()).isFalse();
        assertThat(view.state()).isNotNull();
        assertThat(view.results()).hasSize(1);
        assertThat(view.cumulativePoints()).isEqualTo(950);
        assertThat(view.qualification().status()).isEqualTo("QUALIFIED");
        assertThat(view.qualification().threshold()).isEqualTo(810);
        assertThat(view.leaderboard()).hasSize(1);
    }

    // ------------------------------------------------------------------ helpers

    private void stubActiveTeamAndCompetition() {
        when(teamCompetitionResolver.requireActiveTeam(teamId)).thenReturn(team);
        when(teamCompetitionResolver.resolveCurrentCompetition(teamId)).thenReturn(competition);
    }

    private static Competition competition(UUID id, String name) {
        Competition competition = org.springframework.beans.BeanUtils.instantiateClass(Competition.class);
        ReflectionTestUtils.setField(competition, "id", id);
        competition.setName(name);
        competition.setStatus(CompetitionStatus.ACTIVE);
        competition.setGlobalPaused(false);
        return competition;
    }

    private static Team team(UUID id, String name, String loginId) {
        Team team = org.springframework.beans.BeanUtils.instantiateClass(Team.class);
        ReflectionTestUtils.setField(team, "id", id);
        team.setTeamName(name);
        team.setTeamLoginId(loginId);
        team.setStatus(TeamStatus.ACTIVE);
        return team;
    }

    private static Round round(Competition competition, int number, String name, RoundStatus status) {
        Round round = org.springframework.beans.BeanUtils.instantiateClass(Round.class);
        ReflectionTestUtils.setField(round, "id", UUID.randomUUID());
        round.setCompetition(competition);
        round.setRoundNumber((short) number);
        round.setRoundName(name);
        round.setDurationSeconds(900);
        round.setStatus(status);
        return round;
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

    private RoundParticipation participation(Round round, EligibilityStatus status) {
        return new RoundParticipation(round, team, status, Instant.now(), Instant.now());
    }

    private static Qualification qualification(
            Round round, Team team, int cumulativePoints, int requiredPoints, boolean qualified) {
        Qualification qualification = org.springframework.beans.BeanUtils.instantiateClass(Qualification.class);
        qualification.setRound(round);
        qualification.setTeam(team);
        qualification.setCumulativePoints(cumulativePoints);
        qualification.setRequiredPoints(requiredPoints);
        qualification.setQualified(qualified);
        qualification.setVerifiedAt(Instant.now());
        qualification.setCreatedAt(Instant.now());
        return qualification;
    }
}

