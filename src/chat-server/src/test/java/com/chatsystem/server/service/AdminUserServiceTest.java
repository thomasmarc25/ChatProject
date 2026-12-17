package com.chatsystem.server.service;

import com.chatsystem.server.dto.AdminUserListResultDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.AdminChatGroupRepository;
import com.chatsystem.server.repository.AdminChatGroupRepository.AdminChatGroupRow;
import com.chatsystem.server.repository.AdminChatGroupRepository.AdminGroupMemberRow;
import com.chatsystem.server.repository.AdminUserRepository;
import com.chatsystem.server.repository.AdminUserRepository.AdminUserRow;
import com.chatsystem.server.repository.LoginHistoryRepository;
import com.chatsystem.server.repository.LoginHistoryRepository.AdminLoginHistoryRow;
import com.chatsystem.server.repository.LoginHistoryRepository.AdminLoginHistorySummary;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.repository.UserAccountRepository.UserDeletionRecord;
import com.chatsystem.server.security.PasswordHasher;
import com.chatsystem.server.service.AdminUserService.AdminLoginHistoryResultDto;
import com.chatsystem.server.service.AdminUserService.DeletedUserResultDto;
import com.chatsystem.server.service.AdminUserService.PasswordUpdateResultDto;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
                mock(AuthService.class), mock(AccountLockService.class),
                mock(PasswordHasher.class), mock(LoginHistoryRepository.class),
                mock(AdminChatGroupRepository.class)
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
                mock(AuthService.class), mock(AccountLockService.class),
                mock(PasswordHasher.class), mock(LoginHistoryRepository.class),
                mock(AdminChatGroupRepository.class)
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
        AuthService authService = mock(AuthService.class);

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

        when(accountRepo.lockActiveGroupIds(42L)).thenReturn(List.of(7L));
        when(accountRepo.findActiveGroupIds(42L)).thenReturn(List.of(7L));
        when(accountRepo.lockUserIncludingDeleted(42L)).thenReturn(Optional.of(activeDisposable));
        when(accountRepo.softDeleteUser(42L)).thenReturn(Optional.of(softDeletedDisposable));
        when(accountRepo.lockUserIncludingDeleted(26L)).thenReturn(Optional.of(otherAdmin));
        when(accountRepo.lockUserIncludingDeleted(27L)).thenReturn(Optional.of(alreadyDeleted));
        when(accountRepo.lockUserIncludingDeleted(999L)).thenReturn(Optional.empty());
        when(accountRepo.lockUserIncludingDeleted(43L)).thenReturn(Optional.of(fkBlockedUser));
        when(accountRepo.softDeleteUser(43L)).thenThrow(new DataIntegrityViolationException("FK restrict"));

        AdminUserService service = new AdminUserService(
                repo, presence, accountRepo, profileService, authService,
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        DeletedUserResultDto result = service.deleteUser(25L, 42L);
        assertEquals(42L, result.userId());
        assertEquals("disposable01", result.username());
        assertEquals("SOFT_DELETE", result.deletionMode());
        assertEquals("2026-12-08T11:50:00+07:00", result.deletedAt());
        var lockOrder = inOrder(accountRepo);
        lockOrder.verify(accountRepo).lockActiveGroupIds(42L);
        lockOrder.verify(accountRepo).lockUserIncludingDeleted(42L);
        lockOrder.verify(accountRepo).findActiveGroupIds(42L);
        lockOrder.verify(accountRepo).findSoleAdminGroupNamesWithOtherActiveMembers(42L);
        lockOrder.verify(accountRepo).softDeleteUser(42L);
        lockOrder.verify(accountRepo).markUserLeftAllActiveGroups(42L);
        verify(authService).revokeUserSessions(42L);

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

    @Test
    void blocksDeletingUserWhoIsSoleActiveAdminOfGroupWithOtherMembers() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        UserProfileService profileService = mock(UserProfileService.class);
        AuthService authService = mock(AuthService.class);

        UserDeletionRecord soleGroupAdmin = new UserDeletionRecord(
                50L, "soleadmin01", "Trưởng Nhóm Duy Nhất", "sole01@test.vn", "USER", null
        );
        when(accountRepo.lockActiveGroupIds(50L)).thenReturn(List.of(7L, 8L));
        when(accountRepo.findActiveGroupIds(50L)).thenReturn(List.of(7L, 8L));
        when(accountRepo.lockUserIncludingDeleted(50L)).thenReturn(Optional.of(soleGroupAdmin));
        when(accountRepo.findSoleAdminGroupNamesWithOtherActiveMembers(50L))
                .thenReturn(List.of("Nhóm Java K23", "Dự án Chat"));

        AdminUserService service = new AdminUserService(
                repo, presence, accountRepo, profileService, authService,
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        ProfileException ex = assertThrows(ProfileException.class, () -> service.deleteUser(25L, 50L));
        assertEquals("DELETE_RESTRICTED", ex.errorCode());
        assertTrue(ex.getMessage().contains("Nhóm Java K23"));
        assertTrue(ex.getMessage().contains("Dự án Chat"));
        verify(accountRepo, never()).softDeleteUser(50L);
        verify(accountRepo, never()).markUserLeftAllActiveGroups(50L);
        verify(authService, never()).revokeUserSessions(50L);
    }

    @Test
    void rejectsDeletionIfUserJoinedAnUnlockedGroupWhileTakingLocks() {
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        AuthService authService = mock(AuthService.class);
        when(accountRepo.lockActiveGroupIds(42L)).thenReturn(List.of(7L));
        when(accountRepo.lockUserIncludingDeleted(42L)).thenReturn(Optional.of(new UserDeletionRecord(
                42L, "disposable01", "Tài Khoản Dùng Thử", "disp01@test.vn", "USER", null
        )));
        when(accountRepo.findActiveGroupIds(42L)).thenReturn(List.of(7L, 8L));
        AdminUserService service = new AdminUserService(
                mock(AdminUserRepository.class), mock(PresenceService.class), accountRepo,
                mock(UserProfileService.class), authService, mock(AccountLockService.class),
                mock(PasswordHasher.class), mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        ProfileException ex = assertThrows(ProfileException.class, () -> service.deleteUser(25L, 42L));
        assertEquals("DELETE_RESTRICTED", ex.errorCode());
        verify(accountRepo, never()).findSoleAdminGroupNamesWithOtherActiveMembers(42L);
        verify(accountRepo, never()).softDeleteUser(42L);
        verify(accountRepo, never()).markUserLeftAllActiveGroups(42L);
        verify(authService, never()).revokeUserSessions(42L);
    }

    @Test
    void updatesTargetUserPasswordWithHashAndValidatesConfirmationAndRole() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        UserProfileService profileService = mock(UserProfileService.class);
        AuthService authService = mock(AuthService.class);
        PasswordHasher hasher = new PasswordHasher();

        AuthUserRecord targetUser = new AuthUserRecord(
                11L, "pwtarget01", "oldhash", "Trần Đổi Mật Khẩu", "pw01@test.vn",
                null, "2002-01-01", "MALE", "USER", false, "2026-01-01T09:00:00+07:00"
        );
        AuthUserRecord adminAccount = new AuthUserRecord(
                25L, "admin", "adminhash", "Quản Trị", "admin@test.vn",
                null, "1998-01-01", "OTHER", "ADMIN", false, "2026-01-01T09:00:00+07:00"
        );

        when(accountRepo.findActiveById(11L)).thenReturn(Optional.of(targetUser));
        when(accountRepo.findActiveById(25L)).thenReturn(Optional.of(adminAccount));
        when(accountRepo.findActiveById(999L)).thenReturn(Optional.empty());
        when(accountRepo.updatePasswordHash(org.mockito.ArgumentMatchers.eq(11L), anyString())).thenReturn(true);

        AdminUserService service = new AdminUserService(
                repo, presence, accountRepo, profileService,
                authService, mock(AccountLockService.class),
                hasher, mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        ProfileException mismatchEx = assertThrows(
                ProfileException.class,
                () -> service.updateUserPassword(25L, 11L, "NewPass#2026", "OtherPass#2026")
        );
        assertEquals("VALIDATION_ERROR", mismatchEx.errorCode());
        verify(accountRepo, never()).updatePasswordHash(anyLong(), anyString());

        ProfileException shortEx = assertThrows(
                ProfileException.class,
                () -> service.updateUserPassword(25L, 11L, "short12", "short12")
        );
        assertEquals("VALIDATION_ERROR", shortEx.errorCode());

        ProfileException adminEx = assertThrows(
                ProfileException.class,
                () -> service.updateUserPassword(25L, 25L, "NewPass#2026", "NewPass#2026")
        );
        assertEquals("FORBIDDEN", adminEx.errorCode());

        ProfileException missingEx = assertThrows(
                ProfileException.class,
                () -> service.updateUserPassword(25L, 999L, "NewPass#2026", "NewPass#2026")
        );
        assertEquals("NOT_FOUND", missingEx.errorCode());
        verify(authService, never()).revokeUserSessions(anyLong());

        PasswordUpdateResultDto result = service.updateUserPassword(25L, 11L, "NewPass#2026", "NewPass#2026");
        assertEquals(11L, result.userId());
        assertEquals("pwtarget01", result.username());
        assertFalse(result.message().contains("NewPass#2026"));

        org.mockito.ArgumentCaptor<String> hashCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(accountRepo).updatePasswordHash(org.mockito.ArgumentMatchers.eq(11L), hashCaptor.capture());
        assertTrue(hashCaptor.getValue().startsWith("{pbkdf2@sha256$"));
        assertTrue(hasher.matches("NewPass#2026", hashCaptor.getValue()));
        verify(authService).revokeUserSessions(11L);
    }

    @Test
    void listsLoginHistoryForSystemAndSelectedUserWithDateValidation() {
        LoginHistoryRepository loginRepo = mock(LoginHistoryRepository.class);
        AdminLoginHistoryRow r2 = new AdminLoginHistoryRow(
                20L, 2L, "tranthibich", "Trần Thị Bích Ngọc", "USER",
                "2026-12-08T12:05:00", null, "127.0.0.1", false
        );
        AdminLoginHistoryRow r1 = new AdminLoginHistoryRow(
                10L, 1L, "nguyenvanan", "Nguyễn Văn An", "USER",
                "2026-12-08T12:00:00", "2026-12-08T12:03:00", "127.0.0.1", false
        );

        when(loginRepo.findAdminLoginHistory(null, "", null, null, false)).thenReturn(List.of(r2, r1));
        when(loginRepo.findAdminLoginHistory(1L, "", null, null, true)).thenReturn(List.of(r1));
        when(loginRepo.fetchSystemSummary()).thenReturn(new AdminLoginHistorySummary(2, 2, 1));

        AdminUserService service = new AdminUserService(
                mock(AdminUserRepository.class), mock(PresenceService.class),
                mock(UserAccountRepository.class), mock(UserProfileService.class),
                mock(AuthService.class), mock(AccountLockService.class),
                mock(PasswordHasher.class), loginRepo, mock(AdminChatGroupRepository.class)
        );

        AdminLoginHistoryResultDto systemDesc = service.listLoginHistory(null, "", null, null, "DESC");
        assertEquals(2, systemDesc.totalMatched());
        assertEquals(2, systemDesc.systemTotalLogins());
        assertEquals(1, systemDesc.systemOpenSessions());
        assertEquals("tranthibich", systemDesc.records().get(0).username());
        assertEquals("nguyenvanan", systemDesc.records().get(1).username());

        AdminLoginHistoryResultDto singleUserAsc = service.listLoginHistory(1L, "", null, null, "ASC");
        assertEquals(1, singleUserAsc.totalMatched());
        assertEquals(1L, singleUserAsc.records().get(0).userId());

        ProfileException badOrder = assertThrows(
                ProfileException.class,
                () -> service.listLoginHistory(null, "", "2026-12-10", "2026-12-01", "DESC")
        );
        assertEquals("VALIDATION_ERROR", badOrder.errorCode());

        ProfileException badFormat = assertThrows(
                ProfileException.class,
                () -> service.listLoginHistory(null, "", "08/12/2026", null, "DESC")
        );
        assertEquals("VALIDATION_ERROR", badFormat.errorCode());
    }

    @Test
    void listsAcceptedDirectFriendsWithLivePresenceAndRejectsMissingUser() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        PresenceService presence = mock(PresenceService.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);

        AuthUserRecord target = new AuthUserRecord(
                1L, "nguyenvanan", "hash", "Nguyễn Văn An", "an@test.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        when(accountRepo.findActiveById(1L)).thenReturn(Optional.of(target));
        when(accountRepo.findActiveById(999L)).thenReturn(Optional.empty());
        when(repo.findAcceptedDirectFriends(1L)).thenReturn(List.of(
                new AdminUserRepository.AdminUserFriendRow(
                        2L, "tranthibich", "Trần Thị Bích Ngọc", "bich@test.vn", false, "2026-01-20T09:00:00"
                ),
                new AdminUserRepository.AdminUserFriendRow(
                        4L, "phamminhchau", "Phạm Minh Châu", "chau@test.vn", true, "2026-02-01T10:00:00"
                )
        ));
        when(presence.isOnlineByUsername("tranthibich")).thenReturn(true);
        when(presence.isOnlineByUsername("phamminhchau")).thenReturn(false);

        AdminUserService service = new AdminUserService(
                repo, presence, accountRepo, mock(UserProfileService.class),
                mock(AuthService.class), mock(AccountLockService.class),
                mock(PasswordHasher.class), mock(LoginHistoryRepository.class),
                mock(AdminChatGroupRepository.class)
        );

        List<AdminUserService.AdminUserFriendItemDto> friends = service.listUserFriends(1L);
        assertEquals(2, friends.size());
        assertEquals("tranthibich", friends.get(0).friendUsername());
        assertTrue(friends.get(0).friendOnline());
        assertFalse(friends.get(0).friendLocked());
        assertEquals("phamminhchau", friends.get(1).friendUsername());
        assertTrue(friends.get(1).friendLocked());
        assertFalse(friends.get(1).friendOnline());

        ProfileException missing = assertThrows(ProfileException.class, () -> service.listUserFriends(999L));
        assertEquals("NOT_FOUND", missing.errorCode());
    }

    @Test
    void listsChatGroupsWithSummaryAndLoadsGroupMembersAndAdmins() {
        AdminChatGroupRepository groupRepo = mock(AdminChatGroupRepository.class);
        PresenceService presence = mock(PresenceService.class);

        AdminChatGroupRow g1 = new AdminChatGroupRow(
                1L, "Cộng đồng Java Việt Nam", 1L, "nguyenvanan", "Nguyễn Văn An",
                false, 4, 2, 1, "2026-01-20T09:00:00"
        );
        AdminChatGroupRow g2 = new AdminChatGroupRow(
                2L, "Nhóm Bảo Mật E2EE", 2L, "tranthibich", "Trần Thị Bích Ngọc",
                true, 3, 1, 0, "2026-02-05T10:00:00"
        );
        when(groupRepo.findChatGroups("", "CREATED_ASC")).thenReturn(List.of(g1, g2));
        when(groupRepo.findChatGroups("Java", "NAME_ASC")).thenReturn(List.of(g1));
        when(groupRepo.existsGroup(1L)).thenReturn(true);
        when(groupRepo.existsGroup(999L)).thenReturn(false);
        when(groupRepo.findCurrentGroupMembers(1L, false)).thenReturn(List.of(
                new AdminGroupMemberRow(1L, 1L, "nguyenvanan", "Nguyễn Văn An", "an@test.vn", "ADMIN", "USER", false, "2026-01-20T09:00:00"),
                new AdminGroupMemberRow(1L, 3L, "lehoangnam", "Lê Hoàng Nam", "nam@test.vn", "MEMBER", "USER", false, "2026-01-21T09:00:00")
        ));
        when(groupRepo.findCurrentGroupMembers(1L, true)).thenReturn(List.of(
                new AdminGroupMemberRow(1L, 1L, "nguyenvanan", "Nguyễn Văn An", "an@test.vn", "ADMIN", "USER", false, "2026-01-20T09:00:00")
        ));
        when(presence.isOnlineByUsername("nguyenvanan")).thenReturn(true);
        when(presence.isOnlineByUsername("lehoangnam")).thenReturn(false);

        AdminUserService service = new AdminUserService(
                mock(AdminUserRepository.class), presence, mock(UserAccountRepository.class),
                mock(UserProfileService.class), mock(AuthService.class),
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), groupRepo
        );

        AdminUserService.AdminChatGroupListResultDto filtered = service.listChatGroups("Java", "NAME_ASC");
        assertEquals(2, filtered.systemTotalGroups());
        assertEquals(1, filtered.systemEncryptedGroups());
        assertEquals(1, filtered.systemStandardGroups());
        assertEquals(7, filtered.systemActiveMemberships());
        assertEquals(1, filtered.totalMatched());
        assertEquals("Cộng đồng Java Việt Nam", filtered.groups().get(0).groupName());

        List<AdminUserService.AdminGroupMemberItemDto> allMembers = service.listGroupMembers(1L, false);
        assertEquals(2, allMembers.size());
        assertTrue(allMembers.get(0).online());
        assertEquals("ADMIN", allMembers.get(0).groupRole());
        assertEquals("USER", allMembers.get(0).systemRole());

        List<AdminUserService.AdminGroupMemberItemDto> adminsOnly = service.listGroupMembers(1L, true);
        assertEquals(1, adminsOnly.size());
        assertEquals("nguyenvanan", adminsOnly.get(0).username());

        ProfileException missingGroup = assertThrows(ProfileException.class, () -> service.listGroupMembers(999L, false));
        assertEquals("NOT_FOUND", missingGroup.errorCode());
    }

    @Test
    void listsNewRegistrationsRetainingSoftDeletedAccountsWithDateValidationAndVietnameseNameSort() {
        AdminUserRepository repo = mock(AdminUserRepository.class);

        when(repo.findNewRegistrations(
                java.time.LocalDate.of(2026, 2, 1),
                java.time.LocalDate.of(2026, 2, 28),
                "",
                "NAME_ASC"
        )).thenReturn(List.of(
                new AdminUserRepository.AdminNewRegistrationRow(
                        26L, "deleteduser26", "Đỗ Văn Xóa", "del26@test.vn", "MALE", "USER",
                        "2026-02-10T10:00:00", false, true
                ),
                new AdminUserRepository.AdminNewRegistrationRow(
                        15L, "binhnguyen", "Bùi Bình An", "binh@test.vn", "MALE", "USER",
                        "2026-02-05T09:00:00", false, false
                ),
                new AdminUserRepository.AdminNewRegistrationRow(
                        18L, "lockeduser18", "Trần Bị Khóa", "locked18@test.vn", "FEMALE", "USER",
                        "2026-02-15T11:00:00", true, false
                )
        ));
        when(repo.countAllUserRegistrations()).thenReturn(25);

        AdminUserService service = new AdminUserService(
                repo, mock(PresenceService.class), mock(UserAccountRepository.class),
                mock(UserProfileService.class), mock(AuthService.class),
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        AdminUserService.AdminNewRegistrationsResultDto res = service.listNewRegistrations(
                "2026-02-01", "2026-02-28", "", "NAME_ASC"
        );
        assertEquals(25, res.systemTotalRegistrations());
        assertEquals(3, res.totalMatched());
        assertEquals(1, res.matchedActiveCount());
        assertEquals(1, res.matchedSoftDeletedCount());
        // Vietnamese Collator: Bùi Bình An -> Đỗ Văn Xóa -> Trần Bị Khóa
        assertEquals("binhnguyen", res.records().get(0).username());
        assertEquals("deleteduser26", res.records().get(1).username());
        assertTrue(res.records().get(1).softDeleted());
        assertEquals("lockeduser18", res.records().get(2).username());

        ProfileException reversedDates = assertThrows(
                ProfileException.class,
                () -> service.listNewRegistrations("2026-12-31", "2026-01-01", "", "CREATED_ASC")
        );
        assertEquals("VALIDATION_ERROR", reversedDates.errorCode());

        ProfileException badDate = assertThrows(
                ProfileException.class,
                () -> service.listNewRegistrations("01/02/2026", "2026-02-28", "", "CREATED_ASC")
        );
        assertEquals("VALIDATION_ERROR", badDate.errorCode());
    }

    @Test
    void returnsAllTwelveMonthsForYearlyRegistrationChartIncludingZeroMonthsAndEmptyYear() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        when(repo.findMonthlyRegistrationsForYear(2026)).thenReturn(List.of(
                new AdminUserRepository.MonthlyCountRow(1, 5),
                new AdminUserRepository.MonthlyCountRow(2, 5),
                new AdminUserRepository.MonthlyCountRow(3, 4),
                new AdminUserRepository.MonthlyCountRow(4, 4),
                new AdminUserRepository.MonthlyCountRow(5, 4),
                new AdminUserRepository.MonthlyCountRow(6, 3),
                new AdminUserRepository.MonthlyCountRow(7, 0),
                new AdminUserRepository.MonthlyCountRow(8, 0),
                new AdminUserRepository.MonthlyCountRow(9, 0),
                new AdminUserRepository.MonthlyCountRow(10, 0),
                new AdminUserRepository.MonthlyCountRow(11, 0),
                new AdminUserRepository.MonthlyCountRow(12, 1)
        ));
        when(repo.findMonthlyRegistrationsForYear(2024)).thenReturn(List.of());

        AdminUserService service = new AdminUserService(
                repo, mock(PresenceService.class), mock(UserAccountRepository.class),
                mock(UserProfileService.class), mock(AuthService.class),
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        AdminUserService.YearlyRegistrationChartResultDto y2026 = service.getYearlyRegistrationChart(2026);
        assertEquals(2026, y2026.year());
        assertEquals(12, y2026.months().size());
        assertEquals(26, y2026.totalInYear());
        assertEquals(5, y2026.peakMonthCount());
        assertEquals(7, y2026.activeMonthsCount());
        assertEquals(5, y2026.zeroMonthsCount());
        assertEquals(5, y2026.months().get(1).count()); // Month 2
        assertEquals(0, y2026.months().get(6).count()); // Month 7
        assertEquals(1, y2026.months().get(11).count()); // Month 12

        AdminUserService.YearlyRegistrationChartResultDto y2024 = service.getYearlyRegistrationChart(2024);
        assertEquals(12, y2024.months().size());
        assertEquals(0, y2024.totalInYear());
        assertEquals(0, y2024.activeMonthsCount());
        assertEquals(12, y2024.zeroMonthsCount());

        ProfileException badYear = assertThrows(ProfileException.class, () -> service.getYearlyRegistrationChart(1800));
        assertEquals("VALIDATION_ERROR", badYear.errorCode());
    }

    @Test
    void listsFriendStatisticsWithComparisonFiltersVietnameseSortAndValidation() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        when(repo.findFriendStatistics("", "EQ", 2, "NAME_ASC")).thenReturn(List.of(
                new AdminUserRepository.AdminFriendStatRow(
                        31L, "net_b", "Đỗ Mạng B", "2026-12-08T10:00:00", false, 2, 3, "@net_a, @net_c, @net_d"
                ),
                new AdminUserRepository.AdminFriendStatRow(
                        30L, "net_a", "Bùi Mạng A", "2026-12-08T09:00:00", false, 2, 3, "@net_b, @net_c, @net_d"
                )
        ));
        when(repo.fetchFriendStatisticsSummary()).thenReturn(
                new AdminUserRepository.AdminFriendStatsSummaryRow(5, 4, 3, 3)
        );

        AdminUserService service = new AdminUserService(
                repo, mock(PresenceService.class), mock(UserAccountRepository.class),
                mock(UserProfileService.class), mock(AuthService.class),
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        AdminUserService.AdminFriendStatsResultDto res = service.listFriendStatistics("", "=", 2, "NAME_ASC");
        assertEquals(2, res.totalMatched());
        assertEquals(5, res.systemTotalUsers());
        assertEquals(4, res.systemUsersWithFriends());
        assertEquals(3, res.systemMaxDirectFriends());
        assertEquals(3, res.systemMaxFofFriends());
        assertEquals("net_a", res.records().get(0).username());
        assertEquals("net_b", res.records().get(1).username());

        ProfileException negativeVal = assertThrows(
                ProfileException.class,
                () -> service.listFriendStatistics("", "GT", -1, "CREATED_ASC")
        );
        assertEquals("VALIDATION_ERROR", negativeVal.errorCode());

        ProfileException badOp = assertThrows(
                ProfileException.class,
                () -> service.listFriendStatistics("", "NEQ", 2, "CREATED_ASC")
        );
        assertEquals("VALIDATION_ERROR", badOp.errorCode());
    }

    @Test
    void listsUserActivityMetricsWithDateComparisonValidationAndVietnameseSort() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        when(repo.findUserActivityMetrics(
                java.time.LocalDate.of(2026, 3, 1),
                java.time.LocalDate.of(2026, 3, 31),
                "",
                "DIRECT_RECIPIENTS",
                "EQ",
                2,
                "NAME_ASC"
        )).thenReturn(List.of(
                new AdminUserRepository.AdminUserActivityRow(
                        2L, "tranthibich", "Trần Thị Bích", "2026-01-12T08:00:00", false, false, 3, 2, 1
                ),
                new AdminUserRepository.AdminUserActivityRow(
                        1L, "buian", "Bùi Văn An", "2026-01-10T08:00:00", false, false, 2, 2, 0
                )
        ));
        when(repo.countActiveUsersInPeriod(
                java.time.LocalDate.of(2026, 3, 1),
                java.time.LocalDate.of(2026, 3, 31)
        )).thenReturn(7);

        AdminUserService service = new AdminUserService(
                repo, mock(PresenceService.class), mock(UserAccountRepository.class),
                mock(UserProfileService.class), mock(AuthService.class),
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        AdminUserService.AdminUserActivityResultDto res = service.listUserActivity(
                "2026-03-01", "2026-03-31", "", "Số người đã chat", "=", 2, "NAME_ASC"
        );
        assertEquals(2, res.totalMatched());
        assertEquals(7, res.totalActiveInPeriod());
        assertEquals(5, res.sumAppOpens());
        assertEquals(4, res.sumDirectRecipients());
        assertEquals(1, res.sumGroupsMessaged());
        assertEquals("buian", res.records().get(0).username());
        assertEquals("tranthibich", res.records().get(1).username());

        ProfileException reversed = assertThrows(
                ProfileException.class,
                () -> service.listUserActivity("2026-03-31", "2026-03-01", "", "APP_OPENS", "ALL", null, "CREATED_ASC")
        );
        assertEquals("VALIDATION_ERROR", reversed.errorCode());

        ProfileException negativeVal = assertThrows(
                ProfileException.class,
                () -> service.listUserActivity("2026-03-01", "2026-03-31", "", "APP_OPENS", "GT", -1, "CREATED_ASC")
        );
        assertEquals("VALIDATION_ERROR", negativeVal.errorCode());

        ProfileException invalidMetric = assertThrows(
                ProfileException.class,
                () -> service.listUserActivity("2026-03-01", "2026-03-31", "", "TOTAL_ACTIVITY", "GT", 1, "CREATED_ASC")
        );
        assertEquals("VALIDATION_ERROR", invalidMetric.errorCode());
    }

    @Test
    void returnsAllTwelveMonthsForYearlyActivityChartIncludingZeroMonthsAndEmptyYear() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        when(repo.findMonthlyDistinctAppOpeningUsersForYear(2026)).thenReturn(List.of(
                new AdminUserRepository.MonthlyCountRow(1, 2),
                new AdminUserRepository.MonthlyCountRow(2, 3),
                new AdminUserRepository.MonthlyCountRow(3, 5),
                new AdminUserRepository.MonthlyCountRow(4, 2),
                new AdminUserRepository.MonthlyCountRow(5, 2),
                new AdminUserRepository.MonthlyCountRow(6, 1),
                new AdminUserRepository.MonthlyCountRow(7, 1),
                new AdminUserRepository.MonthlyCountRow(8, 0),
                new AdminUserRepository.MonthlyCountRow(9, 1),
                new AdminUserRepository.MonthlyCountRow(10, 1),
                new AdminUserRepository.MonthlyCountRow(11, 2),
                new AdminUserRepository.MonthlyCountRow(12, 1)
        ));
        when(repo.findMonthlyDistinctAppOpeningUsersForYear(2024)).thenReturn(List.of());

        AdminUserService service = new AdminUserService(
                repo, mock(PresenceService.class), mock(UserAccountRepository.class),
                mock(UserProfileService.class), mock(AuthService.class),
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        AdminUserService.YearlyActivityChartResultDto y2026 = service.getYearlyActivityChart(2026);
        assertEquals(2026, y2026.year());
        assertEquals(12, y2026.months().size());
        assertEquals(21, y2026.sumUserMonths());
        assertEquals(5, y2026.peakMonthCount());
        assertEquals(11, y2026.activeMonthsCount());
        assertEquals(1, y2026.zeroMonthsCount());
        assertEquals(5, y2026.months().get(2).count()); // Month 3
        assertEquals(0, y2026.months().get(7).count()); // Month 8

        AdminUserService.YearlyActivityChartResultDto y2024 = service.getYearlyActivityChart(2024);
        assertEquals(12, y2024.months().size());
        assertEquals(0, y2024.sumUserMonths());
        assertEquals(0, y2024.activeMonthsCount());
        assertEquals(12, y2024.zeroMonthsCount());

        ProfileException badYear = assertThrows(ProfileException.class, () -> service.getYearlyActivityChart(1800));
        assertEquals("VALIDATION_ERROR", badYear.errorCode());
    }

    @Test
    void resetsTargetUserPasswordViaEmailAndRevokesSessionsOrPropagatesMailFailure() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        AuthSessionManager sessionManager = mock(AuthSessionManager.class);
        ForgotPasswordService forgotService = mock(ForgotPasswordService.class);

        AuthUserRecord targetUser = new AuthUserRecord(
                15L, "resetuser01", "oldhash", "Nguyễn Khôi Phục", "reset01@test.vn",
                null, "2002-01-01", "MALE", "USER", false, "2026-01-01T09:00:00+07:00"
        );
        AuthUserRecord failMailUser = new AuthUserRecord(
                16L, "mailfail01", "oldhash", "Trần Lỗi Mail", "fail01@test.vn",
                null, "2002-01-01", "FEMALE", "USER", false, "2026-01-01T09:00:00+07:00"
        );
        AuthUserRecord adminAccount = new AuthUserRecord(
                25L, "admin", "adminhash", "Quản Trị", "admin@test.vn",
                null, "1998-01-01", "OTHER", "ADMIN", false, "2026-01-01T09:00:00+07:00"
        );

        when(accountRepo.findActiveById(15L)).thenReturn(Optional.of(targetUser));
        when(accountRepo.findActiveById(16L)).thenReturn(Optional.of(failMailUser));
        when(accountRepo.findActiveById(25L)).thenReturn(Optional.of(adminAccount));
        when(accountRepo.findActiveById(999L)).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new ForgotPasswordService.ForgotPasswordException(
                "MAIL_DELIVERY_FAILED", "SMTP unreachable"
        )).when(forgotService).resetPasswordForAdminTarget(failMailUser);

        AdminUserService service = new AdminUserService(
                repo, mock(PresenceService.class), accountRepo, mock(UserProfileService.class),
                sessionManager, mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class),
                forgotService
        );

        AdminUserService.PasswordResetResultDto ok = service.resetUserPasswordAndSendEmail(25L, 15L);
        assertEquals(15L, ok.userId());
        assertEquals("resetuser01", ok.username());
        assertEquals("reset01@test.vn", ok.email());
        assertTrue(ok.message().contains("reset01@test.vn"));
        verify(forgotService).resetPasswordForAdminTarget(targetUser);
        verify(sessionManager).invalidateAllForUser(15L);

        ProfileException mailEx = assertThrows(
                ProfileException.class,
                () -> service.resetUserPasswordAndSendEmail(25L, 16L)
        );
        assertEquals("MAIL_DELIVERY_FAILED", mailEx.errorCode());
        verify(sessionManager, never()).invalidateAllForUser(16L);

        ProfileException adminEx = assertThrows(
                ProfileException.class,
                () -> service.resetUserPasswordAndSendEmail(25L, 25L)
        );
        assertEquals("FORBIDDEN", adminEx.errorCode());

        ProfileException missingEx = assertThrows(
                ProfileException.class,
                () -> service.resetUserPasswordAndSendEmail(25L, 999L)
        );
        assertEquals("NOT_FOUND", missingEx.errorCode());
    }

    @Test
    void listsNewRegistrationsSupportsEmailFilterAndEmailSorting() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        AdminUserRepository.AdminNewRegistrationRow rowA = new AdminUserRepository.AdminNewRegistrationRow(
                1L, "usera", "Nguyễn A", "alpha@chatsystem.vn", "MALE", "USER", "2026-02-01T10:00:00", false, false
        );
        AdminUserRepository.AdminNewRegistrationRow rowZ = new AdminUserRepository.AdminNewRegistrationRow(
                2L, "userz", "Nguyễn Z", "zeta@chatsystem.vn", "FEMALE", "USER", "2026-02-02T10:00:00", false, false
        );
        when(repo.findNewRegistrations(null, null, "alpha@chatsystem.vn", "EMAIL_ASC")).thenReturn(List.of(rowA));
        when(repo.findNewRegistrations(null, null, "", "EMAIL_DESC")).thenReturn(List.of(rowZ, rowA));
        when(repo.countAllUserRegistrations()).thenReturn(2);

        AdminUserService service = new AdminUserService(
                repo, mock(PresenceService.class), mock(UserAccountRepository.class),
                mock(UserProfileService.class), mock(AuthSessionManager.class),
                mock(AccountLockService.class), mock(PasswordHasher.class),
                mock(LoginHistoryRepository.class), mock(AdminChatGroupRepository.class)
        );

        AdminUserService.AdminNewRegistrationsResultDto filtered =
                service.listNewRegistrations(null, null, "alpha@chatsystem.vn", "EMAIL_ASC");
        assertEquals(1, filtered.totalMatched());
        assertEquals("alpha@chatsystem.vn", filtered.records().get(0).email());

        AdminUserService.AdminNewRegistrationsResultDto sortedDesc =
                service.listNewRegistrations(null, null, "", "EMAIL_DESC");
        assertEquals(2, sortedDesc.totalMatched());
        assertEquals("zeta@chatsystem.vn", sortedDesc.records().get(0).email());
        assertEquals("alpha@chatsystem.vn", sortedDesc.records().get(1).email());
    }
}
