package com.mathverse.team;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
public class TeamController {

    private final TeamService teamService;
    private final TeamImportService teamImportService;
    private final AdminUserRepository adminUserRepository;

    public record BulkTeamDeleteRequest(List<UUID> teamIds) {
    }

    @Autowired
    public TeamController(
            TeamService teamService,
            TeamImportService teamImportService,
            AdminUserRepository adminUserRepository
    ) {
        this.teamService = teamService;
        this.teamImportService = teamImportService;
        this.adminUserRepository = adminUserRepository;
    }

    @GetMapping("/api/v1/admin/teams")
    @PreAuthorize("hasRole('ADMIN')")
    public TeamListResponse getTeams(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String sortDir,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        return teamService.getTeams(page, size, q, status, sort, sortDir, currentAdmin(principal));
    }

    @GetMapping("/api/v1/admin/teams/{teamId}")
    @PreAuthorize("hasRole('ADMIN')")
    public TeamDto getTeam(
            @PathVariable UUID teamId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        currentAdmin(principal);
        Team team = teamService.getTeam(teamId);
        return teamService.toTeamDto(team);
    }

    @PatchMapping("/api/v1/admin/teams/{teamId}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public TeamDto updateTeamStatus(
            @PathVariable UUID teamId,
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestBody TeamStatusRequest request
    ) {
        TeamStatus newStatus;
        try {
            newStatus = TeamStatus.valueOf(request.status());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new InvalidRequestException("Invalid team status");
        }
        Team team = teamService.updateTeamStatus(teamId, newStatus, currentAdmin(principal));
        return teamService.toTeamDto(team);
    }

    @PostMapping("/api/v1/admin/teams/{teamId}/password-reset")
    @PreAuthorize("hasRole('ADMIN')")
    public TeamPasswordResetResponse resetTeamPassword(
            @PathVariable UUID teamId,
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody TeamPasswordResetRequest request
    ) {
        if (request == null) {
            throw new InvalidRequestException("Invalid password reset request");
        }
        TeamPasswordResetResult result = teamService.resetTeamPassword(
                teamId,
                request.newTemporaryPassword(),
                request.reason(),
                currentAdmin(principal));
        return new TeamPasswordResetResponse(result.teamId(), "PASSWORD_RESET", result.resetAt());
    }

    /**
     * Preview of bulk deletion: returns how many of the requested teams are eligible
     * for deletion (not linked to any competition) and how many are protected.
     * Read-only; nothing is deleted.
     */
    @PostMapping("/api/v1/admin/teams/delete-eligible/preview")
    @PreAuthorize("hasRole('ADMIN')")
    public TeamService.BulkTeamDeleteOutcome previewDeleteEligibleTeams(
            @RequestBody BulkTeamDeleteRequest request,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        List<UUID> teamIds = request.teamIds() == null ? List.of() : request.teamIds();
        return teamService.previewEligibleTeams(teamIds, currentAdmin(principal));
    }

    /**
     * Deletes all eligible teams among the requested ids. Teams linked to any
     * competition (current or historical) are protected and never deleted.
     */
    @DeleteMapping("/api/v1/admin/teams/bulk-eligible")
    @PreAuthorize("hasRole('ADMIN')")
    public TeamService.BulkTeamDeleteOutcome deleteEligibleTeams(
            @RequestBody BulkTeamDeleteRequest request,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        List<UUID> teamIds = request.teamIds() == null ? List.of() : request.teamIds();
        return teamService.deleteEligibleTeams(teamIds, currentAdmin(principal));
    }

    @PostMapping(value = "/api/v1/admin/teams/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public TeamImportPreviewResponse previewImport(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam("file") MultipartFile file) throws IOException {
        return teamImportService.previewImport(file == null ? null : file.getBytes(), currentAdmin(principal));
    }

    @PostMapping(value = "/api/v1/admin/teams/import/confirm", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public TeamImportConfirmResponse confirmImport(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam("file") MultipartFile file,
            @RequestParam("token") String token
    ) throws IOException {
        return teamImportService.confirmImport(token, file == null ? null : file.getBytes(), currentAdmin(principal));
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
