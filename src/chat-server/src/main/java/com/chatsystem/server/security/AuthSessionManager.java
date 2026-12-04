package com.chatsystem.server.security;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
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
            Instant createdAt,
            Instant lastActivityAt
    ) {
        AuthenticatedSession touched(Instant now) {
            return new AuthenticatedSession(token, userId, username, role, createdAt, now);
        }
    }

    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentHashMap<String, AuthenticatedSession> sessionsByToken = new ConcurrentHashMap<>();

    public AuthenticatedSession createSession(long userId, String username, String role) {
        byte[] raw = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant now = Instant.now();
        AuthenticatedSession session = new AuthenticatedSession(token, userId, username, role, now, now);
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
        if (token == null || token.isBlank()) {
            return false;
        }
        return sessionsByToken.remove(token.strip()) != null;
    }

    public void invalidateAllForUser(long userId) {
        sessionsByToken.entrySet().removeIf(entry -> entry.getValue().userId() == userId);
    }

    public int activeSessionCount() {
        return sessionsByToken.size();
    }
}
