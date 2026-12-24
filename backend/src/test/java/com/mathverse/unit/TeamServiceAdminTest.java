package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.team.Team;
import com.mathverse.team.TeamDto;
import com.mathverse.team.TeamListResponse;
import com.mathverse.team.TeamMemberRepository;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamService;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.mathverse.common.InvalidRequestException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamServiceAdminTest {

    private static final Instant FIXED_NOW = Instant.parse("2027-01-10T09:00:00Z");

    @Mock
    private TeamRepository teamRepository;
    @Mock
    private TeamMemberRepository teamMemberRepository;
    @Mock
    private AuditLogService auditLogService;

    private TeamService teamService;
    private AdminUser activeAdmin;

    @BeforeEach
    void setUp() {
        teamService = new TeamService(
                teamRepository,
                teamMemberRepository,
                new BCryptPasswordEncoder(),
                auditLogService,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
        activeAdmin = mock(AdminUser.class);
        lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
    }

    @Test
    void getTeams_returnsPagedContentWithStableSort() {
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(UUID.randomUUID());
        when(team.getTeamLoginId()).thenReturn("TEAM-001");
        when(team.getTeamName()).thenReturn("Euler Squad");
        when(team.getRegistrationReference()).thenReturn(null);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(team.getCreatedAt()).thenReturn(FIXED_NOW);
        when(team.getUpdatedAt()).thenReturn(FIXED_NOW);
        when(teamMemberRepository.findByTeamIdIn(any())).thenReturn(List.of());
        Page<Team> page = new PageImpl<>(List.of(team), PageRequest.of(0, 50, Sort.by(Sort.Direction.ASC, "teamLoginId")), 1);
        when(teamRepository.findAll(any(Pageable.class))).thenReturn(page);

        TeamListResponse response = teamService.getTeams(0, 50, null, null, "teamLoginId", null, activeAdmin);

        assertThat(response.content()).hasSize(1);
        TeamDto first = response.content().get(0);
        assertThat(first.teamLoginId()).isEqualTo("TEAM-001");
        assertThat(first.memberCount()).isEqualTo(0);
        assertThat(response.page().totalElements()).isEqualTo(1);
        assertThat(response.page().number()).isEqualTo(0);
        assertThat(response.page().size()).isEqualTo(50);
    }

    @Test
    void getTeams_usesDefaultPageSizeWhenInvalid() {
        Page<Team> page = new PageImpl<>(List.of(), PageRequest.of(0, 50, Sort.by(Sort.Direction.ASC, "teamLoginId")), 0);
        when(teamRepository.findAll(any(Pageable.class))).thenReturn(page);

        TeamListResponse response = teamService.getTeams(0, 0, null, null, null, null, activeAdmin);

        assertThat(response.page().size()).isEqualTo(50);
    }

    @Test
    void getTeams_searchesByLoginOrName() {
        Page<Team> page = new PageImpl<>(List.of(), PageRequest.of(0, 50, Sort.by(Sort.Direction.ASC, "teamLoginId")), 0);
        when(teamRepository.searchByLoginOrName(eq("euler"), any(Pageable.class))).thenReturn(page);

        TeamListResponse response = teamService.getTeams(0, 50, "euler", null, null, null, activeAdmin);

        assertThat(response.content()).isEmpty();
        verify(teamRepository).searchByLoginOrName(eq("euler"), any(Pageable.class));
    }

    @Test
    void getTeams_filtersByStatus() {
        Page<Team> page = new PageImpl<>(List.of(), PageRequest.of(0, 50, Sort.by(Sort.Direction.ASC, "teamLoginId")), 0);
        when(teamRepository.findByStatus(eq(TeamStatus.ACTIVE), any(Pageable.class))).thenReturn(page);

        TeamListResponse response = teamService.getTeams(0, 50, null, "ACTIVE", null, null, activeAdmin);

        assertThat(response.content()).isEmpty();
        verify(teamRepository).findByStatus(eq(TeamStatus.ACTIVE), any(Pageable.class));
    }

    @Test
    void getTeams_combinesSearchAndStatus() {
        Page<Team> page = new PageImpl<>(List.of(), PageRequest.of(0, 50, Sort.by(Sort.Direction.ASC, "teamLoginId")), 0);
        when(teamRepository.searchByLoginOrNameAndStatus(eq("euler"), eq(TeamStatus.ACTIVE), any(Pageable.class)))
                .thenReturn(page);

        TeamListResponse response = teamService.getTeams(0, 50, "euler", "ACTIVE", null, null, activeAdmin);

        assertThat(response.content()).isEmpty();
        verify(teamRepository).searchByLoginOrNameAndStatus(
                eq("euler"), eq(TeamStatus.ACTIVE), any(Pageable.class));
    }

    @Test
    void getTeams_clampsPageSizeToMaximumOfOneHundred() {
        Page<Team> page = new PageImpl<>(List.of(), PageRequest.of(0, 100), 0);
        when(teamRepository.findAll(any(Pageable.class))).thenReturn(page);

        teamService.getTeams(0, 500, null, null, null, null, activeAdmin);

        org.mockito.ArgumentCaptor<Pageable> captor =
                org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(teamRepository).findAll(captor.capture());
        assertThat(captor.getValue().getPageSize()).isEqualTo(100);
    }

    @Test
    void getTeams_rejectsInvalidStatusFilter() {
        assertThatThrownBy(() -> teamService.getTeams(0, 50, null, "INVALID", null, null, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void getTeams_rejectsInvalidSortField() {
        assertThatThrownBy(() -> teamService.getTeams(0, 50, null, null, "password", null, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void getTeam_whenMissing_returnsNotFoundApiProblem() {
        UUID teamId = UUID.randomUUID();
        when(teamRepository.findById(teamId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> teamService.getTeam(teamId))
                .isInstanceOf(com.mathverse.common.ResourceNotFoundException.class);
    }

    @Test
    void updateTeamStatus_rejectsNullStatusAsBadRequest() {
        assertThatThrownBy(() -> teamService.updateTeamStatus(
                UUID.randomUUID(), null, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void updateTeamStatus_sameStatus_doesNotSaveOrAudit() {
        Team team = mock(Team.class);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(any(UUID.class))).thenReturn(Optional.of(team));

        Team result = teamService.updateTeamStatus(UUID.randomUUID(), TeamStatus.ACTIVE, activeAdmin);

        assertThat(result).isSameAs(team);
        verify(teamRepository, never()).save(any(Team.class));
        verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());
    }

    @Test
    void updateTeamStatus_changeAuditsPreviousAndNewStatus() {
        UUID teamId = UUID.randomUUID();
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(teamRepository.save(any(Team.class))).thenReturn(team);

        teamService.updateTeamStatus(teamId, TeamStatus.INACTIVE, activeAdmin);

        verify(team).setStatus(TeamStatus.INACTIVE);
        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin),
                eq("TEAM_STATUS_UPDATED"),
                eq("TEAM"),
                eq(teamId),
                eq(Map.of("previous_status", "ACTIVE", "new_status", "INACTIVE"))
        );
    }
}
