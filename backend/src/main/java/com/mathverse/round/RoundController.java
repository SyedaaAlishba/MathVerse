package com.mathverse.round;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.round.RoundStatusDto;
import com.mathverse.round.RoundTimerAdjustRequest;
import com.mathverse.round.RoundCloseRequest;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1/admin/rounds")
@PreAuthorize("hasRole('ADMIN')")
public class RoundController {

    private final RoundService roundService;
    private final CompetitionRepository competitionRepository;
    private final RoundRepository roundRepository;
    private final AdminUserRepository adminUserRepository;

    @Autowired
    public RoundController(
            RoundService roundService,
            CompetitionRepository competitionRepository,
            RoundRepository roundRepository,
            AdminUserRepository adminUserRepository
    ) {
        this.roundService = roundService;
        this.competitionRepository = competitionRepository;
        this.roundRepository = roundRepository;
        this.adminUserRepository = adminUserRepository;
    }

    @GetMapping
    public List<RoundStatusDto> listByCompetition(
            @RequestParam(required = false) UUID competitionId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        resolveAdmin(principal);
        if (competitionId == null) {
            // With no explicit competition, expose only the currently active
            // (most recently created) competition, never historical rounds.
            return competitionRepository.findFirstByOrderByCreatedAtDesc()
                    .map(current -> listRounds(current.getId()))
                    .orElseGet(List::of);
        }
        Competition comp = competitionRepository.findById(competitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Competition not found: " + competitionId));
        return listRounds(comp.getId());
    }

    private List<RoundStatusDto> listRounds(UUID competitionId) {
        return roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId).stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @GetMapping("/{roundId}")
    public RoundStatusDto getRound(
            @PathVariable UUID roundId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        resolveAdmin(principal);
        return toDto(roundRepository.findById(roundId)
                .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId)));
    }

    @PostMapping("/{roundId}/start")
    @ResponseStatus(CREATED)
    public RoundStatusDto startRound(
            @PathVariable UUID roundId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = resolveAdmin(principal);
        Round started = roundService.startRound(roundId, admin);
        return toDto(started);
    }

    @PostMapping("/{roundId}/timer-adjustment")
    public RoundTimerAdjustmentResponse adjustRoundTimer(
            @PathVariable UUID roundId,
            @RequestBody RoundTimerAdjustRequest request,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = resolveAdmin(principal);
        if (request == null) {
            throw new InvalidRequestException("adjustmentSeconds is required");
        }
        return roundService.adjustRoundTimer(
                roundId, request.adjustmentSeconds(), request.reason(), admin);
    }

    @PostMapping("/{roundId}/pause")
    public RoundStatusDto pauseRound(
            @PathVariable UUID roundId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = resolveAdmin(principal);
        Round paused = roundService.pauseRound(roundId, admin);
        return toDto(paused);
    }

    @PostMapping("/{roundId}/resume")
    public RoundStatusDto resumeRound(
            @PathVariable UUID roundId,
            @AuthenticationPrincipal AuthPrincipal principal) {
        AdminUser admin = resolveAdmin(principal);
        Round resumed = roundService.resumeRound(roundId, admin);
        return toDto(resumed);
    }

    // Manual verify/publish removed: results are finalized automatically when a round closes.

    @PostMapping("/{roundId}/close")
    public void closeRound(@PathVariable UUID roundId, @AuthenticationPrincipal AuthPrincipal principal)
            throws HttpMediaTypeNotSupportedException {
        resolveAdmin(principal);
        // Intentional Phase 4 contract: no manual early close. 415, rendered as
        // the shared ApiError body; no internal scheduling detail is exposed.
        throw new HttpMediaTypeNotSupportedException("Manual round close is not supported");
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

    private RoundStatusDto toDto(Round round) {
        return new RoundStatusDto(
                round.getId(),
                round.getRoundName(),
                round.getRoundNumber(),
                round.getStatus(),
                round.getDurationSeconds(),
                round.getStartedAt(),
                round.getDeadlineAt(),
                round.getPausedAt(),
                round.getRemainingSecondsAtPause(),
                round.getClosedAt(),
                round.getResultsVerifiedAt(),
                round.getResultsVerifiedBy() == null ? null : round.getResultsVerifiedBy().getId(),
                round.getResultsPublishedAt(),
                round.getResultsPublishedBy() == null ? null : round.getResultsPublishedBy().getId()
        );
    }
}
