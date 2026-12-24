package com.mathverse.question;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record QuestionInput(
        UUID roundId,
        @NotNull(message = "questionScope is required")
        QuestionScope questionScope,
        @NotBlank(message = "questionText must not be blank")
        String questionText,
        @NotNull(message = "contentFormat is required")
        ContentFormat contentFormat,
        @Size(max = 2048, message = "mediaUrl must not exceed 2048 characters")
        String mediaUrl,
        @Size(max = 500, message = "mediaAltText must not exceed 500 characters")
        String mediaAltText,
        @NotNull(message = "difficulty is required")
        QuestionDifficulty difficulty,
        @NotNull(message = "points is required")
        Integer points,
        @NotNull(message = "options are required")
        @Size(min = 4, max = 4, message = "Question must have exactly 4 options")
        @Valid
        List<@NotNull(message = "options must not contain null elements") QuestionOptionInput> options
) {
    public record QuestionOptionInput(
            @NotNull(message = "optionLabel is required")
            OptionLabel optionLabel,
            @NotBlank(message = "optionText must not be blank")
            String optionText,
            @NotNull(message = "contentFormat is required")
            ContentFormat contentFormat,
            @Size(max = 2048, message = "mediaUrl must not exceed 2048 characters")
            String mediaUrl,
            @Size(max = 500, message = "mediaAltText must not exceed 500 characters")
            String mediaAltText,
            boolean isCorrect
    ) {
    }
}
