package com.mathverse.scoring;

import com.mathverse.common.AppendOnlyRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ScoreEventRepository extends AppendOnlyRepository<ScoreEvent, UUID> {

    Optional<ScoreEvent> findBySubmissionId(UUID submissionId);

    List<ScoreEvent> findByRoundIdAndTeamId(UUID roundId, UUID teamId);

    List<ScoreEvent> findByRoundId(UUID roundId);
}
