package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = QuestionImportController.class, excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(com.mathverse.security.SecurityConfig.class)
@ActiveProfiles("test")
class QuestionImportControllerTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private QuestionImportService questionImportService;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID COMPETITION_ID = UUID.randomUUID();

    private static AuthPrincipal principal(UUID id, AuthPrincipal.Role role) {
        return new AuthPrincipal(id, "admin", "Admin", role);
    }

    private static RequestPostProcessor adminAuthentication(AuthPrincipal principal) {
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name()))));
    }

    private void stubActiveAdmin() {
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(ADMIN_ID)).thenReturn(Optional.of(admin));
    }

    @Test
    void previewMultipartCsv_activeAdmin_returnsPreview() throws Exception {
        stubActiveAdmin();
        byte[] bytes = "round,question_text\n".getBytes();
        MockMultipartFile file = new MockMultipartFile("file", "questions.csv", "text/csv", bytes);
        when(questionImportService.previewCompetitionImport(eq(COMPETITION_ID), any(), anyString(), any(AdminUser.class)))
                .thenReturn(new QuestionImportPreviewResponse(
                        "hash", null, null, 1, 0, 1, false, Map.of(), List.of(), List.of(), List.of()));

        mockMvc.perform(multipart("/api/v1/admin/questions/import/preview")
                        .file(file)
                        .param("competitionId", COMPETITION_ID.toString())
                        .with(adminAuthentication(principal(ADMIN_ID, AuthPrincipal.Role.ADMIN)))
                        .with(csrf()))
                .andExpect(status().isOk());

        verify(questionImportService).previewCompetitionImport(eq(COMPETITION_ID), eq(bytes), eq("questions.csv"), any(AdminUser.class));
    }

    @Test
    void previewMultipartXlsx_activeAdmin_returnsPreview() throws Exception {
        stubActiveAdmin();
        MockMultipartFile file = new MockMultipartFile("file", "questions.xlsx",
                QuestionImportService.XLSX_CONTENT_TYPE, new byte[]{1, 2, 3});
        when(questionImportService.previewCompetitionImport(any(), any(), anyString(), any(AdminUser.class)))
                .thenReturn(new QuestionImportPreviewResponse(
                        "hash", "tok", null, 0, 0, 0, true, Map.of(), List.of(), List.of(), List.of()));

        mockMvc.perform(multipart("/api/v1/admin/questions/import/preview")
                        .file(file)
                        .param("competitionId", COMPETITION_ID.toString())
                        .with(adminAuthentication(principal(ADMIN_ID, AuthPrincipal.Role.ADMIN)))
                        .with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    void confirm_activeAdmin_returnsCreated() throws Exception {
        stubActiveAdmin();
        byte[] bytes = new byte[]{4, 5};
        MockMultipartFile file = new MockMultipartFile("file", "questions.xlsx",
                QuestionImportService.XLSX_CONTENT_TYPE, bytes);
        when(questionImportService.confirmCompetitionImport(eq(COMPETITION_ID), any(), anyString(), eq("token"), any(AdminUser.class)))
                .thenReturn(new QuestionImportConfirmResponse(true, 36, 36, List.of(), Map.of(1, 9, 2, 9, 3, 9, 4, 9)));

        mockMvc.perform(multipart("/api/v1/admin/questions/import/confirm")
                        .file(file)
                        .param("competitionId", COMPETITION_ID.toString())
                        .param("token", "token")
                        .with(adminAuthentication(principal(ADMIN_ID, AuthPrincipal.Role.ADMIN)))
                        .with(csrf()))
                .andExpect(status().isCreated());

        verify(questionImportService).confirmCompetitionImport(eq(COMPETITION_ID), eq(bytes), eq("questions.xlsx"),
                eq("token"), any(AdminUser.class));
    }

    @Test
    void confirm_invalidOrExpiredToken_returns400WithClearRePreviewMessage() throws Exception {
        stubActiveAdmin();
        byte[] bytes = new byte[]{4, 5};
        MockMultipartFile file = new MockMultipartFile("file", "questions.csv", "text/csv", bytes);
        when(questionImportService.confirmCompetitionImport(eq(COMPETITION_ID), any(), anyString(), eq("expired-token"), any(AdminUser.class)))
                .thenThrow(new com.mathverse.common.InvalidPreviewTokenException("CSV preview token has expired"));

        mockMvc.perform(multipart("/api/v1/admin/questions/import/confirm")
                        .file(file)
                        .param("competitionId", COMPETITION_ID.toString())
                        .param("token", "expired-token")
                        .with(adminAuthentication(principal(ADMIN_ID, AuthPrincipal.Role.ADMIN)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PREVIEW_TOKEN"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Preview the file again")));
    }

    @Test
    void sampleTemplate_activeAdmin_downloadsXlsx() throws Exception {
        stubActiveAdmin();
        when(questionImportService.generateSampleTemplate()).thenReturn(new byte[]{9, 9});

        mockMvc.perform(get("/api/v1/admin/questions/import/template")
                        .with(adminAuthentication(principal(ADMIN_ID, AuthPrincipal.Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString(".xlsx")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")));
    }

    @Test
    void missingCompetitionId_isRejected() throws Exception {
        stubActiveAdmin();
        MockMultipartFile file = new MockMultipartFile("file", "q.csv", "text/csv", new byte[0]);
        mockMvc.perform(multipart("/api/v1/admin/questions/import/preview")
                        .file(file)
                        .with(adminAuthentication(principal(ADMIN_ID, AuthPrincipal.Role.ADMIN)))
                        .with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void requiresAuthentication() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "q.csv", "text/csv", new byte[0]);
        mockMvc.perform(multipart("/api/v1/admin/questions/import/preview")
                        .file(file)
                        .param("competitionId", COMPETITION_ID.toString())
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void requiresAdminRole() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "q.csv", "text/csv", new byte[0]);
        mockMvc.perform(multipart("/api/v1/admin/questions/import/preview")
                        .file(file)
                        .param("competitionId", COMPETITION_ID.toString())
                        .with(adminAuthentication(principal(ADMIN_ID, AuthPrincipal.Role.TEAM)))
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsCsrfMissing() throws Exception {
        stubActiveAdmin();
        MockMultipartFile file = new MockMultipartFile("file", "q.csv", "text/csv", new byte[0]);
        mockMvc.perform(multipart("/api/v1/admin/questions/import/preview")
                        .file(file)
                        .param("competitionId", COMPETITION_ID.toString())
                        .with(adminAuthentication(principal(ADMIN_ID, AuthPrincipal.Role.ADMIN))))
                .andExpect(status().isForbidden());
    }
}
