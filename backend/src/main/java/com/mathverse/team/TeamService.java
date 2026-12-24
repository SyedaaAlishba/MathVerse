package com.mathverse.team;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.auth.TeamSessionRegistry;
import com.mathverse.competition.CompetitionTeamRepository;
import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.mathverse.submission.SubmissionRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class TeamService {

    private static final int MIN_TEAM_SIZE = 2;
    private static final int MAX_TEAM_SIZE = 3;
    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_REASON_LENGTH = 500;
    private static final List<String> TEAM_SORT_FIELDS = List.of(
            "teamLoginId", "teamName", "status", "createdAt", "updatedAt");
    private static final Set<String> IMPORT_UNIQUE_CONSTRAINTS = Set.of(
            "uq_teams_team_login_id",
            "uq_teams_registration_reference",
            "uq_team_members_registration_reference");

    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final CompetitionTeamRepository competitionTeamRepository;
    private final SubmissionRepository submissionRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;
    private final TeamSessionRegistry teamSessionRegistry;
    private final Clock clock;

    @PersistenceContext
    private EntityManager entityManager;

    @PersistenceContext(unitName = "mathverseCompetitionDeletion")
    private EntityManager deletionEntityManager;

    public TeamService(
            TeamRepository teamRepository,
            TeamMemberRepository teamMemberRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService
    ) {
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.teamMemberRepository = Objects.requireNonNull(teamMemberRepository, "teamMemberRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.competitionTeamRepository = null;
        this.submissionRepository = null;
        this.teamSessionRegistry = new TeamSessionRegistry();
        this.clock = Clock.systemUTC();
    }

    public TeamService(
            TeamRepository teamRepository,
            TeamMemberRepository teamMemberRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService,
            TeamSessionRegistry teamSessionRegistry
    ) {
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.teamMemberRepository = Objects.requireNonNull(teamMemberRepository, "teamMemberRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.competitionTeamRepository = null;
        this.submissionRepository = null;
        this.teamSessionRegistry = Objects.requireNonNull(teamSessionRegistry, "teamSessionRegistry must not be null");
        this.clock = Clock.systemUTC();
    }

    public TeamService(
            TeamRepository teamRepository,
            TeamMemberRepository teamMemberRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService,
            Clock clock
    ) {
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.teamMemberRepository = Objects.requireNonNull(teamMemberRepository, "teamMemberRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.competitionTeamRepository = null;
        this.submissionRepository = null;
        this.teamSessionRegistry = new TeamSessionRegistry();
        this.clock = clock;
    }

    public TeamService(
            TeamRepository teamRepository,
            TeamMemberRepository teamMemberRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService,
            CompetitionTeamRepository competitionTeamRepository,
            Clock clock,
            TeamSessionRegistry teamSessionRegistry
    ) {
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.teamMemberRepository = Objects.requireNonNull(teamMemberRepository, "teamMemberRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.competitionTeamRepository = competitionTeamRepository;
        this.submissionRepository = null;
        this.teamSessionRegistry = Objects.requireNonNull(teamSessionRegistry, "teamSessionRegistry must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Autowired
    public TeamService(
            TeamRepository teamRepository,
            TeamMemberRepository teamMemberRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService,
            CompetitionTeamRepository competitionTeamRepository,
            SubmissionRepository submissionRepository,
            Clock clock,
            TeamSessionRegistry teamSessionRegistry
    ) {
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.teamMemberRepository = Objects.requireNonNull(teamMemberRepository, "teamMemberRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.competitionTeamRepository = competitionTeamRepository;
        this.submissionRepository = submissionRepository;
        this.teamSessionRegistry = Objects.requireNonNull(
                teamSessionRegistry, "teamSessionRegistry must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public List<Team> importTeams(List<TeamImportRecord> records, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (records == null || records.isEmpty()) {
            throw new InvalidRequestException("Import batch must contain at least one team");
        }

        Set<String> seenLoginIds = new HashSet<>();
        Set<String> seenTeamRefs = new HashSet<>();
        Set<String> seenMemberRefs = new HashSet<>();
        Instant now = Instant.now(clock);
        List<Team> importedTeams = new ArrayList<>(records.size());

        try {
            for (TeamImportRecord record : records) {
                validateImportRecord(record, seenLoginIds, seenTeamRefs, seenMemberRefs);

                Team team = new Team();
                team.setTeamLoginId(record.teamLoginId().trim());
                team.setTeamName(record.teamName().trim());
                team.setRegistrationReference(normalizeNullable(record.registrationReference()));
                team.setPasswordHash(passwordEncoder.encode(record.rawPassword()));
                team.setStatus(TeamStatus.ACTIVE);
                team.setCreatedAt(now);
                team.setUpdatedAt(now);

                Team savedTeam = teamRepository.save(team);
                for (TeamImportRecord.MemberImportRecord memberRecord : record.members()) {
                    TeamMember member = new TeamMember();
                    member.setTeam(savedTeam);
                    member.setMemberName(memberRecord.memberName().trim());
                    member.setMemberRegistrationReference(normalizeNullable(memberRecord.memberRegistrationReference()));
                    member.setCreatedAt(now);
                    teamMemberRepository.save(member);
                }
                importedTeams.add(savedTeam);
            }

            // Force unique-constraint failures to surface inside this transaction so the
            // expected import conflicts can be translated narrowly. Unexpected integrity
            // failures are rethrown and remain 500s without SQL details.
            teamRepository.flush();
        } catch (DataIntegrityViolationException exception) {
            if (isExpectedImportUniqueViolation(exception)) {
                throw new ConflictException("Import conflicts with existing team data");
            }
            throw exception;
        }

        auditLogService.recordAdminEvent(
                actingAdmin,
                "TEAM_IMPORT_COMPLETED",
                "TEAM",
                null,
                Map.of("imported_count", importedTeams.size())
        );
        return importedTeams;
    }

    @Transactional
    public TeamPasswordResetResult resetTeamPassword(
            UUID teamId,
            String newRawPassword,
            String reason,
            AdminUser actingAdmin
    ) {
        requireActiveAdmin(actingAdmin);
        if (teamId == null) {
            throw new InvalidRequestException("teamId must not be null");
        }
        if (newRawPassword == null || newRawPassword.isBlank()) {
            throw new InvalidRequestException("New password must not be blank");
        }
        if (newRawPassword.getBytes(StandardCharsets.UTF_8).length > CsvImportService.MAX_PASSWORD_UTF8_BYTES) {
            throw new InvalidRequestException(
                    "New password must not exceed " + CsvImportService.MAX_PASSWORD_UTF8_BYTES + " UTF-8 bytes");
        }
        String validReason = requireReason(reason);

        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("Team not found: " + teamId));

        Instant now = Instant.now(clock);
        team.setPasswordHash(passwordEncoder.encode(newRawPassword));
        team.setUpdatedAt(now);
        teamRepository.save(team);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "ACCOUNT_RECOVERY_COMPLETED",
                "TEAM",
                team.getId(),
                Map.of("team_login_id", team.getTeamLoginId(), "reason", validReason)
        );

        // Invalidate only this team's existing authenticated sessions, and only
        // after the password change (and audit record) have committed. Any failure
        // before this point leaves existing sessions untouched.
        scheduleTeamSessionInvalidation(team.getId());
        return new TeamPasswordResetResult(team.getId(), now);
    }

    /**
     * Runs session invalidation after transaction commit when a transaction is
     * active; otherwise runs it immediately. Registered only on the successful
     * path; rollback or earlier failure never reaches it. Concurrent invalidation
     * attempts are safe in {@link TeamSessionRegistry}.
     */
    private void scheduleTeamSessionInvalidation(UUID teamId) {
        Runnable invalidation = () -> teamSessionRegistry.invalidateTeamSessions(teamId);
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidation.run();
                }
            });
        } else {
            invalidation.run();
        }
    }

    @Transactional
    public Team updateTeamStatus(UUID teamId, TeamStatus newStatus, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (teamId == null) {
            throw new InvalidRequestException("teamId must not be null");
        }
        if (newStatus == null) {
            throw new InvalidRequestException("Team status must not be null");
        }

        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("Team not found: " + teamId));

        TeamStatus currentStatus = team.getStatus();
        if (currentStatus == newStatus) {
            return team;
        }

        team.setStatus(newStatus);
        team.setUpdatedAt(Instant.now(clock));
        Team saved = teamRepository.save(team);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "TEAM_STATUS_UPDATED",
                "TEAM",
                team.getId(),
                Map.of(
                        "previous_status", currentStatus == null ? "UNKNOWN" : currentStatus.name(),
                        "new_status", newStatus.name())
        );

        // Deactivation must invalidate only this team's existing sessions, and only
        // after the status change (and audit record) have committed. Activation and
        // same-status no-op paths never invalidate sessions.
        if (newStatus == TeamStatus.INACTIVE) {
            scheduleTeamSessionInvalidation(saved.getId());
        }
        return saved;
    }

    /**
     * Preview of bulk deletion: for the given team ids, splits them into eligible
     * (not assigned to any competition, ever, and has no historical submissions) and
     * protected (linked to at least one competition, including historical records,
     * or has historical submissions). Read-only; nothing is deleted.
     */
    @Transactional(readOnly = true)
    public BulkTeamDeleteOutcome previewEligibleTeams(List<UUID> teamIds, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        List<UUID> ids = sanitizeTeamIds(teamIds);
        // Assess all eight FK-protection categories against the primary EntityManager
        // using the same reasons as deletion-time. Deletion-time remains authoritative.
        Map<UUID, String> protectedReasons = assessProtectedTeams(ids, entityManager);

        List<ProtectedTeamView> protectedTeams = new ArrayList<>();
        int eligibleCount = 0;
        for (UUID teamId : ids) {
            Team team = entityManager.find(Team.class, teamId);
            if (team == null) {
                throw new ResourceNotFoundException("Team not found: " + teamId);
            }
            String reason = protectedReasons.get(teamId);
            if (reason != null) {
                protectedTeams.add(new ProtectedTeamView(
                        team.getId(), team.getTeamLoginId(), team.getTeamName(), reason));
            } else {
                eligibleCount++;
            }
        }
        return new BulkTeamDeleteOutcome(eligibleCount, protectedTeams.size(), protectedTeams);
    }

    /**
     * Deletes every eligible team among the given ids and returns the outcome.
     * Runs in the deletion transaction backed by the deletion EntityManager so the
     * protection checks and the mutations share the same transaction and connection.
     * Teams with any historical FK reference (competition, submissions, round
     * participation, qualifications, round scores, tie-breaks, audit history) are
     * protected: they are skipped and reported with a specific reason, never deleted,
     * and never cause the batch to throw. Unrelated eligible teams are still deleted.
     * Eligible deletions are atomic; an unexpected FK violation rolls back the whole
     * batch. The TEAMS_BULK_DELETED audit event fires exactly once, after commit, and
     * only when at least one team was actually deleted.
     */
    @Transactional(transactionManager = "competitionDeletionTransactionManager")
    public BulkTeamDeleteOutcome deleteEligibleTeams(List<UUID> teamIds, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        List<UUID> ids = sanitizeTeamIds(teamIds);

        // Deletion-time protection checks through the deletion EntityManager in the
        // same deletion transaction. PostgreSQL FK constraints remain the final
        // protection against concurrent references created after these checks.
        Map<UUID, String> protectedReasons = assessProtectedTeams(ids, deletionEntityManager);

        List<ProtectedTeamView> protectedTeams = new ArrayList<>();
        int deletedCount = 0;

        for (UUID teamId : ids) {
            String reason = protectedReasons.get(teamId);
            if (reason != null) {
                Team team = deletionEntityManager.find(Team.class, teamId);
                if (team != null) {
                    protectedTeams.add(new ProtectedTeamView(
                            team.getId(), team.getTeamLoginId(), team.getTeamName(), reason));
                }
                // Protected teams are skipped and reported; never deleted, never fatal.
                continue;
            }

            Team team = deletionEntityManager.find(Team.class, teamId);
            if (team == null) {
                throw new ResourceNotFoundException("Team not found: " + teamId);
            }

            List<TeamMember> members = deletionEntityManager.createQuery(
                    "SELECT m FROM TeamMember m WHERE m.team.id = :teamId", TeamMember.class)
                    .setParameter("teamId", teamId)
                    .getResultList();
            for (TeamMember member : members) {
                deletionEntityManager.remove(member);
            }
            deletionEntityManager.remove(team);
            deletedCount++;
        }

        // Single flush keeps the eligible deletions atomic; an unexpected FK
        // violation here rolls back the entire batch.
        deletionEntityManager.flush();

        // Snapshot the counters before registering the synchronization so they are
        // effectively final for the anonymous inner class.
        final int deletedCountSnapshot = deletedCount;
        final int protectedCountSnapshot = protectedTeams.size();
        final List<ProtectedTeamView> protectedTeamsSnapshot = List.copyOf(protectedTeams);

        // Record exactly one audit event, after commit, only when at least one team
        // was actually deleted. Never record when every team is protected.
        if (deletedCountSnapshot > 0
                && TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    auditLogService.recordAdminEvent(
                            actingAdmin,
                            "TEAMS_BULK_DELETED",
                            "TEAM",
                            null,
                            Map.of("deleted_count", deletedCountSnapshot,
                                   "protected_count", protectedCountSnapshot));
                }
            });
        }

        return new BulkTeamDeleteOutcome(deletedCountSnapshot, protectedCountSnapshot, protectedTeamsSnapshot);
    }

    private static List<UUID> sanitizeTeamIds(List<UUID> teamIds) {
        if (teamIds == null || teamIds.isEmpty()) {
            return List.of();
        }
        List<UUID> cleaned = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (UUID id : teamIds) {
            if (id == null) {
                throw new InvalidRequestException("teamIds must not contain null ids");
            }
            if (!seen.add(id)) {
                throw new InvalidRequestException("Duplicate team selection: " + id);
            }
            cleaned.add(id);
        }
        return cleaned;
    }

    /**
     * Assesses every independently existing FK reference to a team and returns a map
     * of protected team id to a specific, human-readable reason. Uses the supplied
     * EntityManager so preview (primary) and deletion (deletion transaction) share
     * identical protection categories and reasons. Deletion-time results are
     * authoritative; a concurrent reference created after these checks is still
     * caught by the PostgreSQL FK constraint and rolls back the batch.
     */
    private Map<UUID, String> assessProtectedTeams(List<UUID> teamIds, EntityManager em) {
        Map<UUID, String> protectedReasons = new HashMap<>();
        for (UUID teamId : teamIds) {
            String reason = null;
            if (count(em, "SELECT COUNT(*) FROM competition_teams WHERE team_id = :id", teamId) > 0) {
                reason = "Team is linked to one or more competitions; historical competition records are preserved.";
            } else if (count(em, "SELECT COUNT(*) FROM submissions WHERE team_id = :id", teamId) > 0) {
                reason = "Team has historical submissions; submission records are preserved.";
            } else if (count(em, "SELECT COUNT(*) FROM round_participation WHERE team_id = :id", teamId) > 0) {
                reason = "Team has round participation records; historical participation data is preserved.";
            } else if (count(em, "SELECT COUNT(*) FROM qualifications WHERE team_id = :id", teamId) > 0) {
                reason = "Team has qualification records; historical qualification data is preserved.";
            } else if (count(em, "SELECT COUNT(*) FROM round_scores WHERE team_id = :id", teamId) > 0) {
                reason = "Team has round score records; historical scores are preserved.";
            } else if (count(em, "SELECT COUNT(*) FROM tie_breaks WHERE winner_team_id = :id", teamId) > 0) {
                reason = "Team is recorded as a tie-break winner; historical Super Over results are preserved.";
            } else if (count(em, "SELECT COUNT(*) FROM tie_break_participants WHERE team_id = :id", teamId) > 0) {
                reason = "Team has tie-break participation records; historical Super Over participation is preserved.";
            } else if (count(em, "SELECT COUNT(*) FROM audit_logs WHERE actor_team_id = :id", teamId) > 0) {
                reason = "Team is referenced in audit history; actor team records are preserved.";
            }
            if (reason != null) {
                protectedReasons.put(teamId, reason);
            }
        }
        return protectedReasons;
    }

    private long count(EntityManager em, String sql, UUID teamId) {
        Number result = (Number) em.createNativeQuery(sql)
                .setParameter("id", teamId)
                .getSingleResult();
        return result.longValue();
    }

    @Transactional(readOnly = true)
    public Team getTeam(UUID teamId) {
        if (teamId == null) {
            throw new InvalidRequestException("teamId must not be null");
        }
        return teamRepository.findById(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("Team not found: " + teamId));
    }

    @Transactional(readOnly = true)
    public TeamListResponse getTeams(
            int page,
            int size,
            String search,
            String status,
            String sortBy,
            String sortDir,
            AdminUser actingAdmin
    ) {
        requireActiveAdmin(actingAdmin);
        int safePage = page < 0 ? 0 : page;
        int safeSize = size < 1 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        TeamStatus statusFilter = parseTeamStatusOrNull(status);
        String sortField = resolveTeamSortField(sortBy);
        Sort.Direction direction = parseTeamSortDirection(sortDir);
        Sort sort = Sort.by(direction, sortField);
        if (!"teamLoginId".equals(sortField)) {
            sort = sort.and(Sort.by(Sort.Direction.ASC, "id"));
        }
        Pageable pageable = PageRequest.of(safePage, safeSize, sort);

        String trimmedSearch = search == null || search.isBlank() ? null : search.trim();
        Page<Team> result;
        if (statusFilter != null && trimmedSearch != null) {
            result = teamRepository.searchByLoginOrNameAndStatus(trimmedSearch, statusFilter, pageable);
        } else if (statusFilter != null) {
            result = teamRepository.findByStatus(statusFilter, pageable);
        } else if (trimmedSearch != null) {
            result = teamRepository.searchByLoginOrName(trimmedSearch, pageable);
        } else {
            result = teamRepository.findAll(pageable);
        }

        List<Team> teams = result.getContent();
        List<TeamDto> content = new ArrayList<>(teams.size());
        if (!teams.isEmpty()) {
            List<UUID> teamIds = new ArrayList<>();
            for (Team team : teams) {
                teamIds.add(team.getId());
            }
            List<TeamMember> members = teamMemberRepository.findByTeamIdIn(teamIds);
            Map<UUID, Long> memberCounts = members.stream()
                    .collect(Collectors.groupingBy(member -> member.getTeam().getId(), Collectors.counting()));
            for (Team team : teams) {
                content.add(toTeamDto(team, memberCounts.getOrDefault(team.getId(), 0L)));
            }
        }
        TeamPageInfo pageInfo = new TeamPageInfo(
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                (int) result.getTotalPages(),
                result.isFirst(),
                result.isLast(),
                result.isEmpty());
        return new TeamListResponse(content, pageInfo);
    }

    public TeamDto toTeamDto(Team team) {
        return toTeamDto(team, teamMemberRepository.countByTeamId(team.getId()));
    }

    public TeamDto toTeamDto(Team team, long memberCount) {
        return new TeamDto(
                team.getId(),
                team.getTeamLoginId(),
                team.getTeamName(),
                team.getRegistrationReference(),
                team.getStatus() == null ? null : team.getStatus().name(),
                memberCount,
                team.getCreatedAt(),
                team.getUpdatedAt());
    }

    private TeamStatus parseTeamStatusOrNull(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return TeamStatus.valueOf(status.trim());
        } catch (IllegalArgumentException exception) {
            throw new InvalidRequestException("Invalid team status filter");
        }
    }

    private String resolveTeamSortField(String sortBy) {
        if (sortBy == null || sortBy.isBlank()) {
            return "teamLoginId";
        }
        String candidate = sortBy.trim();
        if (!TEAM_SORT_FIELDS.contains(candidate)) {
            throw new InvalidRequestException("Invalid team sort field");
        }
        return candidate;
    }

    private Sort.Direction parseTeamSortDirection(String sortDir) {
        if (sortDir == null || sortDir.isBlank()) {
            return Sort.Direction.ASC;
        }
        try {
            return Sort.Direction.valueOf(sortDir.trim());
        } catch (IllegalArgumentException exception) {
            throw new InvalidRequestException("Invalid team sort direction");
        }
    }

    private void validateImportRecord(
            TeamImportRecord record,
            Set<String> seenLoginIds,
            Set<String> seenTeamRefs,
            Set<String> seenMemberRefs
    ) {
        if (record == null) {
            throw new InvalidRequestException("Team import record must not be null");
        }
        String loginId = requireNonBlank(record.teamLoginId(), "teamLoginId");
        String teamName = requireNonBlank(record.teamName(), "teamName");
        requireMaxLength(loginId, "teamLoginId", CsvImportService.MAX_TEAM_LOGIN_ID_LENGTH);
        requireMaxLength(teamName, "teamName", CsvImportService.MAX_TEAM_NAME_LENGTH);
        if (record.rawPassword() == null || record.rawPassword().isBlank()) {
            throw new InvalidRequestException("Password must not be blank");
        }
        if (record.rawPassword().getBytes(StandardCharsets.UTF_8).length
                > CsvImportService.MAX_PASSWORD_UTF8_BYTES) {
            throw new InvalidRequestException(
                    "Password must not exceed " + CsvImportService.MAX_PASSWORD_UTF8_BYTES
                            + " UTF-8 bytes");
        }
        if (!seenLoginIds.add(loginId) || teamRepository.existsByTeamLoginId(loginId)) {
            throw new ConflictException("Duplicate team_login_id: " + loginId);
        }

        String teamRef = normalizeNullable(record.registrationReference());
        if (teamRef != null) {
            requireMaxLength(teamRef, "registrationReference", CsvImportService.MAX_REGISTRATION_REFERENCE_LENGTH);
        }
        if (teamRef != null && (!seenTeamRefs.add(teamRef) || teamRepository.existsByRegistrationReference(teamRef))) {
            throw new ConflictException("Duplicate team registration reference: " + teamRef);
        }

        List<TeamImportRecord.MemberImportRecord> members = record.members();
        if (members == null || members.size() < MIN_TEAM_SIZE || members.size() > MAX_TEAM_SIZE) {
            throw new InvalidRequestException("Team must have 2 to 3 members");
        }
        for (TeamImportRecord.MemberImportRecord member : members) {
            if (member == null) {
                throw new InvalidRequestException("Team member record must not be null");
            }
            String memberName = requireNonBlank(member.memberName(), "memberName");
            requireMaxLength(memberName, "memberName", CsvImportService.MAX_MEMBER_NAME_LENGTH);
            String memberRef = normalizeNullable(member.memberRegistrationReference());
            if (memberRef != null) {
                requireMaxLength(memberRef, "memberRegistrationReference",
                        CsvImportService.MAX_MEMBER_REGISTRATION_REFERENCE_LENGTH);
            }
            if (memberRef != null
                    && (!seenMemberRefs.add(memberRef)
                    || teamMemberRepository.existsByMemberRegistrationReference(memberRef))) {
                throw new ConflictException("Duplicate member registration reference: " + memberRef);
            }
        }
    }

    private static boolean isExpectedImportUniqueViolation(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof ConstraintViolationException constraintViolation) {
                String constraintName = constraintViolation.getConstraintName();
                if (constraintName != null && isImportUniqueConstraint(constraintName)) {
                    return true;
                }
            }
            if (current instanceof SQLException sqlException
                    && "23505".equals(sqlException.getSQLState())) {
                String message = sqlException.getMessage();
                if (message != null) {
                    for (String constraint : IMPORT_UNIQUE_CONSTRAINTS) {
                        if (message.contains(constraint)) {
                            return true;
                        }
                    }
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean isImportUniqueConstraint(String constraintName) {
        return IMPORT_UNIQUE_CONSTRAINTS.contains(constraintName.toLowerCase(Locale.ROOT));
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new InvalidRequestException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static void requireMaxLength(String value, String fieldName, int maxLength) {
        if (value != null && value.codePointCount(0, value.length()) > maxLength) {
            throw new InvalidRequestException(fieldName + " must be " + maxLength + " characters or fewer");
        }
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new InvalidRequestException("Password reset reason must not be blank");
        }
        String validReason = reason.trim();
        if (validReason.codePointCount(0, validReason.length()) > MAX_REASON_LENGTH) {
            throw new InvalidRequestException("Password reset reason must be 500 characters or fewer");
        }
        return validReason;
    }

    private static String normalizeNullable(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    /** Result of a preview or execution of bulk eligible-team deletion. */
    public record BulkTeamDeleteOutcome(
            int eligibleCount,
            int protectedCount,
            List<ProtectedTeamView> protectedTeams
    ) {
    }

    /** A team that cannot be deleted because it is linked to at least one competition
     *  or has historical submissions.
     */
    public record ProtectedTeamView(
            UUID teamId,
            String teamLoginId,
            String teamName,
            String reason
    ) {
        public ProtectedTeamView(UUID teamId, String teamLoginId, String teamName) {
            this(teamId, teamLoginId, teamName, null);
        }
    }
}
