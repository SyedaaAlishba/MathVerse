package com.mathverse.leaderboard;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Authorized ACTIVE Admin leaderboard projection. */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminLeaderboardController {

    private final AdminLeaderboardService adminLeaderboardService;
    private final AdminUserRepository adminUserRepository;

    public AdminLeaderboardController(
            AdminLeaderboardService adminLeaderboardService,
            AdminUserRepository adminUserRepository
    ) {
        this.adminLeaderboardService = adminLeaderboardService;
        this.adminUserRepository = adminUserRepository;
    }

    @GetMapping("/leaderboard")
    public List<AdminLeaderboardEntry> getAdminLeaderboard(
            @RequestParam(required = false) UUID competitionId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        resolveAdmin(principal);
        return adminLeaderboardService.getAdminLeaderboard(competitionId);
    }

    private AdminUser resolveAdmin(AuthPrincipal principal) {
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
