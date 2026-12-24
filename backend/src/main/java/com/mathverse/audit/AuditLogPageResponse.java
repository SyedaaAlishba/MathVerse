package com.mathverse.audit;

import java.util.List;

/**
 * Paginated admin audit-log response envelope (API Specification §15.1).
 */
public record AuditLogPageResponse(
        List<AuditLogDto> content,
        AuditLogPageInfo page
) {

    public AuditLogPageResponse {
        content = content == null ? List.of() : List.copyOf(content);
    }

    /**
     * Pagination metadata for admin audit-log responses.
     */
    public record AuditLogPageInfo(
            int number,
            int size,
            long totalElements,
            int totalPages,
            boolean first,
            boolean last,
            boolean empty
    ) {
    }
}
