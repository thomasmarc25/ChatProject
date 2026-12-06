package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.DirectConversationDto;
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

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TcpDirectConversationsTest {

    @Test
    void enforcesAuthenticatedSessionAndRejectsCrossUserTargeting() {
        DirectMessageService dmService = mock(DirectMessageService.class);
        AuthService authService = mock(AuthService.class);

        when(authService.requireAuthenticatedUser(null))
                .thenThrow(new AuthException("UNAUTHENTICATED", "Phiên đăng nhập chưa được xác thực."));
        when(authService.requireAuthenticatedUser("tok-a"))
                .thenReturn(new RegisteredUserDto(
                        10L, "usera", "Người Dùng A", "usera@test.local",
                        null, null, "OTHER", "USER", "2026-12-06T10:00:00+07:00"
                ));
        when(dmService.getDirectConversations(10L)).thenReturn(List.of(
                new DirectConversationDto(
                        20L, "userb", "Người Dùng B", 501L,
                        "Xin chào A", "2026-12-06T16:30:00+07:00", false, true
                )
        ));
        when(dmService.openDirectConversation("usera", "userb")).thenReturn(
                new DirectConversationDto(20L, "userb", "Người Dùng B", 0L, "", "", false, true)
        );
        when(dmService.openDirectConversation("usera", "blockeduser"))
                .thenThrow(new IllegalStateException("Không thể mở cuộc trò chuyện do tồn tại trạng thái chặn giữa hai tài khoản."));

        TcpSocketServer server = new TcpSocketServer(
                dmService,
                mock(AccountRegistrationService.class),
                authService,
                mock(PresenceService.class),
                mock(UserProfileService.class),
                mock(ForgotPasswordService.class),
                mock(AdminUserService.class),
                new ObjectMapper(),
                "127.0.0.1",
                0,
                false,
                25_000
        );

        Map<String, Object> unauth = server.processJsonLine("{\"type\":\"GET_DIRECT_CONVERSATIONS\"}");
        assertFalse((Boolean) unauth.get("ok"));
        assertEquals("UNAUTHENTICATED", unauth.get("errorCode"));
        assertEquals("GET_DIRECT_CONVERSATIONS_RESULT", unauth.get("type"));

        Map<String, Object> crossUser = server.processJsonLine(
                "{\"type\":\"GET_DIRECT_CONVERSATIONS\",\"sessionToken\":\"tok-a\",\"userId\":20}");
        assertFalse((Boolean) crossUser.get("ok"));
        assertEquals("FORBIDDEN", crossUser.get("errorCode"));

        Map<String, Object> ok = server.processJsonLine(
                "{\"type\":\"GET_DIRECT_CONVERSATIONS\",\"sessionToken\":\"tok-a\"}");
        assertTrue((Boolean) ok.get("ok"));
        assertEquals("GET_DIRECT_CONVERSATIONS_RESULT", ok.get("type"));
        List<?> convs = (List<?>) ok.get("conversations");
        assertEquals(1, convs.size());
        verify(dmService).getDirectConversations(10L);

        // OPEN_DIRECT_CONVERSATION checks
        Map<String, Object> openUnauth = server.processJsonLine(
                "{\"type\":\"OPEN_DIRECT_CONVERSATION\",\"peerUsername\":\"userb\"}");
        assertFalse((Boolean) openUnauth.get("ok"));
        assertEquals("UNAUTHENTICATED", openUnauth.get("errorCode"));
        assertEquals("OPEN_DIRECT_CONVERSATION_RESULT", openUnauth.get("type"));

        Map<String, Object> openCross = server.processJsonLine(
                "{\"type\":\"OPEN_DIRECT_CONVERSATION\",\"sessionToken\":\"tok-a\",\"userId\":20,\"peerUsername\":\"userb\"}");
        assertFalse((Boolean) openCross.get("ok"));
        assertEquals("FORBIDDEN", openCross.get("errorCode"));

        Map<String, Object> openBlocked = server.processJsonLine(
                "{\"type\":\"OPEN_DIRECT_CONVERSATION\",\"sessionToken\":\"tok-a\",\"peerUsername\":\"blockeduser\"}");
        assertFalse((Boolean) openBlocked.get("ok"));
        assertEquals("OPEN_DIRECT_CONVERSATION_RESULT", openBlocked.get("type"));
        assertTrue(openBlocked.get("error").toString().contains("chặn"));

        Map<String, Object> openOk = server.processJsonLine(
                "{\"type\":\"OPEN_DIRECT_CONVERSATION\",\"sessionToken\":\"tok-a\",\"peerUsername\":\"userb\"}");
        assertTrue((Boolean) openOk.get("ok"));
        assertEquals("OPEN_DIRECT_CONVERSATION_RESULT", openOk.get("type"));
        verify(dmService).openDirectConversation("usera", "userb");
    }
}
