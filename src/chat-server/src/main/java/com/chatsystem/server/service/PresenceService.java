package com.chatsystem.server.service;

import com.chatsystem.server.dto.FriendPresenceDto;
import com.chatsystem.server.repository.FriendPresenceRepository;
import com.chatsystem.server.repository.FriendPresenceRepository.FriendSummary;
import com.chatsystem.server.security.AuthSessionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Server-side online presence service (Rule 10 of {@code docs/database-design.md}).
 * Online/offline state is computed exclusively from active authenticated sessions in
 * {@link AuthSessionManager}, never persisted as a stale database flag.
 */
@Service
public class PresenceService {

    private final AuthSessionManager sessionManager;
    private final FriendPresenceRepository friendPresenceRepository;

    public PresenceService(
            AuthSessionManager sessionManager,
            FriendPresenceRepository friendPresenceRepository
    ) {
        this.sessionManager = sessionManager;
        this.friendPresenceRepository = friendPresenceRepository;
    }

    public boolean isOnlineByUsername(String username) {
        return sessionManager.isUsernameOnline(username);
    }

    public List<String> getOnlineUsernames() {
        return new ArrayList<>(sessionManager.onlineUsernames());
    }

    public Map<String, Boolean> getPresenceForUsernames(Collection<String> requestedUsernames) {
        Set<String> onlineSet = sessionManager.onlineUsernames();
        Map<String, Boolean> presence = new LinkedHashMap<>();
        if (requestedUsernames == null || requestedUsernames.isEmpty()) {
            for (String onlineUser : onlineSet) {
                presence.put(onlineUser, true);
            }
            return presence;
        }
        for (String raw : requestedUsernames) {
            if (raw == null) {
                continue;
            }
            String normalized = raw.strip().replace("@", "").toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                presence.put(normalized, onlineSet.contains(normalized));
            }
        }
        return presence;
    }

    @Transactional(readOnly = true)
    public List<FriendPresenceDto> getFriendsPresence(long actingUserId) {
        List<FriendSummary> friends = friendPresenceRepository.findAcceptedFriends(actingUserId);
        List<FriendPresenceDto> result = new ArrayList<>(friends.size());
        for (FriendSummary friend : friends) {
            boolean online = sessionManager.isUserOnline(friend.userId());
            result.add(new FriendPresenceDto(friend.userId(), friend.username(), friend.fullName(), online));
        }
        return result;
    }
}
