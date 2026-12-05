package com.chatsystem.server.security;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-side authenticated session registry backed by cryptographically random opaque tokens.
 * Only successful username/password authentication may create a session.
 */
@Component
public class AuthSessionManager {

    private static final int TOKEN_BYTES = 32;

    public record AuthenticatedSession(
            String token,
            long userId,
            String username,
            String role,
            Long loginHistoryId,
            Instant createdAt,
            Instant lastActivityAt
    ) {
        AuthenticatedSession touched(Instant now) {
            return new AuthenticatedSession(token, userId, username, role, loginHistoryId, createdAt, now);
        }
    }

    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentHashMap<String, AuthenticatedSession> sessionsByToken = new ConcurrentHashMap<>();

    public AuthenticatedSession createSession(long userId, String username, String role) {
        return createSession(userId, username, role, null);
    }

    public AuthenticatedSession createSession(long userId, String username, String role, Long loginHistoryId) {
        byte[] raw = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant now = Instant.now();
        AuthenticatedSession session = new AuthenticatedSession(token, userId, username, role, loginHistoryId, now, now);
        sessionsByToken.put(token, session);
        return session;
    }

    public Optional<AuthenticatedSession> findSession(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String trimmed = token.strip();
        AuthenticatedSession existing = sessionsByToken.get(trimmed);
        if (existing == null) {
            return Optional.empty();
        }
        AuthenticatedSession updated = existing.touched(Instant.now());
        sessionsByToken.replace(trimmed, existing, updated);
        return Optional.of(updated);
    }

    public boolean invalidate(String token) {
        return invalidateAndReturn(token).isPresent();
    }

    public Optional<AuthenticatedSession> invalidateAndReturn(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(sessionsByToken.remove(token.strip()));
    }

    public void invalidateAllForUser(long userId) {
        sessionsByToken.entrySet().removeIf(entry -> entry.getValue().userId() == userId);
    }

    public int activeSessionCount() {
        return sessionsByToken.size();
    }

    public int activeSessionCountForUser(long userId) {
        int count = 0;
        for (AuthenticatedSession session : sessionsByToken.values()) {
            if (session.userId() == userId) {
                count++;
            }
        }
        return count;
    }

    public boolean isUserOnline(long userId) {
        return activeSessionCountForUser(userId) > 0;
    }

    public boolean isUsernameOnline(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        String normalized = username.strip().replace("@", "").toLowerCase(Locale.ROOT);
        for (AuthenticatedSession session : sessionsByToken.values()) {
            if (session.username() != null && session.username().equalsIgnoreCase(normalized)) {
                return true;
            }
        }
        return false;
    }

    public Set<String> onlineUsernames() {
        Set<String> result = new TreeSet<>();
        for (AuthenticatedSession session : sessionsByToken.values()) {
            if (session.username() != null && !session.username().isBlank()) {
                result.add(session.username().toLowerCase(Locale.ROOT));
            }
        }
        return result;
    }
}
