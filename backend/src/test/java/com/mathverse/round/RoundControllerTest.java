package com.mathverse.round;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.Competition;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** MockMvc tests for RoundController API endpoints and their security boundaries. */
@WebMvcTest(controllers = RoundController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class RoundControllerTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;


    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RoundService roundService;

    @MockitoBean
    private RoundRepository roundRepository;

    @MockitoBean
    private CompetitionRepository competitionRepository;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void listRounds_admin_returns200() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        Competition currentCompetition = org.springframework.beans.BeanUtils.instantiateClass(Competition.class);
        ReflectionTestUtils.setField(currentCompetition, "id", competitionId);
        when(competitionRepository.findFirstByOrderByCreatedAtDesc())
                .thenReturn(Optional.of(currentCompetition));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId))
                .thenReturn(List.of(round(roundId, (short) 1, "Round 1", RoundStatus.ACTIVE)));

        mockMvc.perform(get("/api/v1/admin/rounds").with(adminAuthentication(stubActiveAdmin())))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$[0].roundId").value(roundId.toString()))
                .andExpect(jsonPath("$[0].roundName").value("Round 1"))
                .andExpect(jsonPath("$[0].roundNumber").value(1));

        verify(roundRepository).findByCompetitionIdOrderByRoundNumberAsc(competitionId);
        verify(roundRepository, org.mockito.Mockito.never()).findAll();
    }

    @Test
    void listRounds_withoutCompetitionId_neverReturnsHistoricalCompetitions() throws Exception {
        UUID currentCompetitionId = UUID.randomUUID();
        Competition currentCompetition = org.springframework.beans.BeanUtils.instantiateClass(Competition.class);
        ReflectionTestUtils.setField(currentCompetition, "id", currentCompetitionId);
        when(competitionRepository.findFirstByOrderByCreatedAtDesc())
                .thenReturn(Optional.of(currentCompetition));
        // No rounds are stubbed for historical competitions; only current
        // competition rounds are queried.
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(currentCompetitionId))
                .thenReturn(List.of());

        mockMvc.perform(get("/api/v1/admin/rounds").with(adminAuthentication(stubActiveAdmin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        verify(roundRepository, org.mockito.Mockito.never()).findAll();
    }

    @Test
    void listRounds_teamRole_returns403() throws Exception {
        // @PreAuthorize("hasRole('ADMIN')") on class level blocks non-admin
        mockMvc.perform(get("/api/v1/admin/rounds").with(user("team").roles("TEAM")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(roundRepository, competitionRepository, roundService, adminUserRepository);
    }

    @Test
    void listRounds_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/admin/rounds"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(roundRepository, competitionRepository, roundService, adminUserRepository);
    }

    @Test
    void getRound_admin_returns200() throws Exception {
        UUID roundId = UUID.randomUUID();
        when(roundRepository.findById(roundId))
                .thenReturn(Optional.of(round(roundId, (short) 1, "Round 1", RoundStatus.ACTIVE)));

        mockMvc.perform(get("/api/v1/admin/rounds/" + roundId).with(adminAuthentication(stubActiveAdmin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roundId").value(roundId.toString()))
                .andExpect(jsonPath("$.roundName").value("Round 1"))
                .andExpect(jsonPath("$.roundNumber").value(1));

        verify(roundRepository).findById(roundId);
    }

    @Test
    void startRound_admin_returnsCreated() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        Round started = round(roundId, (short) 1, "Round 1", RoundStatus.ACTIVE);
        when(roundService.startRound(eq(roundId), any(AdminUser.class))).thenReturn(started);

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roundId\":\"" + roundId + "\"}")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roundId").value(roundId.toString()))
                .andExpect(jsonPath("$.roundNumber").value(1));

        verify(roundService).startRound(eq(roundId), any(AdminUser.class));
    }

    @Test
    void startRound_admin_round2PreviousNotPublished_returns409() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        when(roundService.startRound(eq(roundId), any(AdminUser.class)))
                .thenThrow(new InvalidStateTransitionException(
                        "Previous round 1 must be RESULTS_PUBLISHED before round 2 can start"));

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roundId\":\"" + roundId + "\"}")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.message")
                        .value("The requested state transition is not allowed"))
                .andExpect(jsonPath("$.details[0].field").value("reason"))
                .andExpect(jsonPath("$.details[0].message").value(
                        "Previous round 1 must be RESULTS_PUBLISHED before round 2 can start"));

        verify(roundService).startRound(eq(roundId), any(AdminUser.class));
    }

    @Test
    void adjustRoundTimer_admin_returns200() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        Instant previousDeadline = Instant.parse("2026-12-08T10:00:00Z");
        Instant newDeadline = previousDeadline.plusSeconds(300);
        Instant adjustedAt = Instant.parse("2026-12-08T09:55:00Z");
        when(roundService.adjustRoundTimer(eq(roundId), eq(300), eq("approved recovery"),
                any(AdminUser.class)))
                .thenReturn(new RoundTimerAdjustmentResponse(
                        roundId, "ADJUSTED", previousDeadline, newDeadline, 300, adjustedAt));

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/timer-adjustment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adjustmentSeconds\":300,\"reason\":\"approved recovery\"}")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roundId").value(roundId.toString()))
                .andExpect(jsonPath("$.status").value("ADJUSTED"))
                .andExpect(jsonPath("$.previousDeadlineAt").value("2026-12-08T10:00:00Z"))
                .andExpect(jsonPath("$.newDeadlineAt").value("2026-12-08T10:05:00Z"))
                .andExpect(jsonPath("$.adjustmentSeconds").value(300))
                .andExpect(jsonPath("$.adjustedAt").value("2026-12-08T09:55:00Z"))
                .andExpect(jsonPath("$.roundNumber").doesNotExist())
                .andExpect(jsonPath("$.deadlineAt").doesNotExist());

        verify(roundService).adjustRoundTimer(
                eq(roundId), eq(300), eq("approved recovery"), any(AdminUser.class));
    }

    @Test
    void adjustRoundTimer_admin_invalidAdjustment_returns400ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        when(roundService.adjustRoundTimer(eq(roundId), eq(0), any(), any(AdminUser.class)))
                .thenThrow(new com.mathverse.common.InvalidRequestException("adjustmentSeconds must be greater than zero"));

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/timer-adjustment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adjustmentSeconds\":0}")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.path").value("/api/v1/admin/rounds/" + roundId + "/timer-adjustment"))
                .andExpect(jsonPath("$.details").isArray());

        verify(roundService).adjustRoundTimer(eq(roundId), eq(0), any(), any(AdminUser.class));
    }

    @Test
    void adjustRoundTimer_admin_invalidState_returns409ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        when(roundService.adjustRoundTimer(eq(roundId), eq(30), any(), any(AdminUser.class)))
                .thenThrow(new InvalidStateTransitionException("Timer can only be adjusted on ACTIVE or PAUSED rounds"));

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/timer-adjustment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adjustmentSeconds\":30}")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.message").value("The requested state transition is not allowed"))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.path").value("/api/v1/admin/rounds/" + roundId + "/timer-adjustment"))
                .andExpect(jsonPath("$.details").isArray());
    }

    @Test
    void adjustRoundTimer_reasonOptional_noEventLeadEvidence() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        Instant previousDeadline = Instant.parse("2026-12-08T10:00:00Z");
        when(roundService.adjustRoundTimer(eq(roundId), eq(30), eq(null), any(AdminUser.class)))
                .thenReturn(new RoundTimerAdjustmentResponse(
                        roundId, "ADJUSTED", previousDeadline, previousDeadline.plusSeconds(30), 30, previousDeadline));

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/timer-adjustment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adjustmentSeconds\":30}")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isOk());

        verify(roundService).adjustRoundTimer(eq(roundId), eq(30), eq(null), any(AdminUser.class));
    }

    @Test
    void pauseRound_admin_returns200WithoutAnyRequestBody() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        Round paused = round(roundId, (short) 1, "Round 1", RoundStatus.PAUSED);
        when(roundService.pauseRound(eq(roundId), any(AdminUser.class))).thenReturn(paused);

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/pause")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roundId").value(roundId.toString()))
                .andExpect(jsonPath("$.status").value("PAUSED"));

        verify(roundService).pauseRound(eq(roundId), any(AdminUser.class));
    }

    @Test
    void pauseRound_admin_invalidState_returns409() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        when(roundService.pauseRound(eq(roundId), any(AdminUser.class)))
                .thenThrow(new InvalidStateTransitionException("Cannot pause round with status PAUSED"));

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/pause")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void resumeRound_admin_returns200WithoutAnyRequestBody() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        Round resumed = round(roundId, (short) 1, "Round 1", RoundStatus.ACTIVE);
        when(roundService.resumeRound(eq(roundId), any(AdminUser.class))).thenReturn(resumed);

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/resume")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roundId").value(roundId.toString()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(roundService).resumeRound(eq(roundId), any(AdminUser.class));
    }

    @Test
    void resumeRound_admin_invalidState_returns409() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        when(roundService.resumeRound(eq(roundId), any(AdminUser.class)))
                .thenThrow(new InvalidStateTransitionException("Cannot resume round; round is not paused"));

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/resume")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void pauseRound_ignoresLegacyAuthorizationBody() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        Round paused = round(roundId, (short) 1, "Round 1", RoundStatus.PAUSED);
        when(roundService.pauseRound(eq(roundId), any(AdminUser.class))).thenReturn(paused);

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/pause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"legacy body\",\"authorization\":{\"authorizedBy\":\"Event Lead\",\"reference\":\"EL-42\"}}")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isOk());

        verify(roundService).pauseRound(eq(roundId), any(AdminUser.class));
    }

    @Test
    void resumeRound_ignoresLegacyAuthorizationBody() throws Exception {
        UUID roundId = UUID.randomUUID();
        AuthPrincipal principal = stubActiveAdmin();
        Round resumed = round(roundId, (short) 1, "Round 1", RoundStatus.ACTIVE);
        when(roundService.resumeRound(eq(roundId), any(AdminUser.class))).thenReturn(resumed);

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/resume")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"authorization\":{\"authorizedBy\":\"Event Lead\",\"reference\":\"EL-42\"}}")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isOk());

        verify(roundService).resumeRound(eq(roundId), any(AdminUser.class));
    }

    @Test
    void closeRound_returnsUnsupportedMediaType() throws Exception {
        UUID roundId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/admin/rounds/" + roundId + "/close")
                        .with(adminAuthentication(stubActiveAdmin()))
                        .with(csrf()))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.message").value("Unsupported content type"))
                .andExpect(jsonPath("$.path").value("/api/v1/admin/rounds/" + roundId + "/close"))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.details").isArray())
                .andExpect(jsonPath("$.details").isEmpty());
    }

    private AuthPrincipal adminPrincipal() {
        return new AuthPrincipal(
                UUID.randomUUID(), "admin-user", "Event Admin", AuthPrincipal.Role.ADMIN);
    }

    private AuthPrincipal stubActiveAdmin() {
        AuthPrincipal principal = adminPrincipal();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(admin.getId()).thenReturn(principal.id());
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(admin));
        return principal;
    }

    private RequestPostProcessor adminAuthentication(AuthPrincipal principal) {
        return authentication(new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority(principal.authority()))));
    }

    private Round round(UUID id, short number, String name, RoundStatus status) {
        Round round = new Round();
        ReflectionTestUtils.setField(round, "id", id);
        round.setRoundName(name);
        round.setRoundNumber(number);
        round.setStatus(status);
        round.setDurationSeconds(3600);
        return round;
    }
}
