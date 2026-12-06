package com.chatsystem.server.service;

import com.chatsystem.server.dto.FriendPresenceDto;
import com.chatsystem.server.repository.FriendPresenceRepository;
import com.chatsystem.server.repository.FriendPresenceRepository.FriendSummary;
import com.chatsystem.server.security.AuthSessionManager;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PresenceServiceTest {

    @Test
    void tracksOnlineAcrossTwoSessionsAndOfflineAfterLastSessionEnds() {
        AuthSessionManager sessionManager = new AuthSessionManager();
        FriendPresenceRepository friendRepo = mock(FriendPresenceRepository.class);
        PresenceService presenceService = new PresenceService(sessionManager, friendRepo);

        assertFalse(presenceService.isOnlineByUsername("nguyenvanan"));

        var session1 = sessionManager.createSession(1L, "nguyenvanan", "USER", 10L);
        assertTrue(presenceService.isOnlineByUsername("nguyenvanan"));
        assertEquals(1, sessionManager.activeSessionCountForUser(1L));

        var session2 = sessionManager.createSession(1L, "nguyenvanan", "USER", 11L);
        assertTrue(presenceService.isOnlineByUsername("nguyenvanan"));
        assertEquals(2, sessionManager.activeSessionCountForUser(1L));

        // First session ends -> user MUST stay online because session 2 is still active
        sessionManager.invalidate(session1.token());
        assertTrue(presenceService.isOnlineByUsername("nguyenvanan"));
        assertEquals(1, sessionManager.activeSessionCountForUser(1L));

        // Second (last) session ends -> user becomes offline
        sessionManager.invalidate(session2.token());
        assertFalse(presenceService.isOnlineByUsername("nguyenvanan"));
        assertEquals(0, sessionManager.activeSessionCountForUser(1L));
    }

    @Test
    void mapsFriendListAndRequestedUsernamesPresence() {
        AuthSessionManager sessionManager = new AuthSessionManager();
        FriendPresenceRepository friendRepo = mock(FriendPresenceRepository.class);
        PresenceService presenceService = new PresenceService(sessionManager, friendRepo);

        sessionManager.createSession(2L, "tranthibich", "USER", 20L);
        when(friendRepo.findAcceptedFriends(1L)).thenReturn(List.of(
                new FriendSummary(2L, "tranthibich", "Trần Thị Bích Ngọc"),
                new FriendSummary(3L, "lehoangnam", "Lê Hoàng Nam")
        ));

        Map<String, Boolean> map = presenceService.getPresenceForUsernames(List.of("@TranThiBich", "lehoangnam"));
        assertEquals(Boolean.TRUE, map.get("tranthibich"));
        assertEquals(Boolean.FALSE, map.get("lehoangnam"));

        List<FriendPresenceDto> friends = presenceService.getFriendsPresence(1L);
        assertEquals(2, friends.size());
        assertTrue(friends.get(0).online());
        assertFalse(friends.get(1).online());
    }
}
