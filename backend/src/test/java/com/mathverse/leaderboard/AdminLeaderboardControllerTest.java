package com.mathverse.leaderboard;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminLeaderboardController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class AdminLeaderboardControllerTest {

    @Autowired MockMvc mockMvc;
    @MockitoBean AdminLeaderboardService adminLeaderboardService;
    @MockitoBean AdminUserRepository adminUserRepository;

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void activeAdminReceivesRankScoreAndQualificationProjection() throws Exception {
        AuthPrincipal principal = activeAdmin();
        UUID teamId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        when(adminLeaderboardService.getAdminLeaderboard(competitionId)).thenReturn(List.of(
                new AdminLeaderboardEntry(teamId, "Team A", 2430, 1, "QUALIFIED", 2430, true)
        ));

        mockMvc.perform(get("/api/v1/admin/leaderboard")
                        .param("competitionId", competitionId.toString())
                        .with(authentication(authToken(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].teamId").value(teamId.toString()))
                .andExpect(jsonPath("$[0].teamName").value("Team A"))
                .andExpect(jsonPath("$[0].cumulativePoints").value(2430))
                .andExpect(jsonPath("$[0].rank").value(1))
                .andExpect(jsonPath("$[0].qualificationStatus").value("QUALIFIED"))
                .andExpect(jsonPath("$[0].qualificationThreshold").value(2430))
                .andExpect(jsonPath("$[0].superOverWinner").value(true));
        verify(adminLeaderboardService).getAdminLeaderboard(competitionId);
    }

    @Test
    void inactiveAdminCannotReadLeaderboard() throws Exception {
        AuthPrincipal principal = activeAdmin();
        AdminUser inactive = org.mockito.Mockito.mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(inactive));
        // Replace the active stub installed by activeAdmin with an inactive admin.
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(inactive));

        mockMvc.perform(get("/api/v1/admin/leaderboard").with(authentication(authToken(principal))))
                .andExpect(status().isForbidden());
        verify(adminLeaderboardService, never()).getAdminLeaderboard(null);
    }

    @Test
    void teamRoleCannotReadAdminLeaderboard() throws Exception {
        AuthPrincipal team = new AuthPrincipal(UUID.randomUUID(), "team", "Team", AuthPrincipal.Role.TEAM);
        mockMvc.perform(get("/api/v1/admin/leaderboard")
                        .with(authentication(new UsernamePasswordAuthenticationToken(
                                team, null, List.of(new SimpleGrantedAuthority(team.authority()))))))
                .andExpect(status().isForbidden());
        verify(adminLeaderboardService, never()).getAdminLeaderboard(null);
    }

    private AuthPrincipal activeAdmin() {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin", "Admin", AuthPrincipal.Role.ADMIN);
        AdminUser admin = org.mockito.Mockito.mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(admin));
        return principal;
    }

    private UsernamePasswordAuthenticationToken authToken(AuthPrincipal principal) {
        return new UsernamePasswordAuthenticationToken(principal, null,
                List.of(new SimpleGrantedAuthority(principal.authority())));
    }
}
