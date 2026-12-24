package com.mathverse.integration;

import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.team.Team;
import com.mathverse.team.TeamStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-PostgreSQL verification of team→competition discovery query.
 * Transactional rollback; random UUIDs; no append-only records; no cleanup
 * that would disable triggers. Gated on {@code TEST_DB_PASSWORD}.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@Transactional
class TeamCompetitionResolverIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    @Autowired private RoundParticipationRepository roundParticipationRepository;

    @PersistenceContext private EntityManager entityManager;

    @Test
    void findCompetitionIdsByTeamId_returnsOnlyThatTeamsCompetitions() {
        Instant now = Instant.now();
        UUID marker = UUID.randomUUID();

        Competition competitionA = competition("TeamCompetitionResolverIT A " + marker);
        Competition competitionB = competition("TeamCompetitionResolverIT B " + marker);
        Competition competitionC = competition("TeamCompetitionResolverIT C " + marker);
        entityManager.persist(competitionA);
        entityManager.persist(competitionB);
        entityManager.persist(competitionC);

        Team team = team("team-competition-resolver-" + marker, now);
        Team otherTeam = team("team-competition-resolver-other-" + marker, now);
        entityManager.persist(team);
        entityManager.persist(otherTeam);

        Round roundA = round(competitionA, (short) 1, now);
        Round roundA2 = round(competitionA, (short) 2, now);
        Round roundB = round(competitionB, (short) 1, now);
        Round roundC = round(competitionC, (short) 1, now);
        entityManager.persist(roundA);
        entityManager.persist(roundA2);
        entityManager.persist(roundB);
        entityManager.persist(roundC);

        entityManager.persist(new RoundParticipation(roundA, team, EligibilityStatus.ELIGIBLE, now, now));
        entityManager.persist(new RoundParticipation(roundA2, team, EligibilityStatus.ELIMINATED, now, now));
        entityManager.persist(new RoundParticipation(roundB, team, EligibilityStatus.ELIGIBLE, now, now));
        entityManager.persist(new RoundParticipation(roundC, otherTeam, EligibilityStatus.ELIGIBLE, now, now));
        entityManager.flush();

        List<UUID> ids = roundParticipationRepository.findCompetitionIdsByTeamId(team.getId());

        assertThat(ids).containsExactlyInAnyOrder(competitionA.getId(), competitionB.getId());
        assertThat(ids).doesNotContain(competitionC.getId());
    }

    private static Competition competition(String name) {
        Competition competition = BeanUtils.instantiateClass(Competition.class);
        competition.setName(name);
        competition.setStatus(CompetitionStatus.ACTIVE);
        competition.setCreatedAt(Instant.now());
        competition.setUpdatedAt(Instant.now());
        competition.setGlobalPaused(false);
        return competition;
    }

    private static Team team(String loginId, Instant now) {
        Team team = BeanUtils.instantiateClass(Team.class);
        team.setTeamLoginId(loginId);
        team.setTeamName("Team " + loginId);
        team.setRegistrationReference("reg-" + loginId);
        team.setPasswordHash("not-a-real-password-hash");
        team.setStatus(TeamStatus.ACTIVE);
        team.setCreatedAt(now);
        team.setUpdatedAt(now);
        return team;
    }

    private static Round round(Competition competition, short roundNumber, Instant now) {
        Round round = BeanUtils.instantiateClass(Round.class);
        round.setCompetition(competition);
        round.setRoundNumber(roundNumber);
        round.setRoundName("Round " + roundNumber);
        // Exact mandated durations: R1=900s, R2=1500s, R3=1500s, R4=900s.
        round.setDurationSeconds(roundNumber == 2 || roundNumber == 3 ? 1500 : 900);
        round.setStatus(RoundStatus.READY);
        round.setCreatedAt(now);
        round.setUpdatedAt(now);
        return round;
    }
}
