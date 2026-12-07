package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.service.AccountRegistrationService;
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

        TcpSocketServer server = new TcpSocketServer(
                dmService, new com.chatsystem.server.service.DirectActivity(), mock(com.chatsystem.server.service.SocialService.class),
                mock(com.chatsystem.server.service.AdminService.class), mock(com.chatsystem.server.service.SpamReportService.class),
                mock(com.chatsystem.server.service.CompositionService.class),
                mock(com.chatsystem.server.service.GroupsService.class), regService, authService, mock(PresenceService.class), mock(UserProfileService.class),
                mock(ForgotPasswordService.class), new ObjectMapper(), "127.0.0.1", 0, false, 25_000
        );

        Map<String, Object> unauth = server.processJsonLine("{\"type\":\"ADMIN_VERIFY_ACCESS\"}");
        assertFalse((Boolean) unauth.get("ok"));
        assertEquals("UNAUTHENTICATED", unauth.get("errorCode"));

        Map<String, Object> userDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_VERIFY_ACCESS\",\"sessionToken\":\"user-token\"}");
        assertFalse((Boolean) userDenied.get("ok"));
        assertEquals("FORBIDDEN", userDenied.get("errorCode"));
        assertEquals("ADMIN_ACCESS_RESULT", userDenied.get("type"));

        Map<String, Object> futureAdminOpDenied = server.processJsonLine(
                "{\"type\":\"ADMIN_LOCK_USER\",\"sessionToken\":\"user-token\",\"userId\":2}");
        assertFalse((Boolean) futureAdminOpDenied.get("ok"));
        assertEquals("FORBIDDEN", futureAdminOpDenied.get("errorCode"));

        Map<String, Object> adminAllowed = server.processJsonLine(
                "{\"type\":\"ADMIN_VERIFY_ACCESS\",\"sessionToken\":\"admin-token\"}");
        assertTrue((Boolean) adminAllowed.get("ok"));
        assertEquals("ADMIN_ACCESS_RESULT", adminAllowed.get("type"));
    }
}
