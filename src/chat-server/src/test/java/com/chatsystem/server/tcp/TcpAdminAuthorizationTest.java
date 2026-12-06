package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.AdminUserListResultDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.service.AccountRegistrationService;
import com.chatsystem.server.service.AdminUserService;
import com.chatsystem.server.service.AuthService;
import com.chatsystem.server.service.AuthService.AuthException;
import com.chatsystem.server.service.DirectMessageService;
import com.chatsystem.server.service.ForgotPasswordService;
import com.chatsystem.server.service.PresenceService;
import com.chatsystem.server.service.UserProfileService;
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
    }
}
