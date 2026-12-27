package com.mathverse.unit;

import com.mathverse.admin.AdminMonitoringResponse;
import com.mathverse.admin.AdminService;
import com.mathverse.audit.AuditLogService;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    @Mock
    private AuditLogService auditLogService;
    @Mock
    private CompetitionRepository competitionRepository;
    @Mock
    private RoundRepository roundRepository;
    @Mock
    private TeamRepository teamRepository;
    @Mock
    private SubmissionRepository submissionRepository;

    private AdminService adminService;

    private AdminService service() {
        if (adminService == null) {
            adminService = new AdminService(
                    auditLogService,
                    competitionRepository,
                    roundRepository,
                    teamRepository,
                    submissionRepository
            );
        }
        return adminService;
    }

    @Test
    void getMonitoringSnapshot_noCompetition_returnsEmptySnapshotInsteadOf404() {
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.empty());

        AdminMonitoringResponse result = service().getMonitoringSnapshot();

        assertThat(result.competitionId()).isNull();
        assertThat(result.competitionName()).isNull();
        assertThat(result.competitionStatus()).isNull();
        assertThat(result.globalPaused()).isFalse();
        assertThat(result.currentRound()).isNull();
        assertThat(result.participatingTeamCount()).isZero();
        assertThat(result.submissionCount()).isZero();
        assertThat(result.pendingVerificationCount()).isZero();
        assertThat(result.healthIndicators()).isEmpty();

        // No downstream repositories should be touched when there is no competition.
        verifyNoInteractions(roundRepository, teamRepository, submissionRepository);
    }

    @Test
    void getMonitoringSnapshot_competitionExists_returnsNormalSnapshot() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        lenient().when(competition.getId()).thenReturn(compId);
        lenient().when(competition.getName()).thenReturn("Test Cup");
        lenient().when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        lenient().when(competition.getGlobalPaused()).thenReturn(false);
        when(competitionRepository.findFirstByOrderByCreatedAtDesc())
                .thenReturn(Optional.of(competition));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(compId))
                .thenReturn(List.of());
        when(teamRepository.findActiveTeamsForCompetition(compId))
                .thenReturn(List.of());

        AdminMonitoringResponse result = service().getMonitoringSnapshot();

        assertThat(result.competitionId()).isEqualTo(compId.toString());
        assertThat(result.competitionName()).isEqualTo("Test Cup");
        assertThat(result.competitionStatus()).isEqualTo("ACTIVE");
        assertThat(result.globalPaused()).isFalse();
        assertThat(result.currentRound()).isNull();
        assertThat(result.participatingTeamCount()).isZero();
        assertThat(result.submissionCount()).isZero();
        assertThat(result.pendingVerificationCount()).isZero();
        assertThat(result.healthIndicators())
                .containsExactly(new AdminMonitoringResponse.AdminHealthIndicator("ROUND_CLOSURE", "HEALTHY"));
    }

    @Test
    void getMonitoringSnapshot_competitionWithActiveRound_returnsRoundView() {
        UUID compId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        lenient().when(competition.getId()).thenReturn(compId);
        lenient().when(competition.getName()).thenReturn("Active Cup");
        lenient().when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        lenient().when(competition.getGlobalPaused()).thenReturn(false);
        when(competitionRepository.findFirstByOrderByCreatedAtDesc())
                .thenReturn(Optional.of(competition));

        Round round = mock(Round.class);
        lenient().when(round.getId()).thenReturn(roundId);
        lenient().when(round.getRoundName()).thenReturn("Round 1");
        lenient().when(round.getRoundNumber()).thenReturn((short) 1);
        lenient().when(round.getStatus()).thenReturn(RoundStatus.ACTIVE);
        lenient().when(round.getDeadlineAt()).thenReturn(Instant.parse("2027-01-15T10:00:00Z"));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(compId))
                .thenReturn(List.of(round));
        when(teamRepository.findActiveTeamsForCompetition(compId))
                .thenReturn(List.of(mock(Team.class)));
        when(submissionRepository.findByRoundId(roundId))
                .thenReturn(List.of(mock(Submission.class)));

        AdminMonitoringResponse result = service().getMonitoringSnapshot();

        assertThat(result.competitionId()).isEqualTo(compId.toString());
        assertThat(result.competitionName()).isEqualTo("Active Cup");
        assertThat(result.currentRound()).isNotNull();
        assertThat(result.currentRound().roundId()).isEqualTo(roundId);
        assertThat(result.currentRound().roundNumber()).isEqualTo((short) 1);
        assertThat(result.currentRound().status()).isEqualTo("ACTIVE");
        assertThat(result.participatingTeamCount()).isEqualTo(1L);
        assertThat(result.submissionCount()).isEqualTo(1L);
        assertThat(result.healthIndicators())
                .containsExactly(new AdminMonitoringResponse.AdminHealthIndicator("ROUND_CLOSURE", "HEALTHY"));
    }
}
