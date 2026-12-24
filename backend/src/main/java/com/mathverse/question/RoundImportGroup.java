package com.mathverse.question;

import java.util.List;

/**
 * One round's slice of a competition-wide question import preview: every row
 * targeting that round, with per-difficulty counts of the valid rows. One
 * group exists for each of ROUND_1..ROUND_4 so the admin can see at a glance
 * whether every round is complete (9 questions: 3 EASY + 3 MEDIUM + 3 HARD).
 */
public record RoundImportGroup(
        int roundNumber,
        String round,
        int rowCount,
        int validRowCount,
        int invalidRowCount,
        int easy,
        int medium,
        int hard,
        List<QuestionImportRowView> rows
) {
    public RoundImportGroup {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }
}
