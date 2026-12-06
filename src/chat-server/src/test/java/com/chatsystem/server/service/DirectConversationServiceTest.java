package com.chatsystem.server.service;

import com.chatsystem.server.dto.DirectConversationDto;
import com.chatsystem.server.repository.DirectMessageRepository;
import com.chatsystem.server.repository.DirectMessageRepository.DirectConversationRow;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DirectConversationServiceTest {

    @Test
    void returnsAuthenticatedUsersDirectConversationsWithLivePresence() {
        DirectMessageRepository repo = mock(DirectMessageRepository.class);
        PresenceService presence = mock(PresenceService.class);

        when(repo.findDirectConversationsForUser(10L)).thenReturn(List.of(
                new DirectConversationRow(
                        20L, "peerb", "Người Dùng B", 101L,
                        "Hẹn gặp tối nay nhé", "2026-12-06T16:30:00+07:00", true
                ),
                new DirectConversationRow(
                        30L, "peerc", "Người Dùng C", 99L,
                        "Cảm ơn bạn", "2026-12-06T15:10:00+07:00", false
                )
        ));
        when(presence.isOnlineByUsername("peerb")).thenReturn(true);
        when(presence.isOnlineByUsername("peerc")).thenReturn(false);

        DirectMessageService service = new DirectMessageService(repo, presence);
        List<DirectConversationDto> conversations = service.getDirectConversations(10L);

        assertEquals(2, conversations.size());
        assertEquals("peerb", conversations.get(0).peerUsername());
        assertTrue(conversations.get(0).online());
        assertTrue(conversations.get(0).lastMessageOutgoing());
        assertEquals("peerc", conversations.get(1).peerUsername());
        assertFalse(conversations.get(1).online());
        assertFalse(conversations.get(1).lastMessageOutgoing());
    }

    @Test
    void returnsEmptyListWhenUserHasNoDirectMessages() {
        DirectMessageRepository repo = mock(DirectMessageRepository.class);
        PresenceService presence = mock(PresenceService.class);
        when(repo.findDirectConversationsForUser(99L)).thenReturn(List.of());

        DirectMessageService service = new DirectMessageService(repo, presence);
        List<DirectConversationDto> conversations = service.getDirectConversations(99L);

        assertTrue(conversations.isEmpty());
    }
}
