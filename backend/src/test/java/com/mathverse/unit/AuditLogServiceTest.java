package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.audit.AuditLog;
import com.mathverse.audit.AuditLogRepository;
import com.mathverse.audit.AuditLogService;
import com.mathverse.team.Team;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditLogServiceTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2027-01-15T10:15:30Z");

    @Mock
    private AuditLogRepository auditLogRepository;

    private AuditLogService auditLogService;

    @BeforeEach
    void setUp() {
        auditLogService = new AuditLogService(auditLogRepository, Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC));
    }

    @Test
    void recordAdminEvent_persistsAuditLogWithServerTimestampAndDetails() {
        AdminUser admin = mock(AdminUser.class);
        UUID roundId = UUID.randomUUID();
        Map<String, Object> details = Map.of("reason", "Technical interruption", "remaining_seconds", 300);
        when(auditLogRepository.save(any(AuditLog.class))).thenAnswer(inv -> inv.getArgument(0));

        AuditLog saved = auditLogService.recordAdminEvent(
                admin, "GLOBAL_PAUSE_EXECUTED", "ROUND", roundId, details
        );

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(captor.capture());

        AuditLog captured = captor.getValue();
        assertThat(captured.getId()).isNull();
        assertThat(captured.getActorAdmin()).isSameAs(admin);
        assertThat(captured.getActorTeam()).isNull();
        assertThat(captured.getAction()).isEqualTo("GLOBAL_PAUSE_EXECUTED");
        assertThat(captured.getEntityType()).isEqualTo("ROUND");
        assertThat(captured.getEntityId()).isEqualTo(roundId);
        assertThat(captured.getDetails()).containsExactlyInAnyOrderEntriesOf(details);
        assertThat(captured.getCreatedAt()).isEqualTo(FIXED_INSTANT);
        assertThat(saved).isSameAs(captured);
    }

    @Test
    void recordTeamEvent_persistsTeamActorAndNullAdmin() {
        Team team = mock(Team.class);
        UUID teamId = UUID.randomUUID();
        when(auditLogRepository.save(any(AuditLog.class))).thenAnswer(inv -> inv.getArgument(0));

        AuditLog saved = auditLogService.recordTeamEvent(team, "TEAM_LOGIN", "TEAM", teamId, null);

        assertThat(saved.getActorAdmin()).isNull();
        assertThat(saved.getActorTeam()).isSameAs(team);
        assertThat(saved.getAction()).isEqualTo("TEAM_LOGIN");
        assertThat(saved.getDetails()).isNull();
        assertThat(saved.getCreatedAt()).isEqualTo(FIXED_INSTANT);
    }

    @Test
    void recordSystemEvent_allowsNullableActors() {
        UUID roundId = UUID.randomUUID();
        when(auditLogRepository.save(any(AuditLog.class))).thenAnswer(inv -> inv.getArgument(0));

        AuditLog saved = auditLogService.recordSystemEvent("ROUND_CLOSED", "ROUND", roundId, Map.of("automatic", true));

        assertThat(saved.getActorAdmin()).isNull();
        assertThat(saved.getActorTeam()).isNull();
        assertThat(saved.getAction()).isEqualTo("ROUND_CLOSED");
        assertThat(saved.getEntityType()).isEqualTo("ROUND");
        assertThat(saved.getEntityId()).isEqualTo(roundId);
    }

    @Test
    void recordEvent_rejectsSensitiveCredentialKeysInTopLevelAndNestedDetails() {
        AdminUser admin = mock(AdminUser.class);

        assertThatThrownBy(() -> auditLogService.recordAdminEvent(
                admin, "ADMIN_LOGIN", "ADMIN_USER", UUID.randomUUID(), Map.of("password", "secret123")
        )).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Sensitive credential key");

        assertThatThrownBy(() -> auditLogService.recordAdminEvent(
                admin,
                "TEAM_IMPORT_COMPLETED",
                "TEAM",
                UUID.randomUUID(),
                Map.of("rows", List.of(Map.of("token", "abc")))
        )).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Sensitive credential key");

        verifyNoInteractions(auditLogRepository);
    }

    @Test
    void recordEvent_rejectsPasswordResetCredentialAliases() {
        AdminUser admin = mock(AdminUser.class);

        for (String key : List.of(
                "newTemporaryPassword",
                "new_temporary_password",
                "temporaryPassword",
                "newPassword",
                "reset_password",
                "currentPassword")) {
            assertThatThrownBy(() -> auditLogService.recordAdminEvent(
                    admin, "ACCOUNT_RECOVERY_COMPLETED", "TEAM", UUID.randomUUID(),
                    Map.of(key, "secret123")))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Sensitive credential key");
        }

        verifyNoInteractions(auditLogRepository);
    }

    @Test
    void recordEvent_propagatesRepositoryFailure() {
        when(auditLogRepository.save(any(AuditLog.class))).thenThrow(new RuntimeException("DB unavailable"));

        assertThatThrownBy(() -> auditLogService.recordSystemEvent("ROUND_CLOSED", "ROUND", UUID.randomUUID(), null))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("DB unavailable");
    }
}
