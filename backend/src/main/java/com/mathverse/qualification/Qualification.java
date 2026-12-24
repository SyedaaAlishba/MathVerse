package com.mathverse.qualification;

import com.mathverse.admin.AdminUser;
import com.mathverse.round.Round;
import com.mathverse.team.Team;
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
        name = "qualifications",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_qualifications_round_team",
                columnNames = {"round_id", "team_id"}
        )
)
public class Qualification {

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

    @Column(name = "cumulative_points", nullable = false)
    private Integer cumulativePoints;

    @Column(name = "required_points", nullable = false)
    private Integer requiredPoints;

    @Column(name = "qualified", nullable = false)
    private Boolean qualified;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "verified_by", nullable = true)
    private AdminUser verifiedBy;

    @Column(name = "verified_at", nullable = false)
    private Instant verifiedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "finalization_source", nullable = false, length = 10)
    private FinalizationSource finalizationSource;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Qualification() {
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

    public Integer getCumulativePoints() {
        return cumulativePoints;
    }

    public void setCumulativePoints(Integer cumulativePoints) {
        this.cumulativePoints = cumulativePoints;
    }

    public Integer getRequiredPoints() {
        return requiredPoints;
    }

    public void setRequiredPoints(Integer requiredPoints) {
        this.requiredPoints = requiredPoints;
    }

    public Boolean getQualified() {
        return qualified;
    }

    public void setQualified(Boolean qualified) {
        this.qualified = qualified;
    }

    public AdminUser getVerifiedBy() {
        return verifiedBy;
    }

    public void setVerifiedBy(AdminUser verifiedBy) {
        this.verifiedBy = verifiedBy;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public void setVerifiedAt(Instant verifiedAt) {
        this.verifiedAt = verifiedAt;
    }

    public FinalizationSource getFinalizationSource() {
        return finalizationSource;
    }

    public void setFinalizationSource(FinalizationSource finalizationSource) {
        this.finalizationSource = finalizationSource;
    }

    /**
     * Enforces valid {@code verifiedBy}/{@code finalizationSource} combinations:
     * <ul>
     *   <li>{@code ADMIN}  requires {@code verifiedBy} non-null (an authorized Admin acted as verifier).</li>
     *   <li>{@code SYSTEM} requires {@code verifiedBy} null (no fake Admin verifier).</li>
     * </ul>
     */
    public void assertSourceConsistency() {
        if (finalizationSource == null) {
            throw new IllegalStateException("finalizationSource must not be null");
        }
        switch (finalizationSource) {
            case ADMIN -> {
                if (verifiedBy == null) {
                    throw new IllegalStateException("finalization_source=ADMIN requires verified_by to be set");
                }
            }
            case SYSTEM -> {
                if (verifiedBy != null) {
                    throw new IllegalStateException("finalization_source=SYSTEM requires verified_by to be null");
                }
            }
        }
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
