package com.chatsystem.server.service;

import com.chatsystem.server.repository.LoginHistoryRepository;
import com.chatsystem.server.repository.LoginHistoryRepository.LoginHistoryRecord;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.security.PasswordHasher;
import com.chatsystem.server.service.AuthService.AuthException;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class AuthLoginHistoryTest {

    @Test
    void revokesOnlySessionsWhoseLoginRowsClosedAfterCommit() {
        LoginHistoryRepository historyRepo = mock(LoginHistoryRepository.class);
        AuthSessionManager sessions = new AuthSessionManager();
        AuthService authService = new AuthService(mock(UserAccountRepository.class), historyRepo,
                mock(AppOpenEventService.class), mock(PasswordHasher.class), sessions);
        var prior = sessions.createSession(1L, "member", "USER", 10L);
        var peer = sessions.createSession(2L, "peer", "USER", 11L);
        when(historyRepo.recordLogoutForUser(1L)).thenReturn(List.of(10L));

        TransactionSynchronizationManager.initSynchronization();
        try {
            authService.revokeUserSessions(1L);
            assertTrue(sessions.isActive(prior.token()));
            var next = sessions.createSession(1L, "member", "USER", 12L);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            assertFalse(sessions.isActive(prior.token()));
            assertTrue(sessions.isActive(peer.token()));
            assertTrue(sessions.isActive(next.token()));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void failedLoginsCreateNoHistoryRecords() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        LoginHistoryRepository historyRepo = mock(LoginHistoryRepository.class);
        AppOpenEventService appOpenService = mock(AppOpenEventService.class);
        PasswordHasher hasher = new PasswordHasher();
        AuthService authService = new AuthService(userRepo, historyRepo, appOpenService, hasher, new AuthSessionManager());

        String validHash = hasher.hash("Secret#2026");
        AuthUserRecord activeUser = new AuthUserRecord(
                1L, "nguyenvanan", validHash, "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        AuthUserRecord lockedUser = new AuthUserRecord(
                4L, "phamminhchau", validHash, "Phạm Minh Châu", "chau@chatsystem.vn",
                null, "2003-05-30", "FEMALE", "USER", true, "2026-01-24T14:20:00+07:00"
        );

        when(userRepo.findActiveByUsernameIgnoreCase("nguyenvanan")).thenReturn(Optional.of(activeUser));
        when(userRepo.findActiveByUsernameIgnoreCase("phamminhchau")).thenReturn(Optional.of(lockedUser));
        when(userRepo.findActiveByUsernameIgnoreCase("ghost")).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> authService.login("nguyenvanan", "WrongPass#999", "127.0.0.1"));
        assertThrows(AuthException.class, () -> authService.login("phamminhchau", "Secret#2026", "127.0.0.1"));
        assertThrows(AuthException.class, () -> authService.login("ghost", "Secret#2026", "127.0.0.1"));
        assertThrows(AuthException.class, () -> authService.login("", "Secret#2026", "127.0.0.1"));

        verifyNoInteractions(historyRepo);
    }

    @Test
    void successfulLoginRecordsOnceAndSessionValidationDoesNotCreateExtraRows() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        LoginHistoryRepository historyRepo = mock(LoginHistoryRepository.class);
        AppOpenEventService appOpenService = mock(AppOpenEventService.class);
        PasswordHasher hasher = new PasswordHasher();
        AuthService authService = new AuthService(userRepo, historyRepo, appOpenService, hasher, new AuthSessionManager());

        String validHash = hasher.hash("Secret#2026");
        AuthUserRecord activeUser = new AuthUserRecord(
                1L, "nguyenvanan", validHash, "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        when(userRepo.findActiveByUsernameIgnoreCase("nguyenvanan")).thenReturn(Optional.of(activeUser));
        when(userRepo.findActiveById(1L)).thenReturn(Optional.of(activeUser));
        when(historyRepo.recordLogin(1L, "127.0.0.1"))
                .thenReturn(new LoginHistoryRecord(55L, 1L, "2026-12-04T10:20:00+07:00", "127.0.0.1"));

        AuthService.LoginResult result = authService.login("nguyenvanan", "Secret#2026", "127.0.0.1");
        assertEquals(55L, result.loginHistoryId());

        // Repeated session checks during navigation must not insert additional login rows
        authService.requireAuthenticatedUser(result.sessionToken());
        authService.requireAuthenticatedUser(result.sessionToken());

        verify(historyRepo, times(1)).recordLogin(1L, "127.0.0.1");
        verifyNoMoreInteractions(historyRepo);

        assertTrue(authService.logout(result.sessionToken()));
        verify(historyRepo, times(1)).recordLogout(55L);
    }
}
