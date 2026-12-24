package com.mathverse.security;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionService;
import com.mathverse.competition.CompetitionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 1 single-competition status endpoint security tests: anonymous access,
 * TEAM-role denial, ADMIN-role success, and CSRF enforcement.
 */
@WebMvcTest(excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class CompetitionAdminControllerSecurityTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;
    @MockitoBean com.mathverse.results.AdminResultsService adminResultsService;
    @MockitoBean com.mathverse.question.QuestionImportService questionImportService;
    @MockitoBean
    private com.mathverse.question.SuperOverQuestionImportService superOverQuestionImportService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.mathverse.admin.AdminService adminService;


    private static final String COMPETITION_STATUS = "/api/v1/admin/competitions/status";
    private static final String COMPETITIONS = "/api/v1/admin/competitions";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CompetitionService competitionService;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    @MockitoBean
    private com.mathverse.auth.AuthService authService;

    @MockitoBean
    private com.mathverse.auth.AuthSessionService authSessionService;

    @MockitoBean
    private com.mathverse.team.TeamService teamService;

    @MockitoBean
    private com.mathverse.team.TeamImportService teamImportService;

    // RoundController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.round.RoundService roundService;

    @MockitoBean
    private com.mathverse.round.RoundRepository roundRepository;

    @MockitoBean
    private com.mathverse.competition.CompetitionRepository competitionRepository;

    // SubmissionController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.submission.SubmissionService submissionService;

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @MockitoBean
    private com.mathverse.question.QuestionRepository questionRepository;

    // SubmissionController now also depends on QuestionService (team-facing question view).
    @MockitoBean
    private com.mathverse.question.QuestionService questionService;

    // LeaderboardController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.leaderboard.LeaderboardService leaderboardService;

    // TeamDashboardController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.team.TeamDashboardService teamDashboardService;

    // SuperOverController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.superover.SuperOverService superOverService;

    @Test
    void anonymousAccess_onCompetitionStatus_returns401() throws Exception {
        mockMvc.perform(put(COMPETITION_STATUS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}")
                        .with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    @WithMockUser(roles = "TEAM")
    void teamRole_onCompetitionStatus_returns403() throws Exception {
        mockMvc.perform(put(COMPETITION_STATUS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void adminRole_onCompetitionStatus_returns200AndResolvesSingleton() throws Exception {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin-user", "Event Admin", AuthPrincipal.Role.ADMIN);
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));

        UUID competitionId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(competitionId);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competitionService.getCompetition()).thenReturn(competition);
        when(competitionService.updateStatus(eq(competitionId), eq(CompetitionStatus.ACTIVE), any(com.mathverse.admin.AdminUser.class)))
                .thenReturn(competition);

        mockMvc.perform(put(COMPETITION_STATUS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}")
                        .with(authentication(new UsernamePasswordAuthenticationToken(
                                principal, null, List.of(new SimpleGrantedAuthority(principal.authority())) )))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(competitionId.toString()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void adminRole_onCreateCompetition_returns201AndCreatedCompetition() throws Exception {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin-user", "Event Admin", AuthPrincipal.Role.ADMIN);
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));

        UUID competitionId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(competitionId);
        when(competition.getName()).thenReturn("MathVerse Cup 2");
        when(competition.getStatus()).thenReturn(CompetitionStatus.NOT_STARTED);
        when(competitionService.createCompetition(eq("MathVerse Cup 2"), any(), any(), any(com.mathverse.admin.AdminUser.class)))
                .thenReturn(competition);

        mockMvc.perform(post(COMPETITIONS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"MathVerse Cup 2\"}")
                        .with(authentication(new UsernamePasswordAuthenticationToken(
                                principal, null, List.of(new SimpleGrantedAuthority(principal.authority())) )))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.competitionId").value(competitionId.toString()))
                .andExpect(jsonPath("$.name").value("MathVerse Cup 2"))
                .andExpect(jsonPath("$.status").value("NOT_STARTED"))
                .andExpect(jsonPath("$.roundCount").value(4));
    }
}
