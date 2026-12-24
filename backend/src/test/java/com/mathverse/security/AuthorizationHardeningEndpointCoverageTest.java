package com.mathverse.security;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/**
 * Phase 6: every implemented Admin and Team endpoint is denied without authentication,
 * denied for the wrong role, and denied for an inactive/missing account. This test
 * verifies rejection boundaries only; contract success shapes are covered elsewhere.
 */
@WebMvcTest(excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class AuthorizationHardeningEndpointCoverageTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;
    @MockitoBean com.mathverse.results.AdminResultsService adminResultsService;
    @MockitoBean com.mathverse.question.QuestionImportService questionImportService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.mathverse.admin.AdminService adminService;


    @Autowired private MockMvc mockMvc;

    @MockitoBean private com.mathverse.auth.AuthService authService;
    @MockitoBean private com.mathverse.auth.AuthSessionService authSessionService;
    @MockitoBean private AdminUserRepository adminUserRepository;
    @MockitoBean private com.mathverse.team.TeamRepository teamRepository;
    @MockitoBean private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;
    @MockitoBean private com.mathverse.team.TeamService teamService;
    @MockitoBean private com.mathverse.team.TeamImportService teamImportService;
    @MockitoBean private com.mathverse.competition.CompetitionService competitionService;
    @MockitoBean private com.mathverse.competition.CompetitionRepository competitionRepository;
    @MockitoBean private com.mathverse.round.RoundService roundService;
    @MockitoBean private com.mathverse.round.RoundRepository roundRepository;
    @MockitoBean private com.mathverse.submission.SubmissionService submissionService;
    @MockitoBean private com.mathverse.question.QuestionRepository questionRepository;
    @MockitoBean private com.mathverse.question.QuestionService questionService;
    @MockitoBean private com.mathverse.question.SuperOverQuestionImportService superOverQuestionImportService;
    @MockitoBean private com.mathverse.leaderboard.LeaderboardService leaderboardService;
    @MockitoBean private com.mathverse.team.TeamDashboardService teamDashboardService;
    @MockitoBean private com.mathverse.superover.SuperOverService superOverService;

    @Test
    void everyAdminEndpoint_rejectsUnauthenticatedRequestsWith401() throws Exception {
        assertRoutesReject(AuthorizationHardeningRoutes.adminRoutes(), null, 401);
    }

    @Test
    void everyAdminEndpoint_rejectsAuthenticatedTeamRoleWith403() throws Exception {
        assertRoutesReject(AuthorizationHardeningRoutes.adminRoutes(), principal(AuthPrincipal.Role.TEAM), 403);
    }

    @Test
    void everyAdminEndpoint_requiresActiveAdminAccountWith403() throws Exception {
        AuthPrincipal principal = principal(AuthPrincipal.Role.ADMIN);
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(inactive.getId()).thenReturn(principal.id());
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(inactive));

        assertRoutesReject(AuthorizationHardeningRoutes.adminRoutes(), principal, 403);
    }

    @Test
    void everyAdminEndpoint_rejectsMissingAdminAccountWith403() throws Exception {
        AuthPrincipal principal = principal(AuthPrincipal.Role.ADMIN);
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.empty());

        assertRoutesReject(AuthorizationHardeningRoutes.adminRoutes(), principal, 403);
    }

    @Test
    void everyAdminEndpoint_rejectsLockedAdminAccountWith403() throws Exception {
        AuthPrincipal principal = principal(AuthPrincipal.Role.ADMIN);
        AdminUser locked = mock(AdminUser.class);
        when(locked.getStatus()).thenReturn(AdminUserStatus.LOCKED);
        when(locked.getId()).thenReturn(principal.id());
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(locked));

        assertRoutesReject(AuthorizationHardeningRoutes.adminRoutes(), principal, 403);
    }

    @Test
    void everyTeamEndpoint_rejectsUnauthenticatedRequestsWith401() throws Exception {
        assertRoutesReject(AuthorizationHardeningRoutes.teamRoutes(), null, 401);
    }

    @Test
    void everyTeamEndpoint_rejectsAuthenticatedAdminRoleWith403() throws Exception {
        assertRoutesReject(AuthorizationHardeningRoutes.teamRoutes(), principal(AuthPrincipal.Role.ADMIN), 403);
    }

    @Test
    void everyTeamEndpoint_rejectsUnknownRoleWith403() throws Exception {
        // Spring Security can carry any granted authority; production AuthPrincipal only
        // emits ADMIN/TEAM, but controller and service checks still reject wrong roles.
        RequestPostProcessor unknownRole = authentication(new UsernamePasswordAuthenticationToken(
                principal(AuthPrincipal.Role.TEAM), null, List.of(new SimpleGrantedAuthority("ROLE_GUEST"))));
        assertRoutesRejectWithProcessor(AuthorizationHardeningRoutes.teamRoutes(), unknownRole, 403);
    }

    private void assertRoutesReject(List<AuthorizationHardeningRoutes.Route> routes, AuthPrincipal principal, int expectedStatus)
            throws Exception {
        RequestPostProcessor auth = principal == null ? null : authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
        assertRoutesRejectWithProcessor(routes, auth, expectedStatus);
    }

    private void assertRoutesRejectWithProcessor(
            List<AuthorizationHardeningRoutes.Route> routes, RequestPostProcessor auth, int expectedStatus) throws Exception {
        for (AuthorizationHardeningRoutes.Route route : routes) {
            MockHttpServletRequestBuilder request = AuthorizationHardeningRoutes.request(route).with(csrf());
            if (auth != null) {
                request.with(auth);
            }
            int actualStatus = mockMvc.perform(request).andReturn().getResponse().getStatus();
            assertThat(actualStatus).as("%s %s (%s)", route.method(), route.path(), route.name()).isEqualTo(expectedStatus);
        }
    }

    private static AuthPrincipal principal(AuthPrincipal.Role role) {
        return new AuthPrincipal(UUID.randomUUID(), "phase6", "Phase Six", role);
    }
}
