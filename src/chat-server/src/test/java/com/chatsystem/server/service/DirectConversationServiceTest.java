package com.chatsystem.server.service;

import com.chatsystem.server.dto.DirectConversationDto;
import com.chatsystem.server.repository.DirectMessageRepository;
import com.chatsystem.server.repository.DirectMessageRepository.DirectConversationRow;
import com.chatsystem.server.repository.DirectMessageRepository.UserRecord;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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

    @Test
    void opensFirstConversationWithFriendWithoutPersistingPlaceholderMessage() {
        DirectMessageRepository repo = mock(DirectMessageRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserRecord alice = new UserRecord(10L, "alice", "Nguyễn Minh Anh", false);
        UserRecord bob = new UserRecord(20L, "bob", "Trần Quốc Bảo", false);

        when(repo.findActiveUserByUsername("alice")).thenReturn(Optional.of(alice));
        when(repo.findActiveUserByUsername("bob")).thenReturn(Optional.of(bob));
        when(repo.isBlockedEitherWay(10L, 20L)).thenReturn(false);
        when(repo.areFriends(10L, 20L)).thenReturn(true);
        when(repo.findLatestDirectConversationWithPeer(10L, 20L)).thenReturn(Optional.empty());
        when(presence.isOnlineByUsername("bob")).thenReturn(true);

        DirectMessageService service = new DirectMessageService(repo, presence);
        DirectConversationDto opened = service.openDirectConversation("alice", "@bob");

        assertEquals(20L, opened.peerUserId());
        assertEquals("bob", opened.peerUsername());
        assertEquals("Trần Quốc Bảo", opened.peerFullName());
        assertEquals(0L, opened.lastMessageId());
        assertEquals("", opened.lastMessageContent());
        assertTrue(opened.online());
        verify(repo, never()).insertDirectMessage(alice, bob, "");
    }

    @Test
    void opensFirstConversationWithNonFriendWithoutPersistingPlaceholderMessage() {
        DirectMessageRepository repo = mock(DirectMessageRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserRecord alice = new UserRecord(10L, "alice", "Nguyễn Minh Anh", false);
        UserRecord stranger = new UserRecord(30L, "stranger", "Người Lạ", false);

        when(repo.findActiveUserByUsername("alice")).thenReturn(Optional.of(alice));
        when(repo.findActiveUserByUsername("stranger")).thenReturn(Optional.of(stranger));
        when(repo.isBlockedEitherWay(10L, 30L)).thenReturn(false);
        when(repo.areFriends(10L, 30L)).thenReturn(false);
        when(repo.findLatestDirectConversationWithPeer(10L, 30L)).thenReturn(Optional.empty());
        when(presence.isOnlineByUsername("stranger")).thenReturn(false);

        DirectMessageService service = new DirectMessageService(repo, presence);
        DirectConversationDto opened = service.openDirectConversation("alice", "stranger");

        assertEquals(30L, opened.peerUserId());
        assertEquals("stranger", opened.peerUsername());
        assertEquals("Người Lạ", opened.peerFullName());
        assertEquals(0L, opened.lastMessageId());
        assertEquals("", opened.lastMessageContent());
        assertFalse(opened.online());
        verify(repo, never()).insertDirectMessage(alice, stranger, "");
    }

    @Test
    void rejectsOpeningConversationWhenBlockedOrSelfOrLocked() {
        DirectMessageRepository repo = mock(DirectMessageRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserRecord alice = new UserRecord(10L, "alice", "Nguyễn Minh Anh", false);
        UserRecord blockedPeer = new UserRecord(20L, "blocked", "Người Bị Chặn", false);
        UserRecord lockedPeer = new UserRecord(40L, "locked", "Tài Khoản Khóa", true);

        when(repo.findActiveUserByUsername("alice")).thenReturn(Optional.of(alice));
        when(repo.findActiveUserByUsername("blocked")).thenReturn(Optional.of(blockedPeer));
        when(repo.findActiveUserByUsername("locked")).thenReturn(Optional.of(lockedPeer));

        when(repo.isBlockedEitherWay(10L, 20L)).thenReturn(true);

        DirectMessageService service = new DirectMessageService(repo, presence);

        IllegalStateException blockedEx = assertThrows(
                IllegalStateException.class,
                () -> service.openDirectConversation("alice", "blocked")
        );
        assertTrue(blockedEx.getMessage().contains("chặn"));

        IllegalStateException lockedEx = assertThrows(
                IllegalStateException.class,
                () -> service.openDirectConversation("alice", "locked")
        );
        assertTrue(lockedEx.getMessage().contains("bị khóa"));

        assertThrows(IllegalArgumentException.class, () -> service.openDirectConversation("alice", "alice"));
    }
}
