package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.team.TeamImportRecord;
import com.mathverse.team.TeamMemberRepository;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TeamServiceSensitiveErrorsTest {

    private static final String SENSITIVE_LOGIN = "SENSITIVE_TEAM_LOGIN_777";

    @Test
    void invalidImportMessages_doNotEchoSensitiveAccountOrCredentialData() {
        TeamService teamService = teamService();
        AdminUser admin = activeAdmin();

        TeamImportRecord missingPassword = new TeamImportRecord(
                SENSITIVE_LOGIN, "Team Alpha", null, null, twoMembers());
        assertMessageSafeAndDoesNotContainSensitiveLogin(() ->
                teamService.importTeams(List.of(missingPassword), admin));

        TeamImportRecord wrongMemberCount = new TeamImportRecord(
                SENSITIVE_LOGIN, "Team Alpha", null, "CorrectPass1!", List.of());
        assertMessageSafeAndDoesNotContainSensitiveLogin(() ->
                teamService.importTeams(List.of(wrongMemberCount), admin));

        TeamImportRecord oversizedPassword = new TeamImportRecord(
                SENSITIVE_LOGIN, "Team Alpha", null, "x".repeat(73), twoMembers());
        assertThatThrownBy(() -> teamService.importTeams(List.of(oversizedPassword), admin))
                .isInstanceOf(InvalidRequestException.class)
                .satisfies(error -> {
                    String message = error.getMessage();
                    assertThat(message).doesNotContain(SENSITIVE_LOGIN);
                    assertThat(message).doesNotContain("x".repeat(73));
                });
    }

    private static void assertMessageSafeAndDoesNotContainSensitiveLogin(ThrowingRunnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(InvalidRequestException.class)
                .satisfies(error -> {
                    String message = error.getMessage();
                    assertThat(message).doesNotContain(SENSITIVE_LOGIN);
                    assertThat(message).doesNotContain("CorrectPass1!");
                });
    }

    private static TeamService teamService() {
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode(org.mockito.ArgumentMatchers.any(CharSequence.class)))
                .thenReturn("stored-hash");
        return new TeamService(
                mock(TeamRepository.class),
                mock(TeamMemberRepository.class),
                passwordEncoder,
                mock(AuditLogService.class));
    }

    private static AdminUser activeAdmin() {
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        return admin;
    }

    private static List<TeamImportRecord.MemberImportRecord> twoMembers() {
        return List.of(
                new TeamImportRecord.MemberImportRecord("Member One", null),
                new TeamImportRecord.MemberImportRecord("Member Two", null));
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
