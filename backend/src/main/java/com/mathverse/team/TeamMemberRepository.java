package com.mathverse.team;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface TeamMemberRepository extends JpaRepository<TeamMember, UUID> {

    List<TeamMember> findByTeamId(UUID teamId);

    List<TeamMember> findByTeamIdIn(Collection<UUID> teamIds);

    long countByTeamId(UUID teamId);

    boolean existsByMemberRegistrationReference(String memberRegistrationReference);
}
