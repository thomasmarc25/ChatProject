package com.chatsystem.server.service;

import com.chatsystem.server.repository.LoginHistoryRepository;
import com.chatsystem.server.repository.LoginHistoryRepository.LoginHistoryRecord;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.security.PasswordHasher;
import com.chatsystem.server.service.AuthService.AuthException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthChangePasswordTest {

    @Test
    void rejectsWrongCurrentPasswordAndInvalidNewPasswordWithoutUpdatingHash() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        LoginHistoryRepository historyRepo = mock(LoginHistoryRepository.class);
        AppOpenEventService appOpenService = mock(AppOpenEventService.class);
        PasswordHasher hasher = new PasswordHasher();
        AuthSessionManager sessionManager = new AuthSessionManager();
        AuthService authService = new AuthService(userRepo, historyRepo, appOpenService, hasher, sessionManager);

        String oldHash = hasher.hash("OldPass#2026");
        AuthUserRecord user = new AuthUserRecord(
                1L, "nguyenvanan", oldHash, "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        when(userRepo.findActiveByUsernameIgnoreCase("nguyenvanan")).thenReturn(Optional.of(user));
        when(userRepo.findActiveById(1L)).thenReturn(Optional.of(user));
        when(historyRepo.recordLogin(anyLong(), any()))
                .thenReturn(new LoginHistoryRecord(1L, 1L, "2026-12-05T23:30:00+07:00", "127.0.0.1"));

        String token = authService.login("nguyenvanan", "OldPass#2026", "127.0.0.1").sessionToken();

        AuthException wrongCurrent = assertThrows(AuthException.class,
                () -> authService.changePassword(token, "WrongOld#999", "NewPass#2026", "NewPass#2026"));
        assertEquals("INVALID_CURRENT_PASSWORD", wrongCurrent.errorCode());

        AuthException shortNew = assertThrows(AuthException.class,
                () -> authService.changePassword(token, "OldPass#2026", "123", "123"));
        assertEquals("VALIDATION_ERROR", shortNew.errorCode());

        AuthException mismatch = assertThrows(AuthException.class,
                () -> authService.changePassword(token, "OldPass#2026", "NewPass#2026", "OtherPass#2026"));
        assertEquals("VALIDATION_ERROR", mismatch.errorCode());

        AuthException sameAsOld = assertThrows(AuthException.class,
                () -> authService.changePassword(token, "OldPass#2026", "OldPass#2026", "OldPass#2026"));
        assertEquals("VALIDATION_ERROR", sameAsOld.errorCode());

        verify(userRepo, never()).updatePasswordHash(anyLong(), anyString());
    }

    @Test
    void updatesPasswordHashWhenCurrentPasswordAndConfirmationAreValid() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        LoginHistoryRepository historyRepo = mock(LoginHistoryRepository.class);
        AppOpenEventService appOpenService = mock(AppOpenEventService.class);
        PasswordHasher hasher = new PasswordHasher();
        AuthSessionManager sessionManager = new AuthSessionManager();
        AuthService authService = new AuthService(userRepo, historyRepo, appOpenService, hasher, sessionManager);

        String oldHash = hasher.hash("OldPass#2026");
        AuthUserRecord user = new AuthUserRecord(
                1L, "nguyenvanan", oldHash, "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        when(userRepo.findActiveByUsernameIgnoreCase("nguyenvanan")).thenReturn(Optional.of(user));
        when(userRepo.findActiveById(1L)).thenReturn(Optional.of(user));
        when(historyRepo.recordLogin(anyLong(), any()))
                .thenReturn(new LoginHistoryRecord(1L, 1L, "2026-12-05T23:30:00+07:00", "127.0.0.1"));
        when(userRepo.updatePasswordHash(eq(1L), anyString())).thenReturn(true);

        String token = authService.login("nguyenvanan", "OldPass#2026", "127.0.0.1").sessionToken();
        authService.changePassword(token, "OldPass#2026", "NewPass#2026", "NewPass#2026");

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(userRepo).updatePasswordHash(eq(1L), hashCaptor.capture());
        String savedHash = hashCaptor.getValue();

        assertNotEquals("NewPass#2026", savedHash);
        assertNotEquals(oldHash, savedHash);
        assertTrue(hasher.matches("NewPass#2026", savedHash));
        assertFalse(hasher.matches("OldPass#2026", savedHash));
    }
}
