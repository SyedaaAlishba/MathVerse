package com.mathverse.competition;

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

/**
 * Explicit competition membership. Only teams Admin selected for this
 * competition may participate. Team master records are independent of any
 * individual competition.
 */
@Entity
@Table(
        name = "competition_teams",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_competition_teams_competition_team",
                columnNames = {"competition_id", "team_id"}
        )
)
public class CompetitionTeam {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "competition_id", nullable = false)
    private Competition competition;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "team_id", nullable = false)
    private Team team;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CompetitionTeam() {
    }

    public CompetitionTeam(Competition competition, Team team, Instant createdAt) {
        this.competition = competition;
        this.team = team;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public Competition getCompetition() {
        return competition;
    }

    public Team getTeam() {
        return team;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
