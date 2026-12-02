package com.chatsystem.server.dto;

/**
 * Persisted private message payload returned to Swing clients over TCP JSON.
 */
public record DirectMessageDto(
        long id,
        String senderUsername,
        String senderFullName,
        String receiverUsername,
        String content,
        String sentAt
) {
}
