package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ConflictException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.CompetitionTeam;
import com.mathverse.competition.CompetitionTeamRepository;
import com.mathverse.auth.TeamSessionRegistry;
import com.mathverse.team.Team;
import com.mathverse.team.TeamImportRecord;
import com.mathverse.team.TeamMember;
import com.mathverse.team.TeamMemberRepository;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamService;
import com.mathverse.team.TeamService.BulkTeamDeleteOutcome;
import com.mathverse.team.TeamService.ProtectedTeamView;
import com.mathverse.team.TeamStatus;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2027-01-10T09:00:00Z");

    @Mock
    private TeamRepository teamRepository;
    @Mock
    private TeamMemberRepository teamMemberRepository;
    @Mock
    private CompetitionTeamRepository competitionTeamRepository;
    @Mock
    private SubmissionRepository submissionRepository;
    @Mock
    private EntityManager primaryEntityManager;
    @Mock
    private EntityManager deletionEntityManager;
    @Mock
    private AuditLogService auditLogService;

    private PasswordEncoder passwordEncoder;
    private TeamService teamService;
    private AdminUser activeAdmin;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        teamService = new TeamService(
                teamRepository,
                teamMemberRepository,
                passwordEncoder,
                auditLogService,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
        activeAdmin = mock(AdminUser.class);
        org.mockito.Mockito.lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
    }

    @Test
    void importTeams_persistsValidTeamsAndMembersWithHashedPasswords() {
        TeamImportRecord record = new TeamImportRecord(
                "TEAM-001",
                "Euler Squad",
                "REG-001",
                "PlainSecret123!",
                List.of(
                        new TeamImportRecord.MemberImportRecord("Alice", "MEM-1"),
                        new TeamImportRecord.MemberImportRecord("Bob", "MEM-2")
                )
        );

        when(teamRepository.existsByTeamLoginId("TEAM-001")).thenReturn(false);
        when(teamRepository.existsByRegistrationReference("REG-001")).thenReturn(false);
        when(teamMemberRepository.existsByMemberRegistrationReference("MEM-1")).thenReturn(false);
        when(teamMemberRepository.existsByMemberRegistrationReference("MEM-2")).thenReturn(false);
        when(teamRepository.save(any(Team.class))).thenAnswer(inv -> inv.getArgument(0));
        when(teamMemberRepository.save(any(TeamMember.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Team> result = teamService.importTeams(List.of(record), activeAdmin);

        assertThat(result).hasSize(1);
        Team saved = result.get(0);
        assertThat(saved.getTeamLoginId()).isEqualTo("TEAM-001");
        assertThat(saved.getStatus()).isEqualTo(TeamStatus.ACTIVE);
        assertThat(saved.getPasswordHash()).isNotEqualTo("PlainSecret123!");
        assertThat(passwordEncoder.matches("PlainSecret123!", saved.getPasswordHash())).isTrue();
        verify(teamMemberRepository, times(2)).save(any(TeamMember.class));
        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin), eq("TEAM_IMPORT_COMPLETED"), eq("TEAM"), eq(null), eq(Map.of("imported_count", 1))
        );
    }

    @Test
    void importTeams_rejectsInvalidTeamSize() {
        TeamImportRecord oneMember = new TeamImportRecord(
                "TEAM-002",
                "Solo",
                null,
                "Pass123!",
                List.of(new TeamImportRecord.MemberImportRecord("OnlyOne", null))
        );

        assertThatThrownBy(() -> teamService.importTeams(List.of(oneMember), activeAdmin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2 to 3 members");
    }

    @Test
    void importTeams_rejectsDuplicateMemberRegistrationReference() {
        TeamImportRecord record = new TeamImportRecord(
                "TEAM-003",
                "Dupes",
                null,
                "Pass123!",
                List.of(
                        new TeamImportRecord.MemberImportRecord("Alice", "DUP-REF"),
                        new TeamImportRecord.MemberImportRecord("Bob", "DUP-REF")
                )
        );
        when(teamMemberRepository.existsByMemberRegistrationReference("DUP-REF")).thenReturn(false);

        assertThatThrownBy(() -> teamService.importTeams(List.of(record), activeAdmin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate member registration reference");
    }

    @Test
    void resetTeamPassword_hashesNewPasswordAndAuditsWithoutLeakingSecret() {
        UUID teamId = UUID.randomUUID();
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getTeamLoginId()).thenReturn("TEAM-010");
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(teamRepository.save(any(Team.class))).thenAnswer(inv -> inv.getArgument(0));

        teamService.resetTeamPassword(teamId, "NewSecurePass99!", "Account recovery", activeAdmin);

        org.mockito.ArgumentCaptor<String> hashCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(team).setPasswordHash(hashCaptor.capture());
        assertThat(hashCaptor.getValue()).isNotEqualTo("NewSecurePass99!");
        assertThat(passwordEncoder.matches("NewSecurePass99!", hashCaptor.getValue())).isTrue();
        verify(team).setUpdatedAt(FIXED_NOW);
        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin),
                eq("ACCOUNT_RECOVERY_COMPLETED"),
                eq("TEAM"),
                eq(teamId),
                eq(Map.of("team_login_id", "TEAM-010", "reason", "Account recovery"))
        );
    }

    @Test
    void importTeams_translatesOnlyKnownImportUniqueConstraintToConflict() {
        TeamImportRecord record = validImportRecord("TEAM-030", "MEM-30", "MEM-31");
        when(teamRepository.existsByTeamLoginId("TEAM-030")).thenReturn(false);
        when(teamRepository.save(any(Team.class))).thenAnswer(inv -> inv.getArgument(0));
        when(teamMemberRepository.save(any(TeamMember.class))).thenAnswer(inv -> inv.getArgument(0));
        ConstraintViolationException knownConstraint = mock(ConstraintViolationException.class);
        when(knownConstraint.getConstraintName()).thenReturn("uq_teams_team_login_id");
        doThrow(new DataIntegrityViolationException("flush failed", knownConstraint))
                .when(teamRepository).flush();

        assertThatThrownBy(() -> teamService.importTeams(List.of(record), activeAdmin))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Import conflicts");
        verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());
    }

    @Test
    void importTeams_doesNotTranslateUnexpectedIntegrityFailure() {
        TeamImportRecord record = validImportRecord("TEAM-031", "MEM-32", "MEM-33");
        when(teamRepository.existsByTeamLoginId("TEAM-031")).thenReturn(false);
        when(teamRepository.save(any(Team.class))).thenAnswer(inv -> inv.getArgument(0));
        when(teamMemberRepository.save(any(TeamMember.class))).thenAnswer(inv -> inv.getArgument(0));
        ConstraintViolationException otherConstraint = mock(ConstraintViolationException.class);
        when(otherConstraint.getConstraintName()).thenReturn("some_unexpected_constraint");
        DataIntegrityViolationException failure =
                new DataIntegrityViolationException("flush failed", otherConstraint);
        doThrow(failure).when(teamRepository).flush();

        assertThatThrownBy(() -> teamService.importTeams(List.of(record), activeAdmin))
                .isSameAs(failure);
        verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());
    }

    @Test
    void importTeams_rejectsPasswordsOverBcrypt72Utf8Bytes() {
        TeamImportRecord record = new TeamImportRecord(
                "TEAM-020",
                "Long Password",
                null,
                "p".repeat(73),
                List.of(
                        new TeamImportRecord.MemberImportRecord("Alice", "MEM-20"),
                        new TeamImportRecord.MemberImportRecord("Bob", "MEM-21")
                )
        );

        assertThatThrownBy(() -> teamService.importTeams(List.of(record), activeAdmin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("72 UTF-8 bytes");
    }

    @Test
    void resetTeamPassword_rejectsPasswordsOverBcrypt72Utf8Bytes() {
        assertThatThrownBy(() -> teamService.resetTeamPassword(
                UUID.randomUUID(), "p".repeat(73), "Account recovery", activeAdmin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("72 UTF-8 bytes");
    }

    @Test
    void resetTeamPassword_rejectsBlankOrOverlongReason() {
        assertThatThrownBy(() -> teamService.resetTeamPassword(
                UUID.randomUUID(), "NewSecurePass99!", " ", activeAdmin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reason must not be blank");

        assertThatThrownBy(() -> teamService.resetTeamPassword(
                UUID.randomUUID(), "NewSecurePass99!", "r".repeat(501), activeAdmin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("500 characters or fewer");
    }

    @Test
    void resetTeamPassword_rejectsUnauthorizedOrInactiveAdmin() {
        AdminUser inactiveAdmin = mock(AdminUser.class);
        when(inactiveAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);

        assertThatThrownBy(() -> teamService.resetTeamPassword(
                UUID.randomUUID(), "NewPass1!", "Account recovery", inactiveAdmin))
                .isInstanceOf(SecurityException.class);

        verifyNoInteractions(teamRepository, auditLogService);
    }

    private static TeamImportRecord validImportRecord(String loginId, String member1, String member2) {
        return new TeamImportRecord(
                loginId,
                "Valid Squad",
                null,
                "Pass123!",
                List.of(
                        new TeamImportRecord.MemberImportRecord("Alice", member1),
                        new TeamImportRecord.MemberImportRecord("Bob", member2)
                )
        );
    }

    // ---------------------------------------------------------------
    // Bulk eligible-team deletion
    // ---------------------------------------------------------------

    private TeamService bulkDeleteService() {
        TeamService service = new TeamService(
                teamRepository, teamMemberRepository, passwordEncoder, auditLogService,
                competitionTeamRepository, submissionRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC), new TeamSessionRegistry());
        ReflectionTestUtils.setField(service, "entityManager", primaryEntityManager);
        ReflectionTestUtils.setField(service, "deletionEntityManager", deletionEntityManager);
        return service;
    }

    private static Team team(UUID id, String loginId, String name) {
        Team team = mock(Team.class);
        org.mockito.Mockito.lenient().when(team.getId()).thenReturn(id);
        org.mockito.Mockito.lenient().when(team.getTeamLoginId()).thenReturn(loginId);
        org.mockito.Mockito.lenient().when(team.getTeamName()).thenReturn(name);
        return team;
    }

    /**
     * Stubs native COUNT queries so that each team is protected iff it is mapped to
     * a table in {@code protectedByTable}; the count is 1 for that table and 0 for
     * all others, simulating exactly one historical reference category.
     */
    private void stubProtectionCounts(EntityManager em, Map<UUID, String> protectedByTable) {
        AtomicReference<UUID> currentId = new AtomicReference<>();
        when(em.createNativeQuery(anyString())).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            Query q = mock(Query.class);
            when(q.setParameter(anyString(), any())).thenAnswer(inv2 -> {
                currentId.set((UUID) inv2.getArgument(1));
                return q;
            });
            when(q.getSingleResult()).thenAnswer(inv2 -> {
                UUID id = currentId.get();
                String table = protectedByTable.get(id);
                long count = (table != null && sql.contains(table)) ? 1L : 0L;
                return count;
            });
            return q;
        });
    }

    private void stubFind(EntityManager em, Team team) {
        when(em.find(Team.class, team.getId())).thenReturn(team);
    }

    private void stubNoMembers(EntityManager em) {
        lenient().when(em.createQuery(anyString(), any())).thenAnswer(invocation -> {
            TypedQuery<TeamMember> q = mock(TypedQuery.class);
            when(q.setParameter(anyString(), any())).thenReturn(q);
            when(q.getResultList()).thenReturn(List.of());
            return q;
        });
    }

    @Test
    void previewEligibleTeams_splitsEligibleAndProtectedTeams() {
        UUID eligibleId = UUID.randomUUID();
        UUID protectedId = UUID.randomUUID();
        Team eligible = team(eligibleId, "ELIGIBLE-01", "Eligible Team");
        Team protectedTeam = team(protectedId, "PROTECTED-01", "Protected Team");
        stubProtectionCounts(primaryEntityManager, Map.of(protectedId, "competition_teams"));
        stubFind(primaryEntityManager, eligible);
        stubFind(primaryEntityManager, protectedTeam);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().previewEligibleTeams(
                List.of(eligibleId, protectedId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(1);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams())
                .extracting(ProtectedTeamView::teamLoginId)
                .containsExactly("PROTECTED-01");
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("competitions");
    }

    @Test
    void previewProtectsRoundScoresTeam() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "RS-TEAM", "Round Scores Team");
        stubProtectionCounts(primaryEntityManager, Map.of(teamId, "round_scores"));
        stubFind(primaryEntityManager, team);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().previewEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("scores");
    }

    @Test
    void previewEligibleTeams_unknownTeamThrows() {
        UUID id = UUID.randomUUID();
        stubProtectionCounts(primaryEntityManager, Map.of());
        when(primaryEntityManager.find(Team.class, id)).thenReturn(null);

        assertThatThrownBy(() -> bulkDeleteService().previewEligibleTeams(List.of(id), activeAdmin))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void deleteEligibleTeams_rejectsNullAndDuplicateIds() {
        UUID id = UUID.randomUUID();

        List<UUID> withNull = new ArrayList<>(List.of(id));
        withNull.set(0, null);
        assertThatThrownBy(() -> bulkDeleteService().deleteEligibleTeams(withNull, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);

        assertThatThrownBy(() -> bulkDeleteService().deleteEligibleTeams(List.of(id, id), activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void deleteEligibleTeams_requiresActiveAdmin() {
        AdminUser inactiveAdmin = mock(AdminUser.class);
        when(inactiveAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);

        assertThatThrownBy(() -> bulkDeleteService().deleteEligibleTeams(List.of(), inactiveAdmin))
                .isInstanceOf(SecurityException.class);

        verifyNoInteractions(teamRepository, teamMemberRepository, competitionTeamRepository, auditLogService,
                primaryEntityManager, deletionEntityManager);
    }

    @Test
    void deleteEligibleTeams_deletesEligibleTeamsAndProtectsTeamsLinkedToCompetition() {
        UUID eligibleId = UUID.randomUUID();
        UUID protectedId = UUID.randomUUID();
        Team eligible = team(eligibleId, "ELIGIBLE-02", "Eligible Team");
        Team protectedTeam = team(protectedId, "PROTECTED-02", "Protected Team");
        TeamMember member = mock(TeamMember.class);
        stubProtectionCounts(deletionEntityManager, Map.of(protectedId, "competition_teams"));
        stubFind(deletionEntityManager, eligible);
        stubFind(deletionEntityManager, protectedTeam);
        stubEligibleDeletion(deletionEntityManager, eligible, List.of(member));

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(
                    List.of(eligibleId, protectedId), activeAdmin);

            assertThat(outcome.eligibleCount()).isEqualTo(1);
            assertThat(outcome.protectedCount()).isEqualTo(1);
            assertThat(outcome.protectedTeams())
                    .extracting(ProtectedTeamView::teamLoginId)
                    .containsExactly("PROTECTED-02");
            // The audit event is registered as an after-commit synchronization, not fired yet.
            verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).hasSize(1);
            for (TransactionSynchronization sync : syncs) {
                sync.afterCommit();
            }
            verify(auditLogService, times(1)).recordAdminEvent(
                    eq(activeAdmin), eq("TEAMS_BULK_DELETED"), eq("TEAM"), eq(null), any(Map.class));

            verify(deletionEntityManager).remove(eligible);
            verify(deletionEntityManager).remove(member);
            verify(deletionEntityManager, never()).remove(protectedTeam);
            verify(deletionEntityManager).flush();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void teamWithSubmissionsIsProtectedAndNotDeleted() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "SUBMISSION-TEAM", "Submission Team");
        stubProtectionCounts(deletionEntityManager, Map.of(teamId, "submissions"));
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams())
                .extracting(ProtectedTeamView::teamLoginId)
                .containsExactly("SUBMISSION-TEAM");
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("submissions");
        verify(deletionEntityManager, never()).remove(team);
    }

    @Test
    void teamWithoutSubmissionsCanBeDeleted() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "ELIGIBLE-TEAM", "Eligible Team");
        stubProtectionCounts(deletionEntityManager, Map.of());
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

            assertThat(outcome.eligibleCount()).isEqualTo(1);
            assertThat(outcome.protectedCount()).isEqualTo(0);
            verify(deletionEntityManager).remove(team);
            verify(deletionEntityManager).flush();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void submissionRecordsRemainProtectedAfterDeletionAttempt() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "SUBMISSION-TEAM2", "Submission Team 2");
        stubProtectionCounts(deletionEntityManager, Map.of(teamId, "submissions"));
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        verify(deletionEntityManager, never()).remove(team);
    }

    @Test
    void previewCorrectlySeparatesEligibleAndProtectedTeams() {
        UUID eligibleId = UUID.randomUUID();
        UUID submissionProtectedId = UUID.randomUUID();
        UUID competitionProtectedId = UUID.randomUUID();
        Team eligible = team(eligibleId, "ELIGIBLE-TEAM2", "Eligible Team");
        Team teamWithSubmissions = team(submissionProtectedId, "SUBMISSION-PROTECTED", "Submission Protected");
        Team teamWithCompetition = team(competitionProtectedId, "COMPETITION-PROTECTED", "Competition Protected");
        stubProtectionCounts(primaryEntityManager, Map.of(
                submissionProtectedId, "submissions",
                competitionProtectedId, "competition_teams"));
        stubFind(primaryEntityManager, eligible);
        stubFind(primaryEntityManager, teamWithSubmissions);
        stubFind(primaryEntityManager, teamWithCompetition);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().previewEligibleTeams(
                List.of(eligibleId, submissionProtectedId, competitionProtectedId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(1);
        assertThat(outcome.protectedCount()).isEqualTo(2);
        assertThat(outcome.protectedTeams())
                .extracting(ProtectedTeamView::teamLoginId)
                .containsExactly("SUBMISSION-PROTECTED", "COMPETITION-PROTECTED");
    }

    @Test
    void bulkDeletionWorksForOtherEligibleTeamsWhenSomeAreProtected() {
        UUID eligibleId1 = UUID.randomUUID();
        UUID eligibleId2 = UUID.randomUUID();
        UUID protectedId = UUID.randomUUID();
        Team eligible1 = team(eligibleId1, "ELIGIBLE-OTHER1", "Eligible Other 1");
        Team eligible2 = team(eligibleId2, "ELIGIBLE-OTHER2", "Eligible Other 2");
        Team protectedTeam = team(protectedId, "PROTECTED-FOR-BULK", "Protected For Bulk");
        stubProtectionCounts(primaryEntityManager, Map.of(protectedId, "competition_teams"));
        stubFind(primaryEntityManager, eligible1);
        stubFind(primaryEntityManager, eligible2);
        stubFind(primaryEntityManager, protectedTeam);
        stubProtectionCounts(deletionEntityManager, Map.of(protectedId, "competition_teams"));
        stubFind(deletionEntityManager, eligible1);
        stubFind(deletionEntityManager, eligible2);
        stubFind(deletionEntityManager, protectedTeam);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome preview = bulkDeleteService().previewEligibleTeams(
                List.of(eligibleId1, eligibleId2, protectedId), activeAdmin);

        assertThat(preview.eligibleCount()).isEqualTo(2);
        assertThat(preview.protectedCount()).isEqualTo(1);

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(
                    List.of(eligibleId1, eligibleId2, protectedId), activeAdmin);

            assertThat(outcome.eligibleCount()).isEqualTo(2);
            assertThat(outcome.protectedCount()).isEqualTo(1);
            verify(deletionEntityManager).remove(eligible1);
            verify(deletionEntityManager).remove(eligible2);
            verify(deletionEntityManager, never()).remove(protectedTeam);
            verify(deletionEntityManager).flush();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void teamLinkedToRoundParticipationIsProtected() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "RP-TEAM", "Round Participation Team");
        stubProtectionCounts(deletionEntityManager, Map.of(teamId, "round_participation"));
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("participation");
        verify(deletionEntityManager, never()).remove(team);
    }

    @Test
    void teamWithQualificationsIsProtected() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "Q-TEAM", "Qualification Team");
        stubProtectionCounts(deletionEntityManager, Map.of(teamId, "qualifications"));
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("qualification");
        verify(deletionEntityManager, never()).remove(team);
    }

    @Test
    void teamWithRoundScoresIsProtected() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "RS2-TEAM", "Round Score Team");
        stubProtectionCounts(deletionEntityManager, Map.of(teamId, "round_scores"));
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("scores");
        verify(deletionEntityManager, never()).remove(team);
    }

    @Test
    void teamAsTieBreakWinnerIsProtected() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "WINNER-TEAM", "Tie Break Winner Team");
        stubProtectionCounts(deletionEntityManager, Map.of(teamId, "tie_breaks"));
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("tie-break winner");
        verify(deletionEntityManager, never()).remove(team);
    }

    @Test
    void teamLinkedToTieBreakParticipantsIsProtected() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "TBP-TEAM", "Tie Break Participant Team");
        stubProtectionCounts(deletionEntityManager, Map.of(teamId, "tie_break_participants"));
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("tie-break participation");
        verify(deletionEntityManager, never()).remove(team);
    }

    @Test
    void teamReferencedInAuditHistoryIsProtected() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "AUDIT-TEAM", "Audit History Team");
        stubProtectionCounts(deletionEntityManager, Map.of(teamId, "audit_logs"));
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

        assertThat(outcome.eligibleCount()).isEqualTo(0);
        assertThat(outcome.protectedCount()).isEqualTo(1);
        assertThat(outcome.protectedTeams().get(0).reason())
                .contains("audit history");
        verify(deletionEntityManager, never()).remove(team);
    }

    @Test
    void mixedBatchDeletesEligibleAndProtectsMultipleReferenceCategories() {
        UUID eligibleId = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        UUID rpId = UUID.randomUUID();
        UUID winnerId = UUID.randomUUID();
        Team eligible = team(eligibleId, "ELIGIBLE-MIX", "Eligible Mix");
        Team submissionTeam = team(submissionId, "SUB-MIX", "Submission Mix");
        Team rpTeam = team(rpId, "RP-MIX", "Round Participation Mix");
        Team winnerTeam = team(winnerId, "WINNER-MIX", "Tie Break Winner Mix");
        stubProtectionCounts(deletionEntityManager, Map.of(
                submissionId, "submissions",
                rpId, "round_participation",
                winnerId, "tie_breaks"));
        stubFind(deletionEntityManager, eligible);
        stubFind(deletionEntityManager, submissionTeam);
        stubFind(deletionEntityManager, rpTeam);
        stubFind(deletionEntityManager, winnerTeam);
        stubNoMembers(deletionEntityManager);

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(
                    List.of(eligibleId, submissionId, rpId, winnerId), activeAdmin);

            assertThat(outcome.eligibleCount()).isEqualTo(1);
            assertThat(outcome.protectedCount()).isEqualTo(3);
            verify(deletionEntityManager).remove(eligible);
            verify(deletionEntityManager, never()).remove(submissionTeam);
            verify(deletionEntityManager, never()).remove(rpTeam);
            verify(deletionEntityManager, never()).remove(winnerTeam);
            verify(deletionEntityManager).flush();
            verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());

            TransactionSynchronizationManager.getSynchronizations().forEach(
                    TransactionSynchronization::afterCommit);
            verify(auditLogService, times(1)).recordAdminEvent(
                    eq(activeAdmin), eq("TEAMS_BULK_DELETED"), eq("TEAM"), eq(null), any(Map.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void unexpectedFkViolationRollsBackEntireBatchAndNoAudit() {
        UUID eligibleId = UUID.randomUUID();
        UUID protectedId = UUID.randomUUID();
        Team eligible = team(eligibleId, "ELIGIBLE-FK", "Eligible FK");
        Team protectedTeam = team(protectedId, "PROTECTED-FK", "Protected FK");
        stubProtectionCounts(deletionEntityManager, Map.of(protectedId, "competition_teams"));
        stubFind(deletionEntityManager, eligible);
        stubFind(deletionEntityManager, protectedTeam);
        stubNoMembers(deletionEntityManager);
        doThrow(new DataIntegrityViolationException("FK violation"))
                .when(deletionEntityManager).flush();

        assertThatThrownBy(() -> bulkDeleteService().deleteEligibleTeams(
                List.of(eligibleId, protectedId), activeAdmin))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Deletion was attempted but rolled back; no audit synchronization registered.
        verify(deletionEntityManager).remove(eligible);
        verify(deletionEntityManager, never()).remove(protectedTeam);
        verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());
    }

    @Test
    void auditFiresOnlyAfterCommitNotBefore() {
        UUID teamId = UUID.randomUUID();
        Team team = team(teamId, "ELIGIBLE-AUDIT", "Eligible Audit");
        stubProtectionCounts(deletionEntityManager, Map.of());
        stubFind(deletionEntityManager, team);
        stubNoMembers(deletionEntityManager);

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            bulkDeleteService().deleteEligibleTeams(List.of(teamId), activeAdmin);

            verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).hasSize(1);
            syncs.forEach(TransactionSynchronization::afterCommit);

            verify(auditLogService, times(1)).recordAdminEvent(
                    eq(activeAdmin), eq("TEAMS_BULK_DELETED"), eq("TEAM"), eq(null), any(Map.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void allProtectedBatchProducesNoAuditEvent() {
        UUID protectedId = UUID.randomUUID();
        Team protectedTeam = team(protectedId, "PROTECTED-ALL", "Protected All");
        stubProtectionCounts(deletionEntityManager, Map.of(protectedId, "submissions"));
        stubFind(deletionEntityManager, protectedTeam);
        stubNoMembers(deletionEntityManager);

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            BulkTeamDeleteOutcome outcome = bulkDeleteService().deleteEligibleTeams(List.of(protectedId), activeAdmin);

            assertThat(outcome.eligibleCount()).isEqualTo(0);
            assertThat(outcome.protectedCount()).isEqualTo(1);
            verify(deletionEntityManager, never()).remove(protectedTeam);
            assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
            verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private void stubEligibleDeletion(EntityManager em, Team team, List<TeamMember> members) {
        stubFind(em, team);
        lenient().when(em.createQuery(anyString(), any())).thenAnswer(invocation -> {
            TypedQuery<TeamMember> q = mock(TypedQuery.class);
            when(q.setParameter(anyString(), any())).thenReturn(q);
            when(q.getResultList()).thenReturn(members);
            return q;
        });
    }
}
