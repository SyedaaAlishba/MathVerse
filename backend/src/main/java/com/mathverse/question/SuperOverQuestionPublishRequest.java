package com.mathverse.question;

import java.util.List;
import java.util.UUID;

/** Admin-selected one-or-two question subset from the prepared Super Over bank. */
public record SuperOverQuestionPublishRequest(List<UUID> questionIds) {
}
