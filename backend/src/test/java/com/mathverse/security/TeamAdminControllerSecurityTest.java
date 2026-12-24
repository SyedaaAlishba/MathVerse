package com.mathverse.security;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.leaderboard.LeaderboardService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 1 admin team endpoint security tests: anonymous access, TEAM-role denial,
 * ADMIN-role success, and CSRF enforcement.
 */
@WebMvcTest(excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class TeamAdminControllerSecurityTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;
    @MockitoBean com.mathverse.results.AdminResultsService adminResultsService;
    @MockitoBean com.mathverse.question.QuestionImportService questionImportService;
    @MockitoBean
    private com.mathverse.question.SuperOverQuestionImportService superOverQuestionImportService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.mathverse.admin.AdminService adminService;


    private static final String TEAMS_LIST = "/api/v1/admin/teams";
    private static final String TEAM_STATUS = "/api/v1/admin/teams/{teamId}/status";
    private static final String TEAM_PASSWORD_RESET = "/api/v1/admin/teams/{teamId}/password-reset";
    private static final String IMPORT_PREVIEW = "/api/v1/admin/teams/import/preview";
    private static final String IMPORT_CONFIRM = "/api/v1/admin/teams/import/confirm";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private com.mathverse.team.TeamService teamService;

    @MockitoBean
    private com.mathverse.team.TeamImportService teamImportService;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    @MockitoBean
    private com.mathverse.competition.CompetitionService competitionService;

    @MockitoBean
    private com.mathverse.auth.AuthService authService;

    @MockitoBean
    private com.mathverse.auth.AuthSessionService authSessionService;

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
    private LeaderboardService leaderboardService;

    // TeamDashboardController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.team.TeamDashboardService teamDashboardService;

    // SuperOverController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.superover.SuperOverService superOverService;

    private AuthPrincipal adminPrincipal() {
        return new AuthPrincipal(UUID.randomUUID(), "admin-user", "Event Admin", AuthPrincipal.Role.ADMIN);
    }

    private org.springframework.security.core.Authentication adminAuthentication(AuthPrincipal principal) {
        return new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority(principal.authority())));
    }

    @Test
    void anonymousAccess_onTeamListing_returns401() throws Exception {
        mockMvc.perform(get(TEAMS_LIST))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    @WithMockUser(roles = "TEAM")
    void teamRole_onTeamListing_returns403() throws Exception {
        mockMvc.perform(get(TEAMS_LIST))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void adminRole_onTeamListing_returns200WithEnvelope() throws Exception {
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));
        com.mathverse.team.TeamDto teamDto = new com.mathverse.team.TeamDto(
                UUID.randomUUID(), "TEAM-001", "Euler Squad", "REG-001", "ACTIVE", 2, null, null);
        org.springframework.data.domain.Page<com.mathverse.team.TeamDto> emptyPage =
                new org.springframework.data.domain.PageImpl<>(List.of(teamDto));
        when(teamService.getTeams(eq(0), eq(50), any(), any(), any(), any(), any()))
                .thenReturn(new com.mathverse.team.TeamListResponse(List.of(teamDto), new com.mathverse.team.TeamPageInfo(
                        0, 50, 1, 1, true, false, false)));

        mockMvc.perform(get(TEAMS_LIST)
                        .with(authentication(adminAuthentication(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].teamLoginId").value("TEAM-001"))
                .andExpect(jsonPath("$.page.totalElements").value(1));
    }

    @Test
    void adminRole_getTeamDetail_returnsTeamDto() throws Exception {
        UUID teamId = UUID.randomUUID();
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));
        com.mathverse.team.Team team = mock(com.mathverse.team.Team.class);
        when(teamService.getTeam(teamId)).thenReturn(team);
        when(teamService.toTeamDto(team)).thenReturn(
                new com.mathverse.team.TeamDto(teamId, "TEAM-001", "Squad", null, "ACTIVE", 2, null, null));

        mockMvc.perform(get("/api/v1/admin/teams/{teamId}", teamId)
                        .with(authentication(adminAuthentication(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamId.toString()))
                .andExpect(jsonPath("$.teamName").value("Squad"))
                .andExpect(jsonPath("$.memberCount").value(2))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void adminRole_postImportPreview_withoutCsrfToken_returns403() throws Exception {
        mockMvc.perform(multipart(IMPORT_PREVIEW)
                        .file(new MockMultipartFile("file", "teams.csv", "text/csv", "team_login_id\nTEAM-001\n".getBytes(StandardCharsets.UTF_8)))
                        .contentType(MediaType.MULTIPART_FORM_DATA))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminRole_postImportPreview_withCsrfToken_returns200WithToken() throws Exception {
        byte[] content = "team_login_id,team_name\nTEAM-001,Squad".getBytes(StandardCharsets.UTF_8);
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));
        when(teamImportService.previewImport(any(byte[].class), any())).thenReturn(
                new com.mathverse.team.TeamImportPreviewResponse("hash", "signed-token", null, 1, true, List.of(), List.of()));

        mockMvc.perform(multipart(IMPORT_PREVIEW)
                        .file(new MockMultipartFile("file", "teams.csv", "text/csv", content))
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileHash").value("hash"))
                .andExpect(jsonPath("$.token").value("signed-token"));
    }

    @Test
    void adminRole_postImportConfirm_withCsrfToken_returns200() throws Exception {
        byte[] content = "team_login_id,team_name\nTEAM-001,Squad".getBytes(StandardCharsets.UTF_8);
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));
        when(teamImportService.confirmImport(eq("signed-token"), any(byte[].class), any()))
                .thenReturn(new com.mathverse.team.TeamImportConfirmResponse(true, 1));

        mockMvc.perform(multipart(IMPORT_CONFIRM)
                        .file(new MockMultipartFile("file", "teams.csv", "text/csv", content))
                        .param("token", "signed-token")
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(true));
    }

    @Test
    void adminRole_patchTeamStatus_returns200() throws Exception {
        UUID teamId = UUID.randomUUID();
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));
        com.mathverse.team.Team team = mock(com.mathverse.team.Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getStatus()).thenReturn(com.mathverse.team.TeamStatus.INACTIVE);
        when(teamService.updateTeamStatus(eq(teamId), eq(com.mathverse.team.TeamStatus.INACTIVE), any(com.mathverse.admin.AdminUser.class)))
                .thenReturn(team);
        when(teamService.toTeamDto(any(com.mathverse.team.Team.class)))
                .thenReturn(new com.mathverse.team.TeamDto(teamId, "TEAM-001", "Squad", null, "INACTIVE", 2, null, null));

        mockMvc.perform(patch(TEAM_STATUS, teamId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INACTIVE\"}")
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));
    }

    @Test
    void adminRole_postImportPreview_csvErrors_includePhysicalRowsAndOmitNullRows() throws Exception {
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));
        when(teamImportService.previewImport(any(byte[].class), any(AdminUser.class)))
                .thenThrow(new com.mathverse.team.CsvValidationException(java.util.List.of(
                        new com.mathverse.team.CsvRowError(null, "file", "CSV file must not be empty"),
                        new com.mathverse.team.CsvRowError(3, "team_name", "Team name must not be blank"))));

        mockMvc.perform(multipart(IMPORT_PREVIEW)
                        .file(new MockMultipartFile("file", "teams.csv", "text/csv", "x".getBytes()))
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.details[0].field").value("file"))
                .andExpect(jsonPath("$.details[0].rowNumber").doesNotExist())
                .andExpect(jsonPath("$.details[1].rowNumber").value(3));
    }

    @Test
    void adminRole_postImportPreview_withoutFilePart_returns400Contract() throws Exception {
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));

        mockMvc.perform(multipart(IMPORT_PREVIEW)
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void adminRole_patchTeamStatus_withInvalidStatus_returns400Contract() throws Exception {
        UUID teamId = UUID.randomUUID();
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));

        mockMvc.perform(patch(TEAM_STATUS, teamId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"NOT_A_STATUS\"}")
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void adminRole_postTeamPasswordReset_withoutReason_returns400Contract() throws Exception {
        UUID teamId = UUID.randomUUID();
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));

        mockMvc.perform(post(TEAM_PASSWORD_RESET, teamId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newTemporaryPassword\":\"NewSecurePass99!\"}")
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.details[0].field").value("reason"));
    }

    @Test
    void adminRole_postTeamPasswordReset_withoutPassword_returns400Contract() throws Exception {
        UUID teamId = UUID.randomUUID();
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));

        mockMvc.perform(post(TEAM_PASSWORD_RESET, teamId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Account recovery\"}")
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void adminRole_postTeamPasswordReset_returns200() throws Exception {
        UUID teamId = UUID.randomUUID();
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(com.mathverse.admin.AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(java.util.Optional.of(admin));
        java.time.Instant resetAt = java.time.Instant.parse("2027-01-10T09:00:00Z");
        when(teamService.resetTeamPassword(
                eq(teamId),
                eq("NewSecurePass99!"),
                eq("Account recovery"),
                any(com.mathverse.admin.AdminUser.class)))
                .thenReturn(new com.mathverse.team.TeamPasswordResetResult(teamId, resetAt));

        mockMvc.perform(post(TEAM_PASSWORD_RESET, teamId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newTemporaryPassword\":\"NewSecurePass99!\",\"reason\":\"Account recovery\"}")
                        .with(authentication(adminAuthentication(principal)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamId.toString()))
                .andExpect(jsonPath("$.status").value("PASSWORD_RESET"))
                .andExpect(jsonPath("$.resetAt").exists());
    }
}
