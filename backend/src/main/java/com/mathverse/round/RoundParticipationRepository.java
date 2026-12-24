package com.mathverse.round;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoundParticipationRepository extends JpaRepository<RoundParticipation, UUID> {

    List<RoundParticipation> findByRoundId(UUID roundId);

    Optional<RoundParticipation> findByRoundIdAndTeamId(UUID roundId, UUID teamId);

    List<RoundParticipation> findByRoundIdAndEligibilityStatus(UUID roundId, EligibilityStatus eligibilityStatus);

    boolean existsByRoundIdAndTeamIdAndEligibilityStatus(
            UUID roundId,
            UUID teamId,
            EligibilityStatus eligibilityStatus
    );

    /**
     * Competitions in which the team has any round participation. Teams have no
     * direct competition reference; membership is inferred from round_participation.
     */
    @Query("""
            SELECT DISTINCT rp.round.competition.id FROM RoundParticipation rp
            WHERE rp.team.id = :teamId
            """)
    List<UUID> findCompetitionIdsByTeamId(@Param("teamId") UUID teamId);

    /**
     * Insert an {@link EligibilityStatus#ELIGIBLE} participation row if none exists for
     * {@code (round_id, team_id)}. Never overwrites existing participation;
     * {@code ON CONFLICT DO NOTHING} makes retries and concurrent calls duplicate-safe
     * against {@code uq_round_participation_round_team}. Caller supplies transaction.
     *
     * @return {@code 1} when a row was inserted, {@code 0} when participation already exists
     */
    @Modifying
    @Query(value = """
            INSERT INTO round_participation
                (id, round_id, team_id, eligibility_status, created_at, updated_at)
            VALUES
                (:id, :roundId, :teamId, 'ELIGIBLE', :createdAt, :updatedAt)
            ON CONFLICT (round_id, team_id) DO NOTHING
            """, nativeQuery = true)
    int insertEligibleIfAbsent(
            @Param("id") UUID id,
            @Param("roundId") UUID roundId,
            @Param("teamId") UUID teamId,
            @Param("createdAt") Instant createdAt,
            @Param("updatedAt") Instant updatedAt
    );
}
