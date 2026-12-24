package com.mathverse.superover;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TieBreakParticipantRepository extends JpaRepository<TieBreakParticipant, UUID> {

    List<TieBreakParticipant> findByTieBreakId(UUID tieBreakId);

    boolean existsByTieBreakIdAndTeamId(UUID tieBreakId, UUID teamId);
}
