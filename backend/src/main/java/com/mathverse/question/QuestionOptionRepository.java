package com.mathverse.question;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QuestionOptionRepository extends JpaRepository<QuestionOption, UUID> {

    List<QuestionOption> findByQuestionIdOrderByOptionLabelAsc(UUID questionId);

    Optional<QuestionOption> findByQuestionIdAndOptionLabel(UUID questionId, OptionLabel optionLabel);

    long countByQuestionId(UUID questionId);

    /**
     * Find the single correct option for a question.
     * Used by the submission service to validate answers.
     */
    Optional<QuestionOption> findByQuestionIdAndIsCorrectTrue(UUID questionId);
}
