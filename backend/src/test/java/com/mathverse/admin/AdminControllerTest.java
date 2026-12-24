package com.mathverse.admin;

import com.mathverse.audit.AuditLogPageResponse;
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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class AdminControllerTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;


    @Autowired MockMvc mockMvc;
    @MockitoBean AdminService adminService;
    @MockitoBean AdminUserRepository adminUserRepository;

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void auditLogsEndpointBindsFiltersAndReturnsPageContract() throws Exception {
        AuthPrincipal principal = activeAdmin();
        UUID actorId = UUID.randomUUID();
        when(adminService.searchAuditLogs(eq(actorId), eq("ROUND_PAUSED"), eq("ROUND"), isNull(),
                any(Instant.class), any(Instant.class), eq(1), eq(20)))
                .thenReturn(new AuditLogPageResponse(List.of(),
                        new AuditLogPageResponse.AuditLogPageInfo(1, 20, 0, 0, false, true, true)));

        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("actorId", actorId.toString()).param("action", "ROUND_PAUSED")
                        .param("entityType", "ROUND").param("from", "2026-01-01T00:00:00Z")
                        .param("to", "2026-12-01T00:00:00Z").param("page", "1").param("size", "20")
                        .with(authentication(authToken(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.page.number").value(1))
                .andExpect(jsonPath("$.page.size").value(20));
    }

    @Test
    void monitoringEndpointReturnsOperationalSnapshot() throws Exception {
        AuthPrincipal principal = activeAdmin();
        when(adminService.getMonitoringSnapshot()).thenReturn(new AdminMonitoringResponse(
                UUID.randomUUID().toString(), "MathVerse", "ACTIVE", false,
                new AdminMonitoringResponse.AdminRoundView(UUID.randomUUID(), "Round 1", (short) 1,
                        "ACTIVE", Instant.parse("2026-12-01T00:00:00Z"), 120),
                20, 15, 0, List.of(new AdminMonitoringResponse.AdminHealthIndicator("ROUND_CLOSURE", "HEALTHY"))));

        mockMvc.perform(get("/api/v1/admin/monitoring").with(authentication(authToken(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.globalPaused").value(false))
                .andExpect(jsonPath("$.currentRound.remainingSeconds").value(120))
                .andExpect(jsonPath("$.participatingTeamCount").value(20))
                .andExpect(jsonPath("$.submissionCount").value(15));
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

    @Test
    void monitoringEndpoint_deactivatedAdmin_returnsForbidden() throws Exception {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin", "Admin", AuthPrincipal.Role.ADMIN);
        AdminUser deactivatedAdmin = org.mockito.Mockito.mock(AdminUser.class);
        when(deactivatedAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(deactivatedAdmin));

        mockMvc.perform(get("/api/v1/admin/monitoring").with(authentication(authToken(principal))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_OPERATION"));
    }

    @Test
    void auditLogsEndpoint_deactivatedAdmin_returnsForbidden() throws Exception {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin", "Admin", AuthPrincipal.Role.ADMIN);
        AdminUser deactivatedAdmin = org.mockito.Mockito.mock(AdminUser.class);
        when(deactivatedAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(deactivatedAdmin));

        mockMvc.perform(get("/api/v1/admin/audit-logs").with(authentication(authToken(principal))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_OPERATION"));
    }
}
