package com.mathverse.competition;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CompetitionTeamRepository extends JpaRepository<CompetitionTeam, UUID> {

    List<CompetitionTeam> findByCompetitionId(UUID competitionId);

    Optional<CompetitionTeam> findByCompetitionIdAndTeamId(UUID competitionId, UUID teamId);

    boolean existsByCompetitionIdAndTeamId(UUID competitionId, UUID teamId);

    List<CompetitionTeam> findByTeamId(UUID teamId);
}
