package com.mathverse.team;

/**
 * Pagination metadata for admin team listing responses.
 */
public record TeamPageInfo(
        int number,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last,
        boolean empty
) {
}
