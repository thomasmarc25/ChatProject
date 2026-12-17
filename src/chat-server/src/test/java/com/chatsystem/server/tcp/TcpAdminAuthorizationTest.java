package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.AdminUserListResultDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.service.AccountRegistrationService;
import com.chatsystem.server.service.AccountRegistrationService.RegistrationException;
import com.chatsystem.server.service.AdminUserService;
import com.chatsystem.server.service.AuthService;
import com.chatsystem.server.service.AuthService.AuthException;
import com.chatsystem.server.service.DirectMessageService;
import com.chatsystem.server.service.ForgotPasswordService;
import com.chatsystem.server.service.PresenceService;
import com.chatsystem.server.service.UserProfileService;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TcpAdminAuthorizationTest {

    @Test
    void blocksOrdinaryUserAndUnauthenticatedCallerOnAdminOperations() {
        DirectMessageService dmService = mock(DirectMessageService.class);
        AccountRegistrationService regService = mock(AccountRegistrationService.class);
        AuthService authService = mock(AuthService.class);

        when(authService.requireAdminUser(null))
                .thenThrow(new AuthException("UNAUTHENTICATED", "Phiên đăng nhập chưa được xác thực."));
        when(authService.requireAdminUser("user-token"))
                .thenThrow(new AuthException("FORBIDDEN", "Bạn không có quyền quản trị viên để thực hiện thao tác này."));
        when(authService.requireAdminUser("admin-token"))
                .thenReturn(new RegisteredUserDto(
                        25L, "admin", "Quản Trị Hệ Thống", "admin@chatsystem.vn",
                        null, "1998-01-01", "OTHER", "ADMIN", "2025-12-31T23:00:00+07:00"
                ));

        AdminUserService adminUserService = mock(AdminUserService.class);
        when(adminUserService.listUsers("", "ALL", "ALL", "CREATED_ASC", 1, 10))
                .thenReturn(new AdminUserListResultDto(java.util.List.of(), 0, 0, 0, 0, 0, 1, 10, 1));
        when(adminUserService.updateUser(7L, "Tên Đã Sửa", "edited@test.vn", "Q1", "10/05/2001", "Nam"))
                .thenReturn(new RegisteredUserDto(
                        7L, "dangquanghuy", "Tên Đã Sửa", "edited@test.vn",
                        "Q1", "2001-05-10", "MALE", "USER", "2026-02-01T09:00:00+07:00"
                ));
        when(adminUserService.updateUser(7L, "Trùng Email", "dup@test.vn", null, null, null))
                .thenThrow(new ProfileException("DUPLICATE_EMAIL", "Địa chỉ email 'dup@test.vn' đã được sử dụng bởi tài khoản khác."));
        when(adminUserService.deleteUser(25L, 42L))
                .thenReturn(new AdminUserService.DeletedUserResultDto(
                        42L, "disposable01", "Dùng Thử", "disp@test.vn", "SOFT_DELETE",
                        "2026-12-08T11:50:00+07:00", "Đã xóa mềm tài khoản @disposable01 (ID #42)."
                ));
        when(adminUserService.deleteUser(25L, 25L))
                .thenThrow(new ProfileException("DELETE_RESTRICTED", "Không thể xóa chính tài khoản quản trị viên đang đăng nhập."));
        when(adminUserService.setUserLocked(25L, 10L, true))
                .thenReturn(new com.chatsystem.server.service.AccountLockService.AccountLockResultDto(
                        10L, "locktest01", "Nguyễn Khóa Thử", "lock01@test.vn", true, "LOCKED",
                        "2026-12-08T12:00:00+07:00", "Đã khóa tài khoản @locktest01 (ID #10)."
                ));
        when(adminUserService.setUserLocked(25L, 10L, false))
                .thenReturn(new com.chatsystem.server.service.AccountLockService.AccountLockResultDto(
                        10L, "locktest01", "Nguyễn Khóa Thử", "lock01@test.vn", false, "ACTIVE",
                        "2026-12-08T12:01:00+07:00", "Đã mở khóa tài khoản @locktest01 (ID #10)."
                ));
        when(adminUserService.updateUserPassword(25L, 11L, "NewPass#2026", "NewPass#2026"))
                .thenReturn(new AdminUserService.PasswordUpdateResultDto(
                        11L, "pwtarget01", "Trần Đổi Mật Khẩu", "Đã cập nhật mật khẩu mới cho tài khoản @pwtarget01 (ID #11)."
                ));
        when(adminUserService.updateUserPassword(25L, 11L, "NewPass#2026", "Mismatch#999"))
                .thenThrow(new ProfileException("VALIDATION_ERROR", "Mật khẩu xác nhận không khớp với mật khẩu mới."));
        when(adminUserService.resetUserPasswordAndSendEmail(25L, 11L))
                .thenReturn(new AdminUserService.PasswordResetResultDto(
                        11L, "pwtarget01", "Trần Đổi Mật Khẩu", "pw01@test.vn",
                        "Đã khởi tạo mật khẩu ngẫu nhiên mới và gửi tới email pw01@test.vn cho tài khoản @pwtarget01 (ID #11)."
                ));
        when(adminUserService.listLoginHistory(null, "", null, null, "DESC"))
                .thenReturn(new AdminUserService.AdminLoginHistoryResultDto(java.util.List.of(), 0, 5, 3, 1));
        when(adminUserService.listLoginHistory(7L, "", null, null, "ASC"))
                .thenReturn(new AdminUserService.AdminLoginHistoryResultDto(java.util.List.of(), 0, 5, 3, 1));
        when(adminUserService.listUserFriends(1L))
                .thenReturn(java.util.List.of(new AdminUserService.AdminUserFriendItemDto(
                        2L, "tranthibich", "Trần Thị Bích Ngọc", "bich@test.vn", false, true, "2026-01-20T09:00:00"
                )));
        when(adminUserService.listChatGroups("Java", "NAME_ASC"))
                .thenReturn(new AdminUserService.AdminChatGroupListResultDto(java.util.List.of(), 0, 4, 2, 2, 12));
        when(adminUserService.listGroupMembers(1L, true))
                .thenReturn(java.util.List.of(new AdminUserService.AdminGroupMemberItemDto(
                        1L, 1L, "nguyenvanan", "Nguyễn Văn An", "an@test.vn", "ADMIN", "USER", false, true, "2026-01-20T09:00:00"
                )));
        when(adminUserService.listNewRegistrations("2026-02-01", "2026-02-28", "an", "CREATED_DESC"))
                .thenReturn(new AdminUserService.AdminNewRegistrationsResultDto(java.util.List.of(), 0, 25, 0, 0));
        when(adminUserService.getYearlyRegistrationChart(2026))
                .thenReturn(new AdminUserService.YearlyRegistrationChartResultDto(
                        2026,
                        java.util.stream.IntStream.rangeClosed(1, 12)
                                .mapToObj(m -> new AdminUserService.MonthlyRegistrationPointDto(m, m == 2 ? 5 : 0))
                                .toList(),
                        5, 5, 1, 11
                ));
        when(adminUserService.listFriendStatistics("", "GT", 2, "NAME_ASC"))
                .thenReturn(new AdminUserService.AdminFriendStatsResultDto(java.util.List.of(), 0, 24, 18, 5, 10));
        when(adminUserService.listUserActivity("2026-03-01", "2026-03-31", "", "DIRECT_RECIPIENTS", "EQ", 2, "CREATED_ASC"))
                .thenReturn(new AdminUserService.AdminUserActivityResultDto(java.util.List.of(), 0, 7, 0, 0, 0));
        when(adminUserService.getYearlyActivityChart(2026))
                .thenReturn(new AdminUserService.YearlyActivityChartResultDto(
                        2026,
                        java.util.stream.IntStream.rangeClosed(1, 12)
                                .mapToObj(m -> new AdminUserService.MonthlyActivityPointDto(m, m == 3 ? 5 : 0))
                                .toList(),
                        5, 5, 1, 11
                ));
        when(regService.register("newuser01", "Người Mới", "new01@test.vn", "Pass#1234", "Pass#1234", "Q1", "2002-05-10", "Nam"))
                .thenReturn(new RegisteredUserDto(
                        30L, "newuser01", "Người Mới", "new01@test.vn",
                        "Q1", "2002-05-10", "MALE", "USER", "2026-12-06T23:30:00+07:00"
                ));
        when(regService.register("dupuser", "Trùng Tên", "dup@test.vn", "Pass#1234", "Pass#1234", null, null, null))
                .thenThrow(new RegistrationException("DUPLICATE_USERNAME", "Tên đăng nhập 'dupuser' đã tồn tại."));

        TcpSocketServer server = new TcpSocketServer(
                dmService, regService, authService, mock(PresenceService.class), mock(UserProfileService.class),
                mock(ForgotPasswordService.class), adminUserService, new ObjectMapper(), "127.0.0.1", 0, false, 25_000
        );

        Map<String, Object> unauth = server.processJsonLine("{\"type\":\"ADMIN_VERIFY_ACCESS\"}");
        assertFalse((Boolean) unauth.get("ok"));
        assertEquals("UNAUTHENTICATED", unauth.get("errorCode"));

        Map<String, Object> userDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_VERIFY_ACCESS\",\"sessionToken\":\"user-token\"}");
        assertFalse((Boolean) userDenied.get("ok"));
        assertEquals("FORBIDDEN", userDenied.get("errorCode"));
        assertEquals("ADMIN_ACCESS_RESULT", userDenied.get("type"));

        Map<String, Object> userListDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_USERS\",\"sessionToken\":\"user-token\"}");
        assertFalse((Boolean) userListDenied.get("ok"));
        assertEquals("FORBIDDEN", userListDenied.get("errorCode"));
        assertEquals("ADMIN_LIST_USERS_RESULT", userListDenied.get("type"));

        Map<String, Object> futureAdminOpDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LOCK_USER\",\"sessionToken\":\"user-token\",\"userId\":2}");
        assertFalse((Boolean) futureAdminOpDenied.get("ok"));
        assertEquals("FORBIDDEN", futureAdminOpDenied.get("errorCode"));

        Map<String, Object> adminAllowed = server.processJsonLine(
                "{\"type\":\"ADMIN_VERIFY_ACCESS\",\"sessionToken\":\"admin-token\"}");
        assertTrue((Boolean) adminAllowed.get("ok"));
        assertEquals("ADMIN_ACCESS_RESULT", adminAllowed.get("type"));

        Map<String, Object> adminListAllowed = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_USERS\",\"sessionToken\":\"admin-token\",\"page\":1,\"pageSize\":10}");
        assertTrue((Boolean) adminListAllowed.get("ok"));
        assertEquals("ADMIN_LIST_USERS_RESULT", adminListAllowed.get("type"));

        Map<String, Object> userCreateDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_CREATE_USER\",\"sessionToken\":\"user-token\",\"username\":\"newuser01\",\"fullName\":\"Người Mới\",\"email\":\"new01@test.vn\",\"password\":\"Pass#1234\"}");
        assertFalse((Boolean) userCreateDenied.get("ok"));
        assertEquals("FORBIDDEN", userCreateDenied.get("errorCode"));
        assertEquals("ADMIN_CREATE_USER_RESULT", userCreateDenied.get("type"));

        Map<String, Object> adminCreateOk = server.processJsonLine(
                "{\"type\":\"ADMIN_CREATE_USER\",\"sessionToken\":\"admin-token\",\"username\":\"newuser01\",\"fullName\":\"Người Mới\",\"email\":\"new01@test.vn\",\"password\":\"Pass#1234\",\"confirmPassword\":\"Pass#1234\",\"address\":\"Q1\",\"dateOfBirth\":\"2002-05-10\",\"gender\":\"Nam\"}");
        assertTrue((Boolean) adminCreateOk.get("ok"));
        assertEquals("ADMIN_CREATE_USER_RESULT", adminCreateOk.get("type"));

        Map<String, Object> adminCreateDup = server.processJsonLine(
                "{\"type\":\"ADMIN_CREATE_USER\",\"sessionToken\":\"admin-token\",\"username\":\"dupuser\",\"fullName\":\"Trùng Tên\",\"email\":\"dup@test.vn\",\"password\":\"Pass#1234\",\"confirmPassword\":\"Pass#1234\"}");
        assertFalse((Boolean) adminCreateDup.get("ok"));
        assertEquals("DUPLICATE_USERNAME", adminCreateDup.get("errorCode"));
        assertEquals("ADMIN_CREATE_USER_RESULT", adminCreateDup.get("type"));

        Map<String, Object> userUpdateDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_UPDATE_USER\",\"sessionToken\":\"user-token\",\"userId\":7,\"fullName\":\"Hack\",\"email\":\"h@test.vn\"}");
        assertFalse((Boolean) userUpdateDenied.get("ok"));
        assertEquals("FORBIDDEN", userUpdateDenied.get("errorCode"));
        assertEquals("ADMIN_UPDATE_USER_RESULT", userUpdateDenied.get("type"));

        Map<String, Object> adminUpdateTamper = server.processJsonLine(
                "{\"type\":\"ADMIN_UPDATE_USER\",\"sessionToken\":\"admin-token\",\"userId\":7,\"fullName\":\"X\",\"email\":\"x@test.vn\",\"role\":\"ADMIN\"}");
        assertFalse((Boolean) adminUpdateTamper.get("ok"));
        assertEquals("FORBIDDEN", adminUpdateTamper.get("errorCode"));

        Map<String, Object> adminUpdateOk = server.processJsonLine(
                "{\"type\":\"ADMIN_UPDATE_USER\",\"sessionToken\":\"admin-token\",\"userId\":7,\"fullName\":\"Tên Đã Sửa\",\"email\":\"edited@test.vn\",\"address\":\"Q1\",\"dateOfBirth\":\"10/05/2001\",\"gender\":\"Nam\"}");
        assertTrue((Boolean) adminUpdateOk.get("ok"));
        assertEquals("ADMIN_UPDATE_USER_RESULT", adminUpdateOk.get("type"));

        Map<String, Object> adminUpdateDupEmail = server.processJsonLine(
                "{\"type\":\"ADMIN_UPDATE_USER\",\"sessionToken\":\"admin-token\",\"userId\":7,\"fullName\":\"Trùng Email\",\"email\":\"dup@test.vn\"}");
        assertFalse((Boolean) adminUpdateDupEmail.get("ok"));
        assertEquals("DUPLICATE_EMAIL", adminUpdateDupEmail.get("errorCode"));

        Map<String, Object> userDeleteDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_DELETE_USER\",\"sessionToken\":\"user-token\",\"userId\":42}");
        assertFalse((Boolean) userDeleteDenied.get("ok"));
        assertEquals("FORBIDDEN", userDeleteDenied.get("errorCode"));
        assertEquals("ADMIN_DELETE_USER_RESULT", userDeleteDenied.get("type"));

        Map<String, Object> adminDeleteOk = server.processJsonLine(
                "{\"type\":\"ADMIN_DELETE_USER\",\"sessionToken\":\"admin-token\",\"userId\":42}");
        assertTrue((Boolean) adminDeleteOk.get("ok"));
        assertEquals("ADMIN_DELETE_USER_RESULT", adminDeleteOk.get("type"));
        assertEquals("SOFT_DELETE", adminDeleteOk.get("deletionMode"));

        Map<String, Object> adminDeleteRestricted = server.processJsonLine(
                "{\"type\":\"ADMIN_DELETE_USER\",\"sessionToken\":\"admin-token\",\"userId\":25}");
        assertFalse((Boolean) adminDeleteRestricted.get("ok"));
        assertEquals("DELETE_RESTRICTED", adminDeleteRestricted.get("errorCode"));
        assertEquals("ADMIN_DELETE_USER_RESULT", adminDeleteRestricted.get("type"));

        Map<String, Object> userSetLockDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_SET_USER_LOCK\",\"sessionToken\":\"user-token\",\"userId\":10,\"locked\":true}");
        assertFalse((Boolean) userSetLockDenied.get("ok"));
        assertEquals("FORBIDDEN", userSetLockDenied.get("errorCode"));
        assertEquals("ADMIN_SET_USER_LOCK_RESULT", userSetLockDenied.get("type"));

        Map<String, Object> adminLockOk = server.processJsonLine(
                "{\"type\":\"ADMIN_SET_USER_LOCK\",\"sessionToken\":\"admin-token\",\"userId\":10,\"locked\":true}");
        assertTrue((Boolean) adminLockOk.get("ok"));
        assertEquals("ADMIN_SET_USER_LOCK_RESULT", adminLockOk.get("type"));
        assertEquals(Boolean.TRUE, adminLockOk.get("locked"));
        assertEquals("LOCKED", adminLockOk.get("accountStatus"));

        Map<String, Object> adminUnlockOk = server.processJsonLine(
                "{\"type\":\"ADMIN_SET_USER_LOCK\",\"sessionToken\":\"admin-token\",\"userId\":10,\"locked\":false}");
        assertTrue((Boolean) adminUnlockOk.get("ok"));
        assertEquals("ADMIN_SET_USER_LOCK_RESULT", adminUnlockOk.get("type"));
        assertEquals(Boolean.FALSE, adminUnlockOk.get("locked"));
        assertEquals("ACTIVE", adminUnlockOk.get("accountStatus"));

        Map<String, Object> userUpdatePwDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_UPDATE_PASSWORD\",\"sessionToken\":\"user-token\",\"userId\":11,\"newPassword\":\"NewPass#2026\",\"confirmNewPassword\":\"NewPass#2026\"}");
        assertFalse((Boolean) userUpdatePwDenied.get("ok"));
        assertEquals("FORBIDDEN", userUpdatePwDenied.get("errorCode"));
        assertEquals("ADMIN_UPDATE_PASSWORD_RESULT", userUpdatePwDenied.get("type"));

        Map<String, Object> adminUpdatePwOk = server.processJsonLine(
                "{\"type\":\"ADMIN_UPDATE_PASSWORD\",\"sessionToken\":\"admin-token\",\"userId\":11,\"newPassword\":\"NewPass#2026\",\"confirmNewPassword\":\"NewPass#2026\"}");
        assertTrue((Boolean) adminUpdatePwOk.get("ok"));
        assertEquals("ADMIN_UPDATE_PASSWORD_RESULT", adminUpdatePwOk.get("type"));
        assertEquals(11L, adminUpdatePwOk.get("userId"));

        Map<String, Object> adminUpdatePwMismatch = server.processJsonLine(
                "{\"type\":\"ADMIN_UPDATE_PASSWORD\",\"sessionToken\":\"admin-token\",\"userId\":11,\"newPassword\":\"NewPass#2026\",\"confirmNewPassword\":\"Mismatch#999\"}");
        assertFalse((Boolean) adminUpdatePwMismatch.get("ok"));
        assertEquals("VALIDATION_ERROR", adminUpdatePwMismatch.get("errorCode"));
        assertEquals("ADMIN_UPDATE_PASSWORD_RESULT", adminUpdatePwMismatch.get("type"));

        Map<String, Object> userLoginHistoryDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_LOGIN_HISTORY\",\"sessionToken\":\"user-token\"}");
        assertFalse((Boolean) userLoginHistoryDenied.get("ok"));
        assertEquals("FORBIDDEN", userLoginHistoryDenied.get("errorCode"));
        assertEquals("ADMIN_LIST_LOGIN_HISTORY_RESULT", userLoginHistoryDenied.get("type"));

        Map<String, Object> adminSystemHistoryOk = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_LOGIN_HISTORY\",\"sessionToken\":\"admin-token\",\"sortOrder\":\"DESC\"}");
        assertTrue((Boolean) adminSystemHistoryOk.get("ok"));
        assertEquals("ADMIN_LIST_LOGIN_HISTORY_RESULT", adminSystemHistoryOk.get("type"));
        assertEquals(5, adminSystemHistoryOk.get("systemTotalLogins"));

        Map<String, Object> adminUserHistoryOk = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_LOGIN_HISTORY\",\"sessionToken\":\"admin-token\",\"userId\":7,\"sortOrder\":\"ASC\"}");
        assertTrue((Boolean) adminUserHistoryOk.get("ok"));
        assertEquals("ADMIN_LIST_LOGIN_HISTORY_RESULT", adminUserHistoryOk.get("type"));

        Map<String, Object> userFriendsDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_USER_FRIENDS\",\"sessionToken\":\"user-token\",\"userId\":1}");
        assertFalse((Boolean) userFriendsDenied.get("ok"));
        assertEquals("FORBIDDEN", userFriendsDenied.get("errorCode"));
        assertEquals("ADMIN_LIST_USER_FRIENDS_RESULT", userFriendsDenied.get("type"));

        Map<String, Object> adminFriendsOk = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_USER_FRIENDS\",\"sessionToken\":\"admin-token\",\"userId\":1}");
        assertTrue((Boolean) adminFriendsOk.get("ok"));
        assertEquals("ADMIN_LIST_USER_FRIENDS_RESULT", adminFriendsOk.get("type"));
        assertEquals(1, adminFriendsOk.get("totalFriends"));

        Map<String, Object> userGroupsDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_CHAT_GROUPS\",\"sessionToken\":\"user-token\"}");
        assertFalse((Boolean) userGroupsDenied.get("ok"));
        assertEquals("FORBIDDEN", userGroupsDenied.get("errorCode"));
        assertEquals("ADMIN_LIST_CHAT_GROUPS_RESULT", userGroupsDenied.get("type"));

        Map<String, Object> userGroupMembersDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_GROUP_MEMBERS\",\"sessionToken\":\"user-token\",\"groupId\":1,\"adminsOnly\":false}");
        assertFalse((Boolean) userGroupMembersDenied.get("ok"));
        assertEquals("FORBIDDEN", userGroupMembersDenied.get("errorCode"));
        assertEquals("ADMIN_LIST_GROUP_MEMBERS_RESULT", userGroupMembersDenied.get("type"));

        Map<String, Object> adminGroupsOk = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_CHAT_GROUPS\",\"sessionToken\":\"admin-token\",\"search\":\"Java\",\"sortBy\":\"NAME_ASC\"}");
        assertTrue((Boolean) adminGroupsOk.get("ok"));
        assertEquals("ADMIN_LIST_CHAT_GROUPS_RESULT", adminGroupsOk.get("type"));
        assertEquals(4, adminGroupsOk.get("systemTotalGroups"));

        Map<String, Object> adminGroupMembersOk = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_GROUP_MEMBERS\",\"sessionToken\":\"admin-token\",\"groupId\":1,\"adminsOnly\":true}");
        assertTrue((Boolean) adminGroupMembersOk.get("ok"));
        assertEquals("ADMIN_LIST_GROUP_MEMBERS_RESULT", adminGroupMembersOk.get("type"));
        assertEquals(1, adminGroupMembersOk.get("totalMembers"));

        Map<String, Object> userNewRegsDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_NEW_REGISTRATIONS\",\"sessionToken\":\"user-token\",\"fromDate\":\"2026-02-01\",\"toDate\":\"2026-02-28\"}");
        assertFalse((Boolean) userNewRegsDenied.get("ok"));
        assertEquals("FORBIDDEN", userNewRegsDenied.get("errorCode"));
        assertEquals("ADMIN_LIST_NEW_REGISTRATIONS_RESULT", userNewRegsDenied.get("type"));

        Map<String, Object> adminNewRegsOk = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_NEW_REGISTRATIONS\",\"sessionToken\":\"admin-token\",\"fromDate\":\"2026-02-01\",\"toDate\":\"2026-02-28\",\"nameFilter\":\"an\",\"sortBy\":\"CREATED_DESC\"}");
        assertTrue((Boolean) adminNewRegsOk.get("ok"));
        assertEquals("ADMIN_LIST_NEW_REGISTRATIONS_RESULT", adminNewRegsOk.get("type"));
        assertEquals(25, adminNewRegsOk.get("systemTotalRegistrations"));

        Map<String, Object> userRegChartDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_GET_YEARLY_REGISTRATION_CHART\",\"sessionToken\":\"user-token\",\"year\":2026}");
        assertFalse((Boolean) userRegChartDenied.get("ok"));
        assertEquals("FORBIDDEN", userRegChartDenied.get("errorCode"));
        assertEquals("ADMIN_GET_YEARLY_REGISTRATION_CHART_RESULT", userRegChartDenied.get("type"));

        Map<String, Object> adminRegChartOk = server.processJsonLine(
                "{\"type\":\"ADMIN_GET_YEARLY_REGISTRATION_CHART\",\"sessionToken\":\"admin-token\",\"year\":2026}");
        assertTrue((Boolean) adminRegChartOk.get("ok"));
        assertEquals("ADMIN_GET_YEARLY_REGISTRATION_CHART_RESULT", adminRegChartOk.get("type"));
        assertEquals(2026, adminRegChartOk.get("year"));
        assertEquals(5, adminRegChartOk.get("totalInYear"));

        Map<String, Object> userFriendStatsDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_FRIEND_STATISTICS\",\"sessionToken\":\"user-token\"}");
        assertFalse((Boolean) userFriendStatsDenied.get("ok"));
        assertEquals("FORBIDDEN", userFriendStatsDenied.get("errorCode"));
        assertEquals("ADMIN_LIST_FRIEND_STATISTICS_RESULT", userFriendStatsDenied.get("type"));

        Map<String, Object> adminFriendStatsOk = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_FRIEND_STATISTICS\",\"sessionToken\":\"admin-token\",\"comparisonOp\":\"GT\",\"comparisonVal\":2,\"sortBy\":\"NAME_ASC\"}");
        assertTrue((Boolean) adminFriendStatsOk.get("ok"));
        assertEquals("ADMIN_LIST_FRIEND_STATISTICS_RESULT", adminFriendStatsOk.get("type"));
        assertEquals(24, adminFriendStatsOk.get("systemTotalUsers"));

        Map<String, Object> userActivityDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_USER_ACTIVITY\",\"sessionToken\":\"user-token\",\"fromDate\":\"2026-03-01\",\"toDate\":\"2026-03-31\"}");
        assertFalse((Boolean) userActivityDenied.get("ok"));
        assertEquals("FORBIDDEN", userActivityDenied.get("errorCode"));
        assertEquals("ADMIN_LIST_USER_ACTIVITY_RESULT", userActivityDenied.get("type"));

        Map<String, Object> adminActivityOk = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_USER_ACTIVITY\",\"sessionToken\":\"admin-token\",\"fromDate\":\"2026-03-01\",\"toDate\":\"2026-03-31\",\"filterMetric\":\"DIRECT_RECIPIENTS\",\"comparisonOp\":\"EQ\",\"comparisonVal\":2,\"sortBy\":\"CREATED_ASC\"}");
        assertTrue((Boolean) adminActivityOk.get("ok"));
        assertEquals("ADMIN_LIST_USER_ACTIVITY_RESULT", adminActivityOk.get("type"));
        assertEquals(7, adminActivityOk.get("totalActiveInPeriod"));

        Map<String, Object> userActChartDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_GET_YEARLY_ACTIVITY_CHART\",\"sessionToken\":\"user-token\",\"year\":2026}");
        assertFalse((Boolean) userActChartDenied.get("ok"));
        assertEquals("FORBIDDEN", userActChartDenied.get("errorCode"));
        assertEquals("ADMIN_GET_YEARLY_ACTIVITY_CHART_RESULT", userActChartDenied.get("type"));

        Map<String, Object> adminActChartOk = server.processJsonLine(
                "{\"type\":\"ADMIN_GET_YEARLY_ACTIVITY_CHART\",\"sessionToken\":\"admin-token\",\"year\":2026}");
        assertTrue((Boolean) adminActChartOk.get("ok"));
        assertEquals("ADMIN_GET_YEARLY_ACTIVITY_CHART_RESULT", adminActChartOk.get("type"));
        assertEquals(2026, adminActChartOk.get("year"));
        assertEquals(5, adminActChartOk.get("peakMonthCount"));

        Map<String, Object> userResetPwDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_RESET_PASSWORD\",\"sessionToken\":\"user-token\",\"userId\":11}");
        assertFalse((Boolean) userResetPwDenied.get("ok"));
        assertEquals("FORBIDDEN", userResetPwDenied.get("errorCode"));
        assertEquals("ADMIN_RESET_PASSWORD_RESULT", userResetPwDenied.get("type"));

        Map<String, Object> adminResetPwOk = server.processJsonLine(
                "{\"type\":\"ADMIN_RESET_PASSWORD\",\"sessionToken\":\"admin-token\",\"userId\":11}");
        assertTrue((Boolean) adminResetPwOk.get("ok"));
        assertEquals("ADMIN_RESET_PASSWORD_RESULT", adminResetPwOk.get("type"));
        assertEquals("pw01@test.vn", adminResetPwOk.get("email"));
    }
}
