package com.chatsystem.server.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthSessionManagerTest {

    @Test
    void createsFindsAndInvalidatesSessions() {
        AuthSessionManager manager = new AuthSessionManager();
        var s1 = manager.createSession(10L, "alice", "USER");
        var s2 = manager.createSession(10L, "alice", "USER");

        assertNotEquals(s1.token(), s2.token());
        assertEquals(2, manager.activeSessionCount());
        assertTrue(manager.findSession(s1.token()).isPresent());
        assertEquals("alice", manager.findSession(s1.token()).orElseThrow().username());

        assertTrue(manager.invalidate(s1.token()));
        assertFalse(manager.findSession(s1.token()).isPresent());
        assertTrue(manager.findSession(s2.token()).isPresent());

        manager.invalidateAllForUser(10L);
        assertEquals(0, manager.activeSessionCount());
        assertFalse(manager.findSession(s2.token()).isPresent());
    }

    @Test
    void rejectsNullOrUnknownTokens() {
        AuthSessionManager manager = new AuthSessionManager();
        assertTrue(manager.findSession(null).isEmpty());
        assertTrue(manager.findSession("   ").isEmpty());
        assertTrue(manager.findSession("forged-demo-token").isEmpty());
    }
}
