package com.mathverse.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.auth.TeamSessionRegistry;
import com.mathverse.common.AccountInactiveException;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ActiveTeamSessionGuardFilterTest {

    @Mock
    private TeamRepository teamRepository;

    @Mock
    private TeamSessionRegistry teamSessionRegistry;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void inactiveTeamPrincipal_isRejectedWithAccountInactiveAndSessionInvalidated() throws Exception {
        UUID teamId = UUID.randomUUID();
        Team team = mock(Team.class);
        when(team.getStatus()).thenReturn(TeamStatus.INACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));

        AuthPrincipal principal = new AuthPrincipal(teamId, "TEAM-001", "Team One", AuthPrincipal.Role.TEAM);
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_TEAM")));
        SecurityContextHolder.getContext().setAuthentication(authentication);

        MockHttpSession session = new MockHttpSession();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        request.setRequestURI("/api/v1/team/competition");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        ActiveTeamSessionGuardFilter filter = new ActiveTeamSessionGuardFilter(teamRepository, teamSessionRegistry, objectMapper);
        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        verify(teamSessionRegistry).deregisterSession(session);
        assertThat(session.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(AccountInactiveException.HTTP_STATUS.value());
        assertThat(response.getContentType()).contains("application/json");

        var body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.path("code").asText()).isEqualTo(AccountInactiveException.CODE);
        assertThat(body.path("message").asText()).isEqualTo(AccountInactiveException.MESSAGE);
        assertThat(body.path("path").asText()).isEqualTo("/api/v1/team/competition");
        assertThat(body.path("status").asInt()).isEqualTo(AccountInactiveException.HTTP_STATUS.value());
    }

    @Test
    void activeTeamPrincipal_continuesChain() throws Exception {
        UUID teamId = UUID.randomUUID();
        Team team = mock(Team.class);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));

        AuthPrincipal principal = new AuthPrincipal(teamId, "TEAM-001", "Team One", AuthPrincipal.Role.TEAM);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_TEAM"))));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/api/v1/team/competition");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        new ActiveTeamSessionGuardFilter(teamRepository, teamSessionRegistry, objectMapper)
                .doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(teamSessionRegistry, never()).deregisterSession(org.mockito.ArgumentMatchers.any());
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void nonTeamPrincipal_isIgnored() throws Exception {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin", "Admin", AuthPrincipal.Role.ADMIN);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        new ActiveTeamSessionGuardFilter(teamRepository, teamSessionRegistry, objectMapper)
                .doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(teamRepository, never()).findById(org.mockito.ArgumentMatchers.any());
    }
}