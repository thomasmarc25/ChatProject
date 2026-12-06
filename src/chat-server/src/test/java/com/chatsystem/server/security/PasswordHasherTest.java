package com.chatsystem.server.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    private static final String SEED_USER_HASH =
            "{pbkdf2@sha256$310000$Y2hhdHN5c3RlbS1zZWVkLTIwMjY=$cvAxwqWazA1AqdbLFzVnx31KJ+gelwqoWLMNdpt3YYw=}";
    private static final String SEED_ADMIN_HASH =
            "{pbkdf2@sha256$310000$Y2hhdHN5c3RlbS1zZWVkLTIwMjY=$Jo+AWDZ/vFsq865Ss8+JsNs1IFlijhr1LqvivDVwQFk=}";

    private final PasswordHasher hasher = new PasswordHasher();

    @Test
    void hashesWithRandomSaltAndVerifiesPassword() {
        String raw = "MatKhauTest#2026";
        String first = hasher.hash(raw);
        String second = hasher.hash(raw);

        assertTrue(first.startsWith("{pbkdf2@sha256$310000$"));
        assertTrue(first.endsWith("}"));
        assertNotEquals(raw, first);
        assertNotEquals(first, second);
        assertTrue(hasher.matches(raw, first));
        assertTrue(hasher.matches(raw, second));
        assertFalse(hasher.matches("SaiMatKhau#2026", first));
    }

    @Test
    void matchesSeedScriptHashes() {
        assertTrue(hasher.matches("UserDemo#2026", SEED_USER_HASH));
        assertFalse(hasher.matches("WrongPass#2026", SEED_USER_HASH));
        assertTrue(hasher.matches("AdminDemo#2026", SEED_ADMIN_HASH));
        assertFalse(hasher.matches("UserDemo#2026", SEED_ADMIN_HASH));
    }
}
