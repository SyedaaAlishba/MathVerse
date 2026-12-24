package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundStatus;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = QuestionImageController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(com.mathverse.security.SecurityConfig.class)
@ActiveProfiles("test")
class QuestionImageControllerTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;


    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID IMAGE_ID = UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private QuestionImageService questionImageService;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    @MockitoBean
    private TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void upload_activeAdmin_returnsCreatedUrlAndPassesBytesAndContentType() throws Exception {
        stubActiveAdmin(AuthPrincipal.Role.ADMIN, AdminUserStatus.ACTIVE);
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
        MockMultipartFile file = new MockMultipartFile("file", "../../graph.png", "image/png", png);
        when(questionImageService.upload(any(byte[].class), eq("image/png"), any(AdminUser.class)))
                .thenReturn(new QuestionImageUploadResponse("/api/v1/question-images/" + IMAGE_ID));

        mockMvc.perform(multipart("/api/v1/admin/question-images").file(file)
                        .with(adminAuthentication(AuthPrincipal.Role.ADMIN))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.url").value("/api/v1/question-images/" + IMAGE_ID));

        verify(questionImageService).upload(eq(png), eq("image/png"), any(AdminUser.class));
    }

    @Test
    void upload_unauthenticatedAndTeamAndInactiveAdmin_forbiddenWithoutServiceCalls() throws Exception {
        MockMultipartFile file = validMultipart();
        mockMvc.perform(multipart("/api/v1/admin/question-images").file(file).with(csrf()))
                .andExpect(status().isUnauthorized());

        stubActiveAdmin(AuthPrincipal.Role.TEAM, AdminUserStatus.ACTIVE);
        mockMvc.perform(multipart("/api/v1/admin/question-images").file(file)
                        .with(adminAuthentication(AuthPrincipal.Role.TEAM)).with(csrf()))
                .andExpect(status().isForbidden());

        stubActiveAdmin(AuthPrincipal.Role.ADMIN, AdminUserStatus.INACTIVE);
        mockMvc.perform(multipart("/api/v1/admin/question-images").file(file)
                        .with(adminAuthentication(AuthPrincipal.Role.ADMIN)).with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionImageService);
    }

    @Test
    void upload_requiresCsrf() throws Exception {
        stubActiveAdmin(AuthPrincipal.Role.ADMIN, AdminUserStatus.ACTIVE);
        mockMvc.perform(multipart("/api/v1/admin/question-images").file(validMultipart())
                        .with(adminAuthentication(AuthPrincipal.Role.ADMIN)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(questionImageService);
    }

    @Test
    void upload_rejectsEmptyAndOversizedFilesBeforeService() throws Exception {
        stubActiveAdmin(AuthPrincipal.Role.ADMIN, AdminUserStatus.ACTIVE);
        mockMvc.perform(multipart("/api/v1/admin/question-images")
                        .file(new MockMultipartFile("file", "empty.png", "image/png", new byte[0]))
                        .with(adminAuthentication(AuthPrincipal.Role.ADMIN)).with(csrf()))
                .andExpect(status().isBadRequest());

        byte[] tooLarge = new byte[QuestionImageService.MAX_IMAGE_BYTES + 1];
        mockMvc.perform(multipart("/api/v1/admin/question-images")
                        .file(new MockMultipartFile("file", "large.png", "image/png", tooLarge))
                        .with(adminAuthentication(AuthPrincipal.Role.ADMIN)).with(csrf()))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(questionImageService);
    }

    @Test
    void retrieval_returnsStoredRasterImageWithSafeHeaders() throws Exception {
        stubActiveTeam();

        byte[] png = new byte[]{1, 2, 3, 4};
        QuestionImage image = mock(QuestionImage.class);
        when(image.getContentType()).thenReturn("image/png");
        when(image.getData()).thenReturn(png);
        when(questionImageService.getImageForActiveTeam(IMAGE_ID, ADMIN_ID)).thenReturn(image);

        mockMvc.perform(get("/api/v1/question-images/{imageId}", IMAGE_ID)
                        .with(adminAuthentication(AuthPrincipal.Role.TEAM)))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(png))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private, max-age=3600"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "inline"));
    }

    @Test
    void retrieval_requiresAuthenticationAndReturns404ForUnknownImage() throws Exception {
        mockMvc.perform(get("/api/v1/question-images/{imageId}", IMAGE_ID))
                .andExpect(status().isUnauthorized());

        stubActiveTeam();
        when(questionImageService.getImageForActiveTeam(IMAGE_ID, ADMIN_ID))
                .thenThrow(new ResourceNotFoundException("Question image not found"));
        mockMvc.perform(get("/api/v1/question-images/{imageId}", IMAGE_ID)
                        .with(adminAuthentication(AuthPrincipal.Role.TEAM)))
                .andExpect(status().isNotFound());
    }

    @Test
    void retrieval_rejectsInactiveTeam() throws Exception {
        Team inactiveTeam = mock(Team.class);
        when(inactiveTeam.getStatus()).thenReturn(TeamStatus.INACTIVE);
        when(teamRepository.findById(ADMIN_ID)).thenReturn(Optional.of(inactiveTeam));

        mockMvc.perform(get("/api/v1/question-images/{imageId}", IMAGE_ID)
                        .with(adminAuthentication(AuthPrincipal.Role.TEAM)))
                .andExpect(status().isForbidden());
    }

    private void stubActiveTeam() {
        Team team = mock(Team.class);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(ADMIN_ID)).thenReturn(Optional.of(team));
    }

    private static MockMultipartFile validMultipart() {
        return new MockMultipartFile("file", "graph.png", "image/png", new byte[]{1});
    }

    private void stubActiveAdmin(AuthPrincipal.Role role, AdminUserStatus status) {
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(status);
        when(admin.getId()).thenReturn(ADMIN_ID);
        // Reset mocks between scenarios in a single test.
        org.mockito.Mockito.reset(adminUserRepository);
        when(adminUserRepository.findById(ADMIN_ID)).thenReturn(Optional.of(admin));
    }

    private static RequestPostProcessor adminAuthentication(AuthPrincipal.Role role) {
        AuthPrincipal principal = new AuthPrincipal(ADMIN_ID, "user", "User", role);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }
}
