package com.mathverse.security;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionDeletionService;
import com.mathverse.competition.CompetitionDetailsService;
import com.mathverse.competition.CompetitionManagementController;
import com.mathverse.competition.CompetitionService;
import com.mathverse.competition.CompetitionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = CompetitionManagementController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class
)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class CompetitionManagementControllerSecurityTest {

    private static final String COMPETITIONS = "/api/v1/admin/competitions";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CompetitionService competitionService;

    @MockitoBean
    private CompetitionDetailsService competitionDetailsService;

    @MockitoBean
    private CompetitionDeletionService competitionDeletionService;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void anonymousListRequest_isUnauthorized() throws Exception {
        mockMvc.perform(get(COMPETITIONS))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void teamCannotListCompetitions() throws Exception {
        mockMvc.perform(get(COMPETITIONS)
                        .with(authentication(new UsernamePasswordAuthenticationToken(
                                new AuthPrincipal(UUID.randomUUID(), "team", "Team", AuthPrincipal.Role.TEAM),
                                null,
                                List.of(new SimpleGrantedAuthority("ROLE_TEAM"))))))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminListReturnsEveryCompetition() throws Exception {
        UUID completedId = UUID.randomUUID();
        UUID activeId = UUID.randomUUID();
        when(competitionService.listCompetitions()).thenReturn(List.of(
                competition(completedId, "Completed Cup", CompetitionStatus.COMPLETED),
                competition(activeId, "Current Cup", CompetitionStatus.ACTIVE)));

        mockMvc.perform(get(COMPETITIONS).with(adminAuthentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].competitionId").value(completedId.toString()))
                .andExpect(jsonPath("$[1].competitionId").value(activeId.toString()));
    }

    @Test
    void adminCanReadDetailsAndDeletionImpact() throws Exception {
        UUID competitionId = UUID.randomUUID();

        mockMvc.perform(get(COMPETITIONS + "/" + competitionId).with(adminAuthentication()))
                .andExpect(status().isOk());
        mockMvc.perform(get(COMPETITIONS + "/" + competitionId + "/deletion-impact")
                        .with(adminAuthentication()))
                .andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor adminAuthentication() {
        UUID adminId = UUID.randomUUID();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(adminId)).thenReturn(Optional.of(admin));
        AuthPrincipal principal = new AuthPrincipal(adminId, "admin", "Admin", AuthPrincipal.Role.ADMIN);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private static Competition competition(UUID id, String name, CompetitionStatus status) {
        Competition competition = BeanUtils.instantiateClass(Competition.class);
        org.springframework.test.util.ReflectionTestUtils.setField(competition, "id", id);
        competition.setName(name);
        competition.setStatus(status);
        competition.setCreatedAt(Instant.now());
        competition.setUpdatedAt(Instant.now());
        competition.setGlobalPaused(false);
        return competition;
    }
}
