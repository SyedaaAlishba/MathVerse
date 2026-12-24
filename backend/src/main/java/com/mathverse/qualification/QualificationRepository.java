package com.mathverse.qualification;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QualificationRepository extends JpaRepository<Qualification, UUID> {

    Optional<Qualification> findByRoundIdAndTeamId(UUID roundId, UUID teamId);

    List<Qualification> findByRoundIdAndQualified(UUID roundId, Boolean qualified);
}
