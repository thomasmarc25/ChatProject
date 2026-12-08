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
import com.chatsystem.server.service.SpamReportService.AdminSpamReportItemDto;
import com.chatsystem.server.service.SpamReportService.AdminSpamReportListResultDto;
import com.chatsystem.server.service.SpamReportService.SpamReportDto;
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

    @Test
    void enforcesAdminAuthorizationForListingAndInspectingSpamReports() {
        AuthService authService = mock(AuthService.class);
        SpamReportService spamService = mock(SpamReportService.class);

        when(authService.requireAdminUser("user-token"))
                .thenThrow(new AuthException("FORBIDDEN", "Bạn không có quyền quản trị viên."));
        when(authService.requireAdminUser("admin-token"))
                .thenReturn(new RegisteredUserDto(
                        25L, "admin", "Quản Trị Viên", "admin@test.vn",
                        null, "1995-01-01", "MALE", "ADMIN", "2026-01-01T08:00:00+07:00"
                ));

        AdminSpamReportItemDto item = new AdminSpamReportItemDto(
                6L, "2026-12-08T20:44:50",
                27L, "spam_rep_a", "Người Báo Cáo A",
                28L, "spam_rep_b", "Tài Khoản Bị Báo Cáo B",
                false, false,
                12L, "2026-12-08T20:44:45",
                "Lừa đảo", "Nội dung spam",
                "PENDING", null, null
        );
        when(spamService.listAdminSpamReports("2026-12-01", "2026-12-31", "spam_rep_b", "TIME_DESC"))
                .thenReturn(new AdminSpamReportListResultDto(List.of(item), 1, 6, 4, 2, 1));
        when(spamService.getAdminSpamReportDetail(6L)).thenReturn(item);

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

        Map<String, Object> forbiddenList = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_SPAM_REPORTS\",\"sessionToken\":\"user-token\"}");
        assertFalse((Boolean) forbiddenList.get("ok"));
        assertEquals("FORBIDDEN", forbiddenList.get("errorCode"));
        assertEquals("ADMIN_LIST_SPAM_REPORTS_RESULT", forbiddenList.get("type"));

        Map<String, Object> forbiddenDetail = server.processJsonLine(
                "{\"type\":\"ADMIN_GET_SPAM_REPORT_DETAIL\",\"sessionToken\":\"user-token\",\"reportId\":6}");
        assertFalse((Boolean) forbiddenDetail.get("ok"));
        assertEquals("FORBIDDEN", forbiddenDetail.get("errorCode"));
        assertEquals("ADMIN_GET_SPAM_REPORT_DETAIL_RESULT", forbiddenDetail.get("type"));

        Map<String, Object> okList = server.processJsonLine(
                "{\"type\":\"ADMIN_LIST_SPAM_REPORTS\",\"sessionToken\":\"admin-token\",\"fromDate\":\"2026-12-01\",\"toDate\":\"2026-12-31\",\"reportedUsername\":\"spam_rep_b\",\"sortBy\":\"TIME_DESC\"}");
        assertTrue((Boolean) okList.get("ok"));
        assertEquals("ADMIN_LIST_SPAM_REPORTS_RESULT", okList.get("type"));
        assertEquals(1, okList.get("totalMatched"));
        assertEquals(6, okList.get("systemTotalReports"));

        Map<String, Object> okDetail = server.processJsonLine(
                "{\"type\":\"ADMIN_GET_SPAM_REPORT_DETAIL\",\"sessionToken\":\"admin-token\",\"reportId\":6}");
        assertTrue((Boolean) okDetail.get("ok"));
        assertEquals("ADMIN_GET_SPAM_REPORT_DETAIL_RESULT", okDetail.get("type"));
        verify(spamService).getAdminSpamReportDetail(6L);

        Map<String, Object> forbiddenResolve = server.processJsonLine(
                "{\"type\":\"ADMIN_RESOLVE_SPAM_REPORT\",\"sessionToken\":\"user-token\",\"reportId\":6,\"lockAction\":\"LOCK\"}");
        assertFalse((Boolean) forbiddenResolve.get("ok"));
        assertEquals("FORBIDDEN", forbiddenResolve.get("errorCode"));
        assertEquals("ADMIN_RESOLVE_SPAM_REPORT_RESULT", forbiddenResolve.get("type"));

        AdminSpamReportItemDto resolvedItem = new AdminSpamReportItemDto(
                6L, "2026-12-08T20:44:50",
                27L, "spam_rep_a", "Người Báo Cáo A",
                28L, "spam_rep_b", "Tài Khoản Bị Báo Cáo B",
                true, false,
                12L, "2026-12-08T20:44:45",
                "Lừa đảo", "Nội dung spam",
                "RESOLVED", "admin", "2026-12-08T21:40:00"
        );
        when(spamService.resolveSpamReport(25L, 6L, "LOCK")).thenReturn(
                new SpamReportService.ResolvedSpamReportDto(
                        resolvedItem, true, true, "Đã xử lý báo cáo spam #6 (RESOLVED)."
                )
        );

        Map<String, Object> okResolve = server.processJsonLine(
                "{\"type\":\"ADMIN_RESOLVE_SPAM_REPORT\",\"sessionToken\":\"admin-token\",\"reportId\":6,\"lockAction\":\"LOCK\"}");
        assertTrue((Boolean) okResolve.get("ok"));
        assertEquals("ADMIN_RESOLVE_SPAM_REPORT_RESULT", okResolve.get("type"));
        assertEquals(true, okResolve.get("accountLockChanged"));
        assertEquals(true, okResolve.get("reportedUserLocked"));
        verify(spamService).resolveSpamReport(25L, 6L, "LOCK");
    }
}
