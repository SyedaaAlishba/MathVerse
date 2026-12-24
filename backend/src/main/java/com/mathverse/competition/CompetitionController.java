package com.mathverse.competition;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PutMapping;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.http.HttpStatus.CREATED;

@RestController
public class CompetitionController {

    private final CompetitionService competitionService;
    private final AdminUserRepository adminUserRepository;

    @Autowired
    public CompetitionController(CompetitionService competitionService, AdminUserRepository adminUserRepository) {
        this.competitionService = competitionService;
        this.adminUserRepository = adminUserRepository;
    }

    @PostMapping("/api/v1/admin/competitions")
    @ResponseStatus(CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public CompetitionCreationResponse createCompetition(
            @RequestBody(required = false) CompetitionCreationRequest request,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        if (request == null) {
            throw new InvalidRequestException("Competition name is required");
        }
        AdminUser admin = currentAdmin(principal);
        Map<Integer, List<UUID>> assignments = convertAssignments(request.questionAssignments());
        Competition created = competitionService.createCompetition(
                request.name(),
                request.teamIds(),
                assignments,
                admin
        );
        return new CompetitionCreationResponse(
                created.getId(),
                created.getName(),
                created.getStatus(),
                4);
    }

    private static Map<Integer, List<UUID>> convertAssignments(Map<String, List<UUID>> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        Map<Integer, List<UUID>> result = new LinkedHashMap<>();
        for (Map.Entry<String, List<UUID>> entry : raw.entrySet()) {
            int roundNumber;
            try {
                roundNumber = Integer.parseInt(entry.getKey().trim());
            } catch (NumberFormatException | NullPointerException e) {
                throw new InvalidRequestException("Round number keys must be integers 1..4; got: " + entry.getKey());
            }
            result.put(roundNumber, entry.getValue() == null ? List.of() : new ArrayList<>(entry.getValue()));
        }
        return result;
    }

    @PutMapping("/api/v1/admin/competitions/status")
    @PreAuthorize("hasRole('ADMIN')")
    public CompetitionStatusResponse updateStatus(
            @RequestBody CompetitionStatusRequest request,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        CompetitionStatus newStatus;
        try {
            if (request == null) {
                throw new InvalidRequestException("Invalid competition status");
            }
            newStatus = CompetitionStatus.valueOf(request.status());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new InvalidRequestException("Invalid competition status");
        }
        AdminUser admin = currentAdmin(principal);
        Competition competition = competitionService.getCompetition();
        Competition updated = competitionService.updateStatus(competition.getId(), newStatus, admin);
        return new CompetitionStatusResponse(
                updated.getId(),
                updated.getStatus() == null ? null : updated.getStatus().name());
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
