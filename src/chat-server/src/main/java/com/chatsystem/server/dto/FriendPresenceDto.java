package com.chatsystem.server.dto;

/**
 * Friend identity combined with live server-side online presence.
 * Exposed through {@code GET_FRIENDS_PRESENCE} for the User friends list.
 */
public record FriendPresenceDto(
        long userId,
        String username,
        String fullName,
        boolean online
) {
}
