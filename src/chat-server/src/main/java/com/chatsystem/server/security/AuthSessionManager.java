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
import java.util.concurrent.atomic.AtomicReference;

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
            Instant lastActivityAt,
            boolean presenceAttached
    ) {
        AuthenticatedSession touched(Instant now) {
            return new AuthenticatedSession(token, userId, username, role, loginHistoryId, createdAt, now,
                    presenceAttached);
        }

        AuthenticatedSession withPresence(boolean attached) {
            return new AuthenticatedSession(token, userId, username, role, loginHistoryId, createdAt, lastActivityAt,
                    attached);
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
        AuthenticatedSession session = new AuthenticatedSession(token, userId, username, role, loginHistoryId, now, now, true);
        sessionsByToken.put(token, session);
        return session;
    }

    public Optional<AuthenticatedSession> findSession(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String trimmed = token.strip();
        return Optional.ofNullable(sessionsByToken.computeIfPresent(trimmed,
                (key, session) -> session.touched(Instant.now())));
    }

    public void awaitPresence(String token) {
        sessionsByToken.computeIfPresent(token, (key, session) -> session.withPresence(false));
    }

    public boolean startPresence(String token) {
        return sessionsByToken.computeIfPresent(token, (key, session) -> session.withPresence(true)) != null;
    }

    public Optional<AuthenticatedSession> expireUnattached(String token) {
        var expired = new AtomicReference<AuthenticatedSession>();
        sessionsByToken.computeIfPresent(token, (key, session) -> {
            if (session.presenceAttached()) return session;
            expired.set(session);
            return null;
        });
        return Optional.ofNullable(expired.get());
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

    public void invalidateByLoginHistoryIds(Set<Long> loginHistoryIds) {
        sessionsByToken.values().removeIf(session -> session.loginHistoryId() != null
                && loginHistoryIds.contains(session.loginHistoryId()));
    }

    public boolean isActive(String token) {
        return token != null && sessionsByToken.containsKey(token);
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
        return sessionsByToken.values().stream().anyMatch(s -> s.userId() == userId && s.presenceAttached());
    }

    public boolean isUsernameOnline(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        String normalized = username.strip().replace("@", "").toLowerCase(Locale.ROOT);
        for (AuthenticatedSession session : sessionsByToken.values()) {
            if (session.presenceAttached() && session.username() != null && session.username().equalsIgnoreCase(normalized)) {
                return true;
            }
        }
        return false;
    }

    public Set<String> onlineUsernames() {
        Set<String> result = new TreeSet<>();
        for (AuthenticatedSession session : sessionsByToken.values()) {
            if (session.presenceAttached() && session.username() != null && !session.username().isBlank()) {
                result.add(session.username().toLowerCase(Locale.ROOT));
            }
        }
        return result;
    }
}
