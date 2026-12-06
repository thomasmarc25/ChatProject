package com.chatsystem.server.dto;

import java.util.List;

/**
 * Paginated result returned by {@code ADMIN_LIST_USERS}, including both the filtered total
 * ({@code totalMatched}) and the authoritative system-wide directory counts for the summary cards.
 */
public record AdminUserListResultDto(
        List<AdminUserListItemDto> users,
        int totalMatched,
        int systemTotal,
        int systemOnline,
        int systemOffline,
        int systemLocked,
        int page,
        int pageSize,
        int totalPages
) {
}
