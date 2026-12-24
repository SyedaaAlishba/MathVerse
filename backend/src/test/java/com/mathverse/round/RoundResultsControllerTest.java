package com.mathverse.round;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MockMvc tests for the removed manual results endpoints and the automatic-results
 * contract surfaced by {@link RoundController}.
 *
 * <p>POST {@code /verify-results} and POST {@code /publish-results} were deliberately
 * removed from {@code RoundController}: results are finalized automatically when a
 * round closes ({@code RoundService.closeExpiredRounds()} →
 * {@code finalizeResultsAutomatically()}, no manual admin verify/publish). Because no
 * handler mapping exists for them, they cannot be invoked at all: every request yields
 * 404, including from an authenticated ACTIVE Admin. The security boundary tests for
 * these paths (401/403) are therefore obsolete — a nonexistent endpoint cannot be
 * authorized or rejected.
 *
 * <p>The automatic-results contract is visible on the round detail view:
 * {@code RESULTS_PUBLISHED} with {@code resultsVerifiedAt} and
 * {@code resultsPublishedAt} populated, set by the system (no admin actor).
 */
@WebMvcTest(controllers = RoundController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class RoundResultsControllerTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;

    @Autowired private MockMvc mockMvc;

    @MockitoBean private RoundService roundService;
    @MockitoBean private RoundRepository roundRepository;
    @MockitoBean private CompetitionRepository competitionRepository;
    @MockitoBean private AdminUserRepository adminUserRepository;

    // ------------------------------ removed verify-results ------------------------------

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void verifyResults_removed_endpointCannotBeInvoked_unauthenticated_returns401()
            throws Exception {
        // Deny-by-default: Spring Security rejects before handler mapping, so a
        // removed endpoint can never be reached without authentication.
        mockMvc.perform(post("/api/v1/admin/rounds/" + UUID.randomUUID() + "/verify-results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void verifyResults_removed_endpointCannotBeInvoked_authenticatedAdmin_returns404()
            throws Exception {
        // Even an authenticated ACTIVE Admin cannot invoke it: no handler mapping exists.
        mockMvc.perform(post("/api/v1/admin/rounds/" + UUID.randomUUID() + "/verify-results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(adminAuthentication(stubActiveAdmin()))
                        .with(csrf()))
                .andExpect(status().isNotFound());
    }

    // ------------------------------ removed publish-results ------------------------------

    @Test
    void publishResults_removed_endpointCannotBeInvoked_unauthenticated_returns401()
            throws Exception {
        // Deny-by-default: Spring Security rejects before handler mapping.
        mockMvc.perform(post("/api/v1/admin/rounds/" + UUID.randomUUID() + "/publish-results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void publishResults_removed_endpointCannotBeInvoked_authenticatedAdmin_returns404()
            throws Exception {
        mockMvc.perform(post("/api/v1/admin/rounds/" + UUID.randomUUID() + "/publish-results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(adminAuthentication(stubActiveAdmin()))
                        .with(csrf()))
                .andExpect(status().isNotFound());
    }

    // ------------------------------ automatic-results contract ------------------------------

    @Test
    void getRound_exposesAutomaticResultsFields() throws Exception {
        UUID roundId = UUID.randomUUID();
        Instant verifiedAt = Instant.parse("2026-12-10T10:00:00Z");
        Instant publishedAt = Instant.parse("2026-12-10T10:00:05Z");
        Round published = round(roundId, (short) 1, "Round 1", RoundStatus.RESULTS_PUBLISHED);
        published.setResultsVerifiedAt(verifiedAt);
        published.setResultsPublishedAt(publishedAt);
        when(roundRepository.findById(roundId)).thenReturn(Optional.of(published));

        mockMvc.perform(get("/api/v1/admin/rounds/" + roundId)
                        .with(adminAuthentication(stubActiveAdmin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roundId").value(roundId.toString()))
                .andExpect(jsonPath("$.status").value("RESULTS_PUBLISHED"))
                .andExpect(jsonPath("$.resultsVerifiedAt")
                        .value("2026-12-10T10:00:00Z"))
                .andExpect(jsonPath("$.resultsPublishedAt")
                        .value("2026-12-10T10:00:05Z"));

        verify(roundRepository).findById(roundId);
    }

    // ------------------------------ helpers ------------------------------

    private AuthPrincipal stubActiveAdmin() {
        AuthPrincipal principal = new AuthPrincipal(
                UUID.randomUUID(), "admin-user", "Event Admin", AuthPrincipal.Role.ADMIN);
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(admin.getId()).thenReturn(principal.id());
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(admin));
        return principal;
    }

    private RequestPostProcessor adminAuthentication(
            AuthPrincipal principal) {
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }

    private static Round round(UUID id, short number, String name, RoundStatus status) {
        Round round = new Round();
        org.springframework.test.util.ReflectionTestUtils.setField(round, "id", id);
        round.setRoundName(name);
        round.setRoundNumber(number);
        round.setStatus(status);
        round.setDurationSeconds(3600);
        return round;
    }
}
