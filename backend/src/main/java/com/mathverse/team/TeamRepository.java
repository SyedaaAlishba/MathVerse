package com.mathverse.team;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TeamRepository extends JpaRepository<Team, UUID> {

    Optional<Team> findByTeamLoginId(String teamLoginId);

    Optional<Team> findByRegistrationReference(String registrationReference);

    boolean existsByTeamLoginId(String teamLoginId);

    boolean existsByRegistrationReference(String registrationReference);

    List<Team> findByStatus(TeamStatus status);

    /**
     * ACTIVE teams explicitly selected for the given competition. Competition
     * membership lives in {@code competition_teams}; teams are never enrolled
     * automatically. Team master records are independent of competitions.
     */
    @Query("""
            SELECT t FROM Team t
            WHERE t.status = com.mathverse.team.TeamStatus.ACTIVE
              AND EXISTS (
                  SELECT 1 FROM com.mathverse.competition.CompetitionTeam ct
                  WHERE ct.team = t
                    AND ct.competition.id = :competitionId
              )
            """)
    List<Team> findActiveTeamsForCompetition(@Param("competitionId") UUID competitionId);

    Page<Team> findByStatus(TeamStatus status, Pageable pageable);

    @Query("""
            SELECT t FROM Team t
            WHERE LOWER(t.teamLoginId) LIKE LOWER(CONCAT('%', :search, '%'))
               OR LOWER(t.teamName) LIKE LOWER(CONCAT('%', :search, '%'))
            """)
    Page<Team> searchByLoginOrName(@Param("search") String search, Pageable pageable);

    @Query("""
            SELECT t FROM Team t
            WHERE t.status = :status
              AND (LOWER(t.teamLoginId) LIKE LOWER(CONCAT('%', :search, '%'))
                OR LOWER(t.teamName) LIKE LOWER(CONCAT('%', :search, '%')))
            """)
    Page<Team> searchByLoginOrNameAndStatus(
            @Param("search") String search,
            @Param("status") TeamStatus status,
            Pageable pageable);
}
