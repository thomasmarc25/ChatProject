package com.chatsystem.server.service;

import com.chatsystem.server.repository.AppOpenEventRepository;
import com.chatsystem.server.repository.AppOpenEventRepository.AppOpenRecord;
import com.chatsystem.server.repository.LoginHistoryRepository;
import com.chatsystem.server.repository.LoginHistoryRepository.LoginHistoryRecord;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.security.PasswordHasher;
import com.chatsystem.server.service.AuthService.AuthException;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AppOpenEventServiceTest {

    @Test
    void validatesUuidFormat() {
        assertThrows(IllegalArgumentException.class, () -> AppOpenEventService.parseLaunchId(null));
        assertThrows(IllegalArgumentException.class, () -> AppOpenEventService.parseLaunchId("   "));
        assertThrows(IllegalArgumentException.class, () -> AppOpenEventService.parseLaunchId("not-a-uuid"));
        UUID valid = UUID.randomUUID();
        assertEquals(valid, AppOpenEventService.parseLaunchId("  " + valid + "  "));
    }

    @Test
    void failedLoginRecordsNoAppOpenAndRepeatedLoginInSameLaunchIsIdempotent() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        LoginHistoryRepository historyRepo = mock(LoginHistoryRepository.class);
        AppOpenEventRepository appOpenRepo = mock(AppOpenEventRepository.class);
        AppOpenEventService appOpenService = new AppOpenEventService(appOpenRepo);
        PasswordHasher hasher = new PasswordHasher();
        AuthService authService = new AuthService(userRepo, historyRepo, appOpenService, hasher, new AuthSessionManager());

        String hash = hasher.hash("Pass#2026");
        AuthUserRecord user = new AuthUserRecord(
                1L, "nguyenvanan", hash, "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        UUID launchId = UUID.randomUUID();

        when(userRepo.findActiveByUsernameIgnoreCase("nguyenvanan")).thenReturn(Optional.of(user));
        when(userRepo.findActiveById(1L)).thenReturn(Optional.of(user));
        when(historyRepo.recordLogin(1L, "127.0.0.1"))
                .thenReturn(new LoginHistoryRecord(10L, 1L, "2026-12-05T22:40:00+07:00", "127.0.0.1"))
                .thenReturn(new LoginHistoryRecord(11L, 1L, "2026-12-05T22:41:00+07:00", "127.0.0.1"));
        when(appOpenRepo.recordIfAbsent(eq(launchId), eq(1L)))
                .thenReturn(new AppOpenRecord(50L, launchId.toString(), 1L, "2026-12-05T22:40:00+07:00", true))
                .thenReturn(new AppOpenRecord(50L, launchId.toString(), 1L, "2026-12-05T22:40:00+07:00", false));

        // Failed login -> no app_open_events write
        assertThrows(AuthException.class, () -> authService.login("nguyenvanan", "Wrong#999", "127.0.0.1", launchId.toString()));
        verifyNoInteractions(appOpenRepo);

        // Unauthenticated RECORD_APP_OPEN -> rejected
        assertThrows(AuthException.class, () -> authService.recordAppOpenForSession(null, launchId.toString()));
        verifyNoInteractions(appOpenRepo);

        // First login in this launch -> creates 1 app open + 1 login history
        AuthService.LoginResult first = authService.login("nguyenvanan", "Pass#2026", "127.0.0.1", launchId.toString());
        assertEquals(50L, first.appOpenEventId());
        assertTrue(first.appOpenCreated());

        // Second login in the SAME launch -> creates 2nd login history, does NOT create 2nd app open
        AuthService.LoginResult second = authService.login("nguyenvanan", "Pass#2026", "127.0.0.1", launchId.toString());
        assertEquals(50L, second.appOpenEventId());
        assertFalse(second.appOpenCreated());

        verify(historyRepo, times(2)).recordLogin(1L, "127.0.0.1");
        verify(appOpenRepo, times(2)).recordIfAbsent(any(UUID.class), eq(1L));
    }
}
