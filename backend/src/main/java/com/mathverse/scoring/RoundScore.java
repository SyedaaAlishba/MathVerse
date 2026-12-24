package com.mathverse.scoring;

import com.mathverse.round.Round;
import com.mathverse.team.Team;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
        name = "round_scores",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_round_scores_round_team",
                columnNames = {"round_id", "team_id"}
        )
)
public class RoundScore {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "round_id", nullable = false)
    private Round round;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "team_id", nullable = false)
    private Team team;

    @Column(name = "total_points", nullable = false)
    private Integer totalPoints;

    @Column(name = "correct_answers", nullable = false)
    private Integer correctAnswers;

    @Column(name = "submitted_answers", nullable = false)
    private Integer submittedAnswers;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public RoundScore() {
    }

    public UUID getId() {
        return id;
    }

    public Round getRound() {
        return round;
    }

    public void setRound(Round round) {
        this.round = round;
    }

    public Team getTeam() {
        return team;
    }

    public void setTeam(Team team) {
        this.team = team;
    }

    public Integer getTotalPoints() {
        return totalPoints;
    }

    public void setTotalPoints(Integer totalPoints) {
        this.totalPoints = totalPoints;
    }

    public Integer getCorrectAnswers() {
        return correctAnswers;
    }

    public void setCorrectAnswers(Integer correctAnswers) {
        this.correctAnswers = correctAnswers;
    }

    public Integer getSubmittedAnswers() {
        return submittedAnswers;
    }

    public void setSubmittedAnswers(Integer submittedAnswers) {
        this.submittedAnswers = submittedAnswers;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
