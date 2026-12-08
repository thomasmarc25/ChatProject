package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.service.AccountRegistrationService;
import com.chatsystem.server.service.AdminUserService;
import com.chatsystem.server.service.AuthService;
import com.chatsystem.server.service.AuthService.AuthException;
import com.chatsystem.server.service.DirectMessageService;
import com.chatsystem.server.service.ForgotPasswordService;
import com.chatsystem.server.service.PresenceService;
import com.chatsystem.server.service.SpamReportService;
import com.chatsystem.server.service.SpamReportService.SpamReportDto;
import com.chatsystem.server.service.UserProfileService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TcpSpamReportTest {

    @Test
    void enforcesAuthenticatedSessionPreventsReporterSpoofingAndSavesReport() {
        AuthService authService = mock(AuthService.class);
        SpamReportService spamService = mock(SpamReportService.class);

        when(authService.requireAuthenticatedUser(null))
                .thenThrow(new AuthException("UNAUTHENTICATED", "Phiên đăng nhập chưa được xác thực."));
        when(authService.requireAuthenticatedUser("token-a"))
                .thenReturn(new RegisteredUserDto(
                        1L, "usera", "Người Dùng A", "a@test.vn",
                        null, "2002-01-01", "MALE", "USER", "2026-01-01T09:00:00+07:00"
                ));
        when(spamService.submitReport(1L, "userb", null, null, "Lừa đảo", "Nội dung quảng cáo"))
                .thenReturn(new SpamReportDto(
                        77L, 1L, "usera", "Người Dùng A", 2L, "userb", "Người Dùng B",
                        null, "Lừa đảo", "Nội dung quảng cáo", "PENDING", "2026-12-08T20:42:00+07:00"
                ));

        TcpSocketServer server = new TcpSocketServer(
                mock(DirectMessageService.class),
                mock(AccountRegistrationService.class),
                authService,
                mock(PresenceService.class),
                mock(UserProfileService.class),
                mock(ForgotPasswordService.class),
                mock(AdminUserService.class),
                spamService,
                new ObjectMapper(),
                "127.0.0.1",
                0,
                false,
                25_000
        );

        Map<String, Object> unauth = server.processJsonLine(
                "{\"type\":\"SUBMIT_SPAM_REPORT\",\"reportedUsername\":\"userb\",\"reason\":\"Lừa đảo\"}");
        assertFalse((Boolean) unauth.get("ok"));
        assertEquals("UNAUTHENTICATED", unauth.get("errorCode"));
        assertEquals("SUBMIT_SPAM_REPORT_RESULT", unauth.get("type"));

        Map<String, Object> spoofed = server.processJsonLine(
                "{\"type\":\"SUBMIT_SPAM_REPORT\",\"sessionToken\":\"token-a\",\"reporterUsername\":\"otheruser\",\"reportedUsername\":\"userb\",\"reason\":\"Lừa đảo\"}");
        assertFalse((Boolean) spoofed.get("ok"));
        assertEquals("FORBIDDEN", spoofed.get("errorCode"));
        assertEquals("SUBMIT_SPAM_REPORT_RESULT", spoofed.get("type"));

        Map<String, Object> saved = server.processJsonLine(
                "{\"type\":\"SUBMIT_SPAM_REPORT\",\"sessionToken\":\"token-a\",\"reportedUsername\":\"userb\",\"reason\":\"Lừa đảo\",\"messageSnapshot\":\"Nội dung quảng cáo\"}");
        assertTrue((Boolean) saved.get("ok"));
        assertEquals("SUBMIT_SPAM_REPORT_RESULT", saved.get("type"));
        verify(spamService).submitReport(1L, "userb", null, null, "Lừa đảo", "Nội dung quảng cáo");
    }
}
