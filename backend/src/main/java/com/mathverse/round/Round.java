package com.mathverse.round;

import com.mathverse.admin.AdminUser;
import com.mathverse.competition.Competition;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "rounds",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_rounds_competition_round_number",
                columnNames = {"competition_id", "round_number"}
        )
)
public class Round {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "competition_id", nullable = false)
    private Competition competition;

    @Column(name = "round_number", nullable = false)
    private Short roundNumber;

    @Column(name = "round_name", nullable = false, length = 100)
    private String roundName;

    @Column(name = "duration_seconds", nullable = false)
    private Integer durationSeconds;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 25)
    private RoundStatus status;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "deadline_at")
    private Instant deadlineAt;

    @Column(name = "paused_at")
    private Instant pausedAt;

    @Column(name = "remaining_seconds_at_pause")
    private Integer remainingSecondsAtPause;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "results_verified_at")
    private Instant resultsVerifiedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "results_verified_by")
    private AdminUser resultsVerifiedBy;

    @Column(name = "results_published_at")
    private Instant resultsPublishedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "results_published_by")
    private AdminUser resultsPublishedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Round() {
    }

    public UUID getId() {
        return id;
    }

    public Competition getCompetition() {
        return competition;
    }

    public void setCompetition(Competition competition) {
        this.competition = competition;
    }

    public Short getRoundNumber() {
        return roundNumber;
    }

    public void setRoundNumber(Short roundNumber) {
        this.roundNumber = roundNumber;
    }

    public String getRoundName() {
        return roundName;
    }

    public void setRoundName(String roundName) {
        this.roundName = roundName;
    }

    public Integer getDurationSeconds() {
        return durationSeconds;
    }

    public void setDurationSeconds(Integer durationSeconds) {
        this.durationSeconds = durationSeconds;
    }

    public RoundStatus getStatus() {
        return status;
    }

    public void setStatus(RoundStatus status) {
        this.status = status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getDeadlineAt() {
        return deadlineAt;
    }

    public void setDeadlineAt(Instant deadlineAt) {
        this.deadlineAt = deadlineAt;
    }

    public Instant getPausedAt() {
        return pausedAt;
    }

    public void setPausedAt(Instant pausedAt) {
        this.pausedAt = pausedAt;
    }

    public Integer getRemainingSecondsAtPause() {
        return remainingSecondsAtPause;
    }

    public void setRemainingSecondsAtPause(Integer remainingSecondsAtPause) {
        this.remainingSecondsAtPause = remainingSecondsAtPause;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public void setClosedAt(Instant closedAt) {
        this.closedAt = closedAt;
    }

    public Instant getResultsVerifiedAt() {
        return resultsVerifiedAt;
    }

    public void setResultsVerifiedAt(Instant resultsVerifiedAt) {
        this.resultsVerifiedAt = resultsVerifiedAt;
    }

    public AdminUser getResultsVerifiedBy() {
        return resultsVerifiedBy;
    }

    public void setResultsVerifiedBy(AdminUser resultsVerifiedBy) {
        this.resultsVerifiedBy = resultsVerifiedBy;
    }

    public Instant getResultsPublishedAt() {
        return resultsPublishedAt;
    }

    public void setResultsPublishedAt(Instant resultsPublishedAt) {
        this.resultsPublishedAt = resultsPublishedAt;
    }

    public AdminUser getResultsPublishedBy() {
        return resultsPublishedBy;
    }

    public void setResultsPublishedBy(AdminUser resultsPublishedBy) {
        this.resultsPublishedBy = resultsPublishedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
