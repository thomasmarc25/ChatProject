package com.chatsystem.server.service;

import com.chatsystem.server.dto.AdminUserListResultDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.AdminUserRepository;
import com.chatsystem.server.repository.AdminUserRepository.AdminUserRow;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.repository.UserAccountRepository.UserDeletionRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.service.AdminUserService.DeletedUserResultDto;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminUserServiceTest {

    @Test
    void computesSummaryCountsAppliesPresenceFilterAndPaginates() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        UserProfileService profileService = mock(UserProfileService.class);

        List<AdminUserRow> allUsers = List.of(
                new AdminUserRow(1L, "user1", "Nguyễn Một", "Q1", "2002-01-01", "MALE", "u1@test.vn", "USER", false, "ACTIVE", "2026-01-01T09:00:00"),
                new AdminUserRow(2L, "user2", "Trần Hai", "Q2", "2002-02-02", "FEMALE", "u2@test.vn", "USER", false, "ACTIVE", "2026-01-02T09:00:00"),
                new AdminUserRow(3L, "user3", "Lê Ba", "Q3", "2002-03-03", "MALE", "u3@test.vn", "USER", true, "LOCKED", "2026-01-03T09:00:00")
        );
        when(repo.findUsers("", "ALL", "CREATED_ASC")).thenReturn(allUsers);
        when(presence.isOnlineByUsername("user1")).thenReturn(true);
        when(presence.isOnlineByUsername("user2")).thenReturn(false);
        when(presence.isOnlineByUsername("user3")).thenReturn(false);

        AdminUserService service = new AdminUserService(
                repo, presence, accountRepo, profileService,
                mock(AuthSessionManager.class), mock(AccountLockService.class)
        );

        // Page 1 with pageSize 2
        AdminUserListResultDto page1 = service.listUsers("", "ALL", "ALL", "CREATED_ASC", 1, 2);
        assertEquals(3, page1.systemTotal());
        assertEquals(1, page1.systemOnline());
        assertEquals(1, page1.systemOffline());
        assertEquals(1, page1.systemLocked());
        assertEquals(3, page1.totalMatched());
        assertEquals(2, page1.totalPages());
        assertEquals(1, page1.page());
        assertEquals(2, page1.users().size());
        assertTrue(page1.users().get(0).online());
        assertFalse(page1.users().get(1).online());

        // Page 2 with pageSize 2
        AdminUserListResultDto page2 = service.listUsers("", "ALL", "ALL", "CREATED_ASC", 2, 2);
        assertEquals(1, page2.users().size());
        assertEquals("user3", page2.users().get(0).username());
        assertTrue(page2.users().get(0).locked());

        // Presence filter = ONLINE
        AdminUserListResultDto onlineOnly = service.listUsers("", "ALL", "ONLINE", "CREATED_ASC", 1, 10);
        assertEquals(1, onlineOnly.totalMatched());
        assertEquals(3, onlineOnly.systemTotal());
        assertEquals("user1", onlineOnly.users().get(0).username());
    }

    @Test
    void updatesTargetUserByPersistentIdAndBlocksAdminOrMissingTargets() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        UserProfileService profileService = mock(UserProfileService.class);

        AuthUserRecord targetUser = new AuthUserRecord(
                7L, "dangquanghuy", "hash", "Đặng Quang Huy", "huy@test.vn",
                "Q5", "2001-05-10", "MALE", "USER", false, "2026-02-01T09:00:00+07:00"
        );
        AuthUserRecord adminAccount = new AuthUserRecord(
                25L, "admin", "hash", "Quản Trị", "admin@test.vn",
                null, "1998-01-01", "OTHER", "ADMIN", false, "2026-01-01T09:00:00+07:00"
        );
        RegisteredUserDto updatedDto = new RegisteredUserDto(
                7L, "dangquanghuy", "Đặng Quang Huy Mới", "huy.new@test.vn",
                "Q1, TP.HCM", "2001-05-10", "MALE", "USER", "2026-02-01T09:00:00+07:00"
        );

        when(accountRepo.findActiveById(7L)).thenReturn(Optional.of(targetUser));
        when(accountRepo.findActiveById(25L)).thenReturn(Optional.of(adminAccount));
        when(accountRepo.findActiveById(999L)).thenReturn(Optional.empty());
        when(profileService.updateProfile(7L, "Đặng Quang Huy Mới", "huy.new@test.vn", "Q1, TP.HCM", "10/05/2001", "Nam"))
                .thenReturn(updatedDto);

        AdminUserService service = new AdminUserService(
                repo, presence, accountRepo, profileService,
                mock(AuthSessionManager.class), mock(AccountLockService.class)
        );

        RegisteredUserDto result = service.updateUser(7L, "Đặng Quang Huy Mới", "huy.new@test.vn", "Q1, TP.HCM", "10/05/2001", "Nam");
        assertEquals(7L, result.id());
        assertEquals("Đặng Quang Huy Mới", result.fullName());
        verify(profileService).updateProfile(7L, "Đặng Quang Huy Mới", "huy.new@test.vn", "Q1, TP.HCM", "10/05/2001", "Nam");

        ProfileException adminEx = assertThrows(
                ProfileException.class,
                () -> service.updateUser(25L, "Sửa Admin", "a@test.vn", null, null, "Nam")
        );
        assertEquals("FORBIDDEN", adminEx.errorCode());

        ProfileException notFoundEx = assertThrows(
                ProfileException.class,
                () -> service.updateUser(999L, "Không Tồn Tại", "x@test.vn", null, null, "Nam")
        );
        assertEquals("NOT_FOUND", notFoundEx.errorCode());
    }

    @Test
    void softDeletesTargetUserRevokesSessionsAndReportsRestrictedCases() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        UserProfileService profileService = mock(UserProfileService.class);
        AuthSessionManager sessionManager = mock(AuthSessionManager.class);

        UserDeletionRecord activeDisposable = new UserDeletionRecord(
                42L, "disposable01", "Tài Khoản Dùng Thử", "disp01@test.vn", "USER", null
        );
        UserDeletionRecord softDeletedDisposable = new UserDeletionRecord(
                42L, "disposable01", "Tài Khoản Dùng Thử", "disp01@test.vn", "USER", "2026-12-08T11:50:00+07:00"
        );
        UserDeletionRecord otherAdmin = new UserDeletionRecord(
                26L, "admin2", "Quản Trị 2", "admin2@test.vn", "ADMIN", null
        );
        UserDeletionRecord alreadyDeleted = new UserDeletionRecord(
                27L, "olddeleted", "Đã Xóa", "old@test.vn", "USER", "2026-05-20T10:00:00+07:00"
        );
        UserDeletionRecord fkBlockedUser = new UserDeletionRecord(
                43L, "fkblocked", "Ràng Buộc FK", "fk@test.vn", "USER", null
        );

        when(accountRepo.findByIdIncludingDeleted(42L)).thenReturn(Optional.of(activeDisposable));
        when(accountRepo.softDeleteUser(42L)).thenReturn(Optional.of(softDeletedDisposable));
        when(accountRepo.findByIdIncludingDeleted(26L)).thenReturn(Optional.of(otherAdmin));
        when(accountRepo.findByIdIncludingDeleted(27L)).thenReturn(Optional.of(alreadyDeleted));
        when(accountRepo.findByIdIncludingDeleted(999L)).thenReturn(Optional.empty());
        when(accountRepo.findByIdIncludingDeleted(43L)).thenReturn(Optional.of(fkBlockedUser));
        when(accountRepo.softDeleteUser(43L)).thenThrow(new DataIntegrityViolationException("FK restrict"));

        AdminUserService service = new AdminUserService(
                repo, presence, accountRepo, profileService, sessionManager, mock(AccountLockService.class)
        );

        DeletedUserResultDto result = service.deleteUser(25L, 42L);
        assertEquals(42L, result.userId());
        assertEquals("disposable01", result.username());
        assertEquals("SOFT_DELETE", result.deletionMode());
        assertEquals("2026-12-08T11:50:00+07:00", result.deletedAt());
        verify(sessionManager).invalidateAllForUser(42L);

        ProfileException selfEx = assertThrows(ProfileException.class, () -> service.deleteUser(25L, 25L));
        assertEquals("DELETE_RESTRICTED", selfEx.errorCode());

        ProfileException adminEx = assertThrows(ProfileException.class, () -> service.deleteUser(25L, 26L));
        assertEquals("DELETE_RESTRICTED", adminEx.errorCode());

        ProfileException alreadyEx = assertThrows(ProfileException.class, () -> service.deleteUser(25L, 27L));
        assertEquals("ALREADY_DELETED", alreadyEx.errorCode());

        ProfileException missingEx = assertThrows(ProfileException.class, () -> service.deleteUser(25L, 999L));
        assertEquals("NOT_FOUND", missingEx.errorCode());

        ProfileException fkEx = assertThrows(ProfileException.class, () -> service.deleteUser(25L, 43L));
        assertEquals("DELETE_RESTRICTED", fkEx.errorCode());
    }
}
