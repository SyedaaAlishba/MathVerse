package com.mathverse.competition;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Admin competition lifecycle management: list/history, view historical
 * details, End, Archive, permanently Delete. Creation lives in
 * {@link CompetitionController}. All endpoints require an authenticated
 * ACTIVE Admin; CSRF applies to mutating requests.
 */
@RestController
@RequestMapping("/api/v1/admin/competitions")
@PreAuthorize("hasRole('ADMIN')")
public class CompetitionManagementController {

    private final CompetitionService competitionService;
    private final ObjectProvider<CompetitionDetailsService> competitionDetailsService;
    private final ObjectProvider<CompetitionDeletionService> competitionDeletionService;
    private final AdminUserRepository adminUserRepository;

    public CompetitionManagementController(
            CompetitionService competitionService,
            ObjectProvider<CompetitionDetailsService> competitionDetailsService,
            ObjectProvider<CompetitionDeletionService> competitionDeletionService,
            AdminUserRepository adminUserRepository
    ) {
        this.competitionService = competitionService;
        this.competitionDetailsService = competitionDetailsService;
        this.competitionDeletionService = competitionDeletionService;
        this.adminUserRepository = adminUserRepository;
    }

    public record CompetitionSummaryView(
            UUID competitionId,
            String name,
            CompetitionStatus status,
            boolean globalPaused,
            Instant createdAt,
            Instant updatedAt,
            boolean historical
    ) {
    }

    @GetMapping
    public List<CompetitionSummaryView> listCompetitions(@AuthenticationPrincipal AuthPrincipal principal) {
        currentAdmin(principal);
        List<CompetitionSummaryView> views = new ArrayList<>();
        for (Competition competition : competitionService.listCompetitions()) {
            views.add(toSummary(competition));
        }
        return views;
    }

    @GetMapping("/historical")
    public List<CompetitionSummaryView> listHistoricalCompetitions(@AuthenticationPrincipal AuthPrincipal principal) {
        currentAdmin(principal);
        List<CompetitionSummaryView> views = new ArrayList<>();
        for (Competition competition : competitionService.listHistoricalCompetitions()) {
            views.add(toSummary(competition));
        }
        return views;
    }

    @GetMapping("/{competitionId}")
    public CompetitionDetailsView getCompetitionDetails(
            @PathVariable UUID competitionId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        currentAdmin(principal);
        return competitionDetailsService.getObject().getDetails(competitionId);
    }

    @PostMapping("/{competitionId}/end")
    public CompetitionStatusResponse endCompetition(
            @PathVariable UUID competitionId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = currentAdmin(principal);
        Competition updated = competitionService.endCompetition(competitionId, admin);
        return new CompetitionStatusResponse(updated.getId(), updated.getStatus().name());
    }

    @PostMapping("/{competitionId}/cancel")
    public CompetitionStatusResponse cancelCompetition(
            @PathVariable UUID competitionId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = currentAdmin(principal);
        Competition updated = competitionService.cancelCompetition(competitionId, admin);
        return new CompetitionStatusResponse(updated.getId(), updated.getStatus().name());
    }

    @PostMapping("/{competitionId}/archive")
    public CompetitionStatusResponse archiveCompetition(
            @PathVariable UUID competitionId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = currentAdmin(principal);
        Competition updated = competitionService.archiveCompetition(competitionId, admin);
        return new CompetitionStatusResponse(updated.getId(), updated.getStatus().name());
    }

    @GetMapping("/{competitionId}/deletion-impact")
    public CompetitionDeletionImpactView deletionImpact(
            @PathVariable UUID competitionId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = currentAdmin(principal);
        return competitionDeletionService.getObject().preview(competitionId, admin);
    }

    public record DeleteCompetitionRequest(String confirmationName) {
    }

    @DeleteMapping("/{competitionId}")
    public void deleteCompetition(
            @PathVariable UUID competitionId,
            @RequestBody(required = false) DeleteCompetitionRequest request,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = currentAdmin(principal);
        String confirmationName = request == null ? null : request.confirmationName();
        competitionDeletionService.getObject().deleteCompetition(competitionId, confirmationName, admin);
    }

    private static CompetitionSummaryView toSummary(Competition competition) {
        CompetitionStatus status = competition.getStatus();
        boolean historical = status == CompetitionStatus.COMPLETED
                || status == CompetitionStatus.ARCHIVED
                || status == CompetitionStatus.CANCELLED;
        return new CompetitionSummaryView(
                competition.getId(),
                competition.getName(),
                status,
                Boolean.TRUE.equals(competition.getGlobalPaused()),
                competition.getCreatedAt(),
                competition.getUpdatedAt(),
                historical
        );
    }

    private AdminUser currentAdmin(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != AuthPrincipal.Role.ADMIN) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        AdminUser admin = adminUserRepository.findById(principal.id())
                .orElseThrow(() -> new ForbiddenOperationException("Authorized active Admin is required"));
        if (admin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        return admin;
    }
}
