package com.mathverse.scoring;

import com.mathverse.round.Round;
import com.mathverse.submission.Submission;
import com.mathverse.team.Team;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Immutable
@Table(
        name = "score_events",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_score_events_submission_id",
                columnNames = {"submission_id"}
        )
)
public class ScoreEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false, unique = true, updatable = false)
    private Submission submission;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "team_id", nullable = false, updatable = false)
    private Team team;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "round_id", nullable = false, updatable = false)
    private Round round;

    @Column(name = "points_awarded", nullable = false, updatable = false)
    private Integer pointsAwarded;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ScoreEvent() {
    }

    public ScoreEvent(
            Submission submission,
            Team team,
            Round round,
            Integer pointsAwarded,
            Instant createdAt
    ) {
        this.submission = submission;
        this.team = team;
        this.round = round;
        this.pointsAwarded = pointsAwarded;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public Submission getSubmission() {
        return submission;
    }

    public Team getTeam() {
        return team;
    }

    public Round getRound() {
        return round;
    }

    public Integer getPointsAwarded() {
        return pointsAwarded;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
