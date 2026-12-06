package com.chatsystem.server.dto;

/**
 * Single row in the Admin User Management directory returned by {@code ADMIN_LIST_USERS},
 * combining Query 1 from {@code script/03_admin_queries.sql} with live server-side presence.
 * Never exposes password hashes.
 */
public record AdminUserListItemDto(
        long id,
        String username,
        String fullName,
        String address,
        String dateOfBirth,
        String gender,
        String email,
        String role,
        boolean locked,
        boolean online,
        String accountStatus,
        String createdAt
) {
}
