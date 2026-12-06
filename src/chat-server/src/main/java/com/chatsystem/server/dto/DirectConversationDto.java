package com.chatsystem.server.dto;

/**
 * Summary of one 1-to-1 direct conversation belonging to the authenticated user,
 * derived from persisted rows in {@code direct_messages} (respecting {@code direct_message_hidden})
 * enriched with live server-side {@code online} presence.
 */
public record DirectConversationDto(
        long peerUserId,
        String peerUsername,
        String peerFullName,
        long lastMessageId,
        String lastMessageContent,
        String lastMessageSentAt,
        boolean lastMessageOutgoing,
        boolean online
) {
}
