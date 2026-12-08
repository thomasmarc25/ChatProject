package com.chatsystem.server.service;

import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.repository.UserAccountRepository.UserLockRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.service.AccountLockService.AccountLockResultDto;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountLockServiceTest {

    @Test
    void locksAndUnlocksUserAccountRevokingSessionsOnlyOnLockAndBlockingAdminTargets() {
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        AuthSessionManager sessionManager = mock(AuthSessionManager.class);

        AuthUserRecord regularUser = new AuthUserRecord(
                10L, "locktest01", "hash", "Nguyễn Khóa Thử", "lock01@test.vn",
                "Q1", "2002-01-01", "MALE", "USER", false, "2026-01-01T09:00:00+07:00"
        );
        AuthUserRecord otherAdmin = new AuthUserRecord(
                26L, "admin2", "hash", "Quản Trị 2", "admin2@test.vn",
                null, "1998-01-01", "OTHER", "ADMIN", false, "2026-01-01T09:00:00+07:00"
        );
        UserLockRecord lockedRow = new UserLockRecord(
                10L, "locktest01", "Nguyễn Khóa Thử", "lock01@test.vn", "USER", true, "2026-12-08T12:00:00+07:00"
        );
        UserLockRecord unlockedRow = new UserLockRecord(
                10L, "locktest01", "Nguyễn Khóa Thử", "lock01@test.vn", "USER", false, "2026-12-08T12:01:00+07:00"
        );

        when(accountRepo.findActiveById(10L)).thenReturn(Optional.of(regularUser));
        when(accountRepo.findActiveById(26L)).thenReturn(Optional.of(otherAdmin));
        when(accountRepo.findActiveById(999L)).thenReturn(Optional.empty());
        when(accountRepo.updateLockStatus(10L, true)).thenReturn(Optional.of(lockedRow));
        when(accountRepo.updateLockStatus(10L, false)).thenReturn(Optional.of(unlockedRow));

        AccountLockService service = new AccountLockService(accountRepo, sessionManager);

        AccountLockResultDto locked = service.lockAccount(25L, 10L);
        assertTrue(locked.locked());
        assertEquals("LOCKED", locked.accountStatus());
        assertEquals("locktest01", locked.username());
        verify(sessionManager).invalidateAllForUser(10L);

        AuthSessionManager unlockSessionManager = mock(AuthSessionManager.class);
        AccountLockService unlockService = new AccountLockService(accountRepo, unlockSessionManager);
        AccountLockResultDto unlocked = unlockService.unlockAccount(25L, 10L);
        assertFalse(unlocked.locked());
        assertEquals("ACTIVE", unlocked.accountStatus());
        verify(unlockSessionManager, never()).invalidateAllForUser(10L);

        ProfileException selfEx = assertThrows(ProfileException.class, () -> service.setAccountLocked(25L, 25L, true));
        assertEquals("FORBIDDEN", selfEx.errorCode());

        ProfileException adminEx = assertThrows(ProfileException.class, () -> service.setAccountLocked(25L, 26L, true));
        assertEquals("FORBIDDEN", adminEx.errorCode());

        ProfileException missingEx = assertThrows(ProfileException.class, () -> service.setAccountLocked(25L, 999L, true));
        assertEquals("NOT_FOUND", missingEx.errorCode());
    }
}
