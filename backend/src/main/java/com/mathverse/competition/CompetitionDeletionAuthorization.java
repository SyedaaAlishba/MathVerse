package com.mathverse.competition;

import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.ForbiddenOperationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

final class CompetitionDeletionAuthorization {

    private CompetitionDeletionAuthorization() {
    }

    static void requireAuthenticatedAdmin(UUID actingAdminId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthPrincipal principal)
                || principal.role() != AuthPrincipal.Role.ADMIN
                || !principal.id().equals(actingAdminId)) {
            throw new ForbiddenOperationException("The authenticated active Admin must authorize deletion");
        }
    }
}
