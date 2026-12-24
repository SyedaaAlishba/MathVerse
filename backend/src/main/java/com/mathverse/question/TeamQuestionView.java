package com.mathverse.question;

import java.util.List;
import java.util.UUID;

/**
 * Team-facing question projection that intentionally omits answer-key fields (isCorrect).
 */
public record TeamQuestionView(
        UUID id,
        QuestionScope questionScope,
        String questionText,
        ContentFormat contentFormat,
        String mediaUrl,
        String mediaAltText,
        QuestionDifficulty difficulty,
        Integer points,
        List<TeamQuestionOptionView> options
) {
    public record TeamQuestionOptionView(
            UUID id,
            OptionLabel optionLabel,
            String optionText,
            ContentFormat contentFormat,
            String mediaUrl,
            String mediaAltText
    ) {
    }
}
