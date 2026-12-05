package com.chatsystem.server.service;

import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.LoginHistoryRepository;
import com.chatsystem.server.repository.LoginHistoryRepository.LoginHistoryRecord;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.security.PasswordHasher;
import com.chatsystem.server.service.AuthService.AuthException;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServiceRoleTest {

    @Test
    void enforcesAdminRoleUsingServerSideSession() {
        UserAccountRepository repo = mock(UserAccountRepository.class);
        LoginHistoryRepository historyRepo = mock(LoginHistoryRepository.class);
        AppOpenEventService appOpenService = mock(AppOpenEventService.class);
        PasswordHasher hasher = new PasswordHasher();
        AuthSessionManager sessionManager = new AuthSessionManager();
        AuthService authService = new AuthService(repo, historyRepo, appOpenService, hasher, sessionManager);

        when(historyRepo.recordLogin(anyLong(), any()))
                .thenAnswer(inv -> new LoginHistoryRecord(100L, inv.getArgument(0), "2026-12-04T10:20:00+07:00", inv.getArgument(1)));

        String userHash = hasher.hash("UserPass#2026");
        String adminHash = hasher.hash("AdminPass#2026");

        AuthUserRecord normalUser = new AuthUserRecord(
                1L, "nguyenvanan", userHash, "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        AuthUserRecord adminUser = new AuthUserRecord(
                25L, "admin", adminHash, "Quản Trị Hệ Thống", "admin@chatsystem.vn",
                null, "1998-01-01", "OTHER", "ADMIN", false, "2025-12-31T23:00:00+07:00"
        );

        when(repo.findActiveByUsernameIgnoreCase("nguyenvanan")).thenReturn(Optional.of(normalUser));
        when(repo.findActiveById(1L)).thenReturn(Optional.of(normalUser));
        when(repo.findActiveByUsernameIgnoreCase("admin")).thenReturn(Optional.of(adminUser));
        when(repo.findActiveById(25L)).thenReturn(Optional.of(adminUser));

        AuthService.LoginResult userLogin = authService.login("nguyenvanan", "UserPass#2026");
        AuthService.LoginResult adminLogin = authService.login("admin", "AdminPass#2026");

        AuthException unauth = assertThrows(AuthException.class, () -> authService.requireAdminUser(null));
        assertEquals("UNAUTHENTICATED", unauth.errorCode());

        AuthException forbidden = assertThrows(AuthException.class, () -> authService.requireAdminUser(userLogin.sessionToken()));
        assertEquals("FORBIDDEN", forbidden.errorCode());

        RegisteredUserDto verifiedAdmin = authService.requireAdminUser(adminLogin.sessionToken());
        assertEquals("admin", verifiedAdmin.username());
        assertEquals("ADMIN", verifiedAdmin.role());
    }
}
