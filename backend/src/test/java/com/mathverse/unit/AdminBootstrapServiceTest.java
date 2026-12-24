package com.mathverse.unit;

import com.mathverse.admin.AdminBootstrapOutcome;
import com.mathverse.admin.AdminBootstrapService;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminBootstrapServiceTest {

    @Mock
    private AdminUserRepository adminUserRepository;
    @Mock
    private AuditLogService auditLogService;

    private PasswordEncoder passwordEncoder;
    private AdminBootstrapService adminBootstrapService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        adminBootstrapService = new AdminBootstrapService(adminUserRepository, passwordEncoder, auditLogService);
    }

    @Test
    void createsExactlyOneActiveAdminWithBcryptPasswordWhenNoActiveAdminExists() {
        String rawPassword = "BootstrapTestPass1!";
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(false);
        when(adminUserRepository.existsByUsername("bootstrap-admin")).thenReturn(false);
        when(adminUserRepository.saveAndFlush(any(AdminUser.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AdminBootstrapOutcome outcome = adminBootstrapService.bootstrapInitialAdmin("  bootstrap-admin  ", rawPassword);

        assertThat(outcome).isEqualTo(AdminBootstrapOutcome.CREATED);

        ArgumentCaptor<AdminUser> savedCaptor = ArgumentCaptor.forClass(AdminUser.class);
        verify(adminUserRepository).saveAndFlush(savedCaptor.capture());
        AdminUser saved = savedCaptor.getValue();

        assertThat(saved.getUsername()).isEqualTo("bootstrap-admin");
        assertThat(saved.getDisplayName()).isNotBlank();
        assertThat(saved.getStatus()).isEqualTo(AdminUserStatus.ACTIVE);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();
        assertThat(saved.getPasswordHash())
                .as("only a BCrypt hash may be persisted, never the raw password")
                .isNotEqualTo(rawPassword)
                .startsWith("$2");
        assertThat(passwordEncoder.matches(rawPassword, saved.getPasswordHash())).isTrue();
        assertThat(passwordEncoder.matches("wrong-password", saved.getPasswordHash())).isFalse();

        verify(adminUserRepository).acquireBootstrapWriteLock();
    }

    @Test
    void skipsEverythingWhenAnActiveAdminAlreadyExists() {
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(true);

        AdminBootstrapOutcome outcome =
                adminBootstrapService.bootstrapInitialAdmin("another-admin", "AnotherPass1!");

        assertThat(outcome).isEqualTo(AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS);
        verify(adminUserRepository, never()).saveAndFlush(any());
        verify(adminUserRepository, never()).acquireBootstrapWriteLock();
        verify(adminUserRepository, never()).existsByUsername(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void activeAdminCheckRunsBeforeCredentialChecks() {
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(true);

        AdminBootstrapOutcome outcome = adminBootstrapService.bootstrapInitialAdmin(null, null);

        assertThat(outcome).isEqualTo(AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS);
        verify(adminUserRepository, never()).saveAndFlush(any());
    }

    static Stream<Arguments> missingCredentials() {
        return Stream.of(
                Arguments.of(null, null),
                Arguments.of(null, "SomePass1!"),
                Arguments.of("some-admin", null),
                Arguments.of("", "SomePass1!"),
                Arguments.of("   ", "SomePass1!"),
                Arguments.of("some-admin", ""),
                Arguments.of("some-admin", "   ")
        );
    }

    @ParameterizedTest
    @MethodSource("missingCredentials")
    void doesNotCreateAdminWhenCredentialsNotProvided(String username, String rawPassword) {
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(false);

        AdminBootstrapOutcome outcome = adminBootstrapService.bootstrapInitialAdmin(username, rawPassword);

        assertThat(outcome).isEqualTo(AdminBootstrapOutcome.SKIPPED_CREDENTIALS_NOT_PROVIDED);
        verify(adminUserRepository, never()).saveAndFlush(any());
        verify(adminUserRepository, never()).acquireBootstrapWriteLock();
        verifyNoInteractions(auditLogService);
    }

    @Test
    void skipsWhenUsernameIsTakenByAnInactiveAdmin() {
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(false);
        when(adminUserRepository.existsByUsername("taken-admin")).thenReturn(true);

        AdminBootstrapOutcome outcome = adminBootstrapService.bootstrapInitialAdmin("taken-admin", "SomePass1!");

        assertThat(outcome).isEqualTo(AdminBootstrapOutcome.SKIPPED_USERNAME_CONFLICT);
        verify(adminUserRepository, never()).saveAndFlush(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void rechecksActiveAdminUnderLockBeforeInserting() {
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(false, true);

        AdminBootstrapOutcome outcome = adminBootstrapService.bootstrapInitialAdmin("bootstrap-admin", "SomePass1!");

        assertThat(outcome).isEqualTo(AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS);
        verify(adminUserRepository).acquireBootstrapWriteLock();
        verify(adminUserRepository, never()).saveAndFlush(any());
        verify(adminUserRepository, never()).existsByUsername(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void rejectsOverlongUsernameWithoutLeakingValue() {
        String overlong = "a".repeat(101);
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(false);

        assertThatThrownBy(() -> adminBootstrapService.bootstrapInitialAdmin(overlong, "SomePass1!"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Admin bootstrap username exceeds maximum length")
                .hasMessageNotContaining(overlong);
        verify(adminUserRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsPasswordOverBcryptByteLimitWithoutLeakingValue() {
        String overlong = "x".repeat(73);
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(false);

        assertThatThrownBy(() -> adminBootstrapService.bootstrapInitialAdmin("bootstrap-admin", overlong))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Admin bootstrap password exceeds maximum length")
                .hasMessageNotContaining(overlong);
        verify(adminUserRepository, never()).saveAndFlush(any());
    }

    @Test
    void writesAuditEventWithoutCredentialsOnlyOnCreation() {
        when(adminUserRepository.existsByStatus(AdminUserStatus.ACTIVE)).thenReturn(false);
        when(adminUserRepository.existsByUsername("audit-admin")).thenReturn(false);
        when(adminUserRepository.saveAndFlush(any(AdminUser.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminBootstrapService.bootstrapInitialAdmin("audit-admin", "AuditPass1!");

        verify(auditLogService).recordSystemEvent(
                eq("ADMIN_BOOTSTRAP_CREATED"),
                eq("ADMIN_USER"),
                any(),
                eq(Map.of("source", "INITIAL_BOOTSTRAP"))
        );
    }
}
