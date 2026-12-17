package com.chatsystem.server.service;

import com.chatsystem.server.repository.SpamReportRepository;
import com.chatsystem.server.repository.SpamReportRepository.AdminSpamReportRow;
import com.chatsystem.server.repository.SpamReportRepository.AdminSpamReportSummaryRow;
import com.chatsystem.server.repository.SpamReportRepository.InsertedSpamReportRow;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.service.SpamReportService.AdminSpamReportItemDto;
import com.chatsystem.server.service.SpamReportService.AdminSpamReportListResultDto;
import com.chatsystem.server.service.SpamReportService.SpamReportDto;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpamReportServiceTest {

    @Test
    void persistsSpamReportValidatesSelfReportReasonAndDirectMessageOwnership() {
        SpamReportRepository spamRepo = mock(SpamReportRepository.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);

        AuthUserRecord userA = new AuthUserRecord(
                1L, "usera", "hash", "Người Dùng A", "a@test.vn",
                null, "2002-01-01", "MALE", "USER", false, "2026-01-01T09:00:00+07:00"
        );
        AuthUserRecord userB = new AuthUserRecord(
                2L, "userb", "hash", "Người Dùng B", "b@test.vn",
                null, "2002-02-02", "FEMALE", "USER", false, "2026-01-02T09:00:00+07:00"
        );

        when(accountRepo.findActiveById(1L)).thenReturn(Optional.of(userA));
        when(accountRepo.findActiveByUsernameIgnoreCase("usera")).thenReturn(Optional.of(userA));
        when(accountRepo.findActiveByUsernameIgnoreCase("userb")).thenReturn(Optional.of(userB));
        when(accountRepo.findActiveByUsernameIgnoreCase("ghost")).thenReturn(Optional.empty());
        when(spamRepo.findDirectMessageContentBetween(10L, 1L, 2L)).thenReturn(Optional.of("Link lừa đảo"));
        when(spamRepo.findDirectMessageContentBetween(99L, 1L, 2L)).thenReturn(Optional.empty());
        when(spamRepo.insertSpamReport(1L, 2L, 10L, "Lừa đảo", "Link lừa đảo"))
                .thenReturn(new InsertedSpamReportRow(
                        50L, 1L, 2L, 10L, "Lừa đảo", "Link lừa đảo", "PENDING", "2026-12-08T20:40:00+07:00"
                ));

        SpamReportService service = new SpamReportService(spamRepo, accountRepo);

        SpamReportDto saved = service.submitReport(1L, "@userb", null, 10L, "Lừa đảo", null);
        assertEquals(50L, saved.id());
        assertEquals(1L, saved.reporterId());
        assertEquals("usera", saved.reporterUsername());
        assertEquals(2L, saved.reportedUserId());
        assertEquals("userb", saved.reportedUsername());
        assertEquals("PENDING", saved.status());
        assertEquals("Link lừa đảo", saved.messageSnapshot());
        verify(spamRepo).insertSpamReport(1L, 2L, 10L, "Lừa đảo", "Link lừa đảo");

        ProfileException selfEx = assertThrows(
                ProfileException.class,
                () -> service.submitReport(1L, "usera", null, null, "Lừa đảo", null)
        );
        assertEquals("VALIDATION_ERROR", selfEx.errorCode());

        ProfileException blankReason = assertThrows(
                ProfileException.class,
                () -> service.submitReport(1L, "userb", null, null, "   ", null)
        );
        assertEquals("VALIDATION_ERROR", blankReason.errorCode());

        ProfileException missingTarget = assertThrows(
                ProfileException.class,
                () -> service.submitReport(1L, "ghost", null, null, "Quấy rối", null)
        );
        assertEquals("NOT_FOUND", missingTarget.errorCode());

        ProfileException unrelatedMsg = assertThrows(
                ProfileException.class,
                () -> service.submitReport(1L, "userb", null, 99L, "Lừa đảo", "snapshot")
        );
        assertEquals("VALIDATION_ERROR", unrelatedMsg.errorCode());
    }

    @Test
    void listsAndFetchesAdminSpamReportsWithDateUsernameFiltersSortingAndValidation() {
        SpamReportRepository spamRepo = mock(SpamReportRepository.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);

        AdminSpamReportRow row = new AdminSpamReportRow(
                6L, "2026-12-08T20:44:50",
                27L, "spam_rep_a", "Người Báo Cáo A",
                28L, "spam_rep_b", "Tài Khoản Bị Báo Cáo B",
                false, false,
                12L, "2026-12-08T20:44:45",
                "Lừa đảo", "Nhận thưởng miễn phí",
                "PENDING", null, null
        );
        when(spamRepo.findAdminSpamReports(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), "spam_rep_b", "USERNAME_ASC"))
                .thenReturn(List.of(row));
        when(spamRepo.fetchAdminSpamReportSummary())
                .thenReturn(new AdminSpamReportSummaryRow(6, 4, 2, 1));
        when(spamRepo.findAdminSpamReportById(6L)).thenReturn(Optional.of(row));
        when(spamRepo.findAdminSpamReportById(999L)).thenReturn(Optional.empty());

        SpamReportService service = new SpamReportService(spamRepo, accountRepo);

        AdminSpamReportListResultDto result = service.listAdminSpamReports(
                "2026-12-01", "2026-12-31", "@spam_rep_b", "USERNAME_ASC"
        );
        assertEquals(1, result.totalMatched());
        assertEquals(6, result.systemTotalReports());
        assertEquals(4, result.systemPendingReports());
        assertEquals(2, result.systemResolvedReports());
        assertEquals(1, result.systemLockedReportedUsers());
        assertEquals("spam_rep_a", result.reports().get(0).reporterUsername());
        assertEquals("spam_rep_b", result.reports().get(0).reportedUsername());

        AdminSpamReportItemDto detail = service.getAdminSpamReportDetail(6L);
        assertEquals(6L, detail.reportId());
        assertEquals(12L, detail.directMessageId());

        ProfileException badRange = assertThrows(
                ProfileException.class,
                () -> service.listAdminSpamReports("2026-12-31", "2026-12-01", "", "TIME_DESC")
        );
        assertEquals("VALIDATION_ERROR", badRange.errorCode());

        ProfileException badDate = assertThrows(
                ProfileException.class,
                () -> service.listAdminSpamReports("08-12-2026", null, "", "TIME_DESC")
        );
        assertEquals("VALIDATION_ERROR", badDate.errorCode());

        ProfileException missingDetail = assertThrows(
                ProfileException.class,
                () -> service.getAdminSpamReportDetail(999L)
        );
        assertEquals("NOT_FOUND", missingDetail.errorCode());
    }

    @Test
    void resolvesSpamReportReusingAccountLockServiceAndPropagatesFailureForAtomicRollback() {
        SpamReportRepository spamRepo = mock(SpamReportRepository.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);
        AccountLockService lockService = mock(AccountLockService.class);

        AdminSpamReportRow pendingRow = new AdminSpamReportRow(
                6L, "2026-12-08T21:00:00",
                27L, "spam_rep_a", "Người Báo Cáo A",
                28L, "spam_rep_b", "Tài Khoản Bị Báo Cáo B",
                false, false,
                12L, "2026-12-08T20:59:55",
                "Lừa đảo", "Link lừa đảo",
                "PENDING", null, null
        );
        AdminSpamReportRow resolvedLockedRow = new AdminSpamReportRow(
                6L, "2026-12-08T21:00:00",
                27L, "spam_rep_a", "Người Báo Cáo A",
                28L, "spam_rep_b", "Tài Khoản Bị Báo Cáo B",
                true, false,
                12L, "2026-12-08T20:59:55",
                "Lừa đảo", "Link lừa đảo",
                "RESOLVED", "admin", "2026-12-08T21:05:00"
        );
        AdminSpamReportRow resolvedUnlockedRow = new AdminSpamReportRow(
                7L, "2026-12-08T21:01:00",
                27L, "spam_rep_a", "Người Báo Cáo A",
                29L, "spam_rep_c", "Tài Khoản C",
                false, false,
                null, null,
                "Tin nhắn quảng cáo", "Quảng cáo",
                "RESOLVED", "admin", "2026-12-08T21:06:00"
        );

        when(spamRepo.findAdminSpamReportById(6L))
                .thenReturn(Optional.of(pendingRow), Optional.of(resolvedLockedRow));
        when(spamRepo.markSpamReportResolved(6L, 25L)).thenReturn(true);
        when(lockService.setAccountLocked(25L, 28L, true)).thenReturn(
                new AccountLockService.AccountLockResultDto(
                        28L, "spam_rep_b", "Tài Khoản Bị Báo Cáo B", "b@test.vn",
                        true, "LOCKED", "2026-12-08T21:05:00+07:00",
                        "Đã khóa tài khoản @spam_rep_b (ID #28)."
                )
        );

        SpamReportService service = new SpamReportService(spamRepo, accountRepo, lockService);

        SpamReportService.ResolvedSpamReportDto lockedRes = service.resolveSpamReport(25L, 6L, "LOCK");
        assertEquals("RESOLVED", lockedRes.report().status());
        assertEquals(true, lockedRes.accountLockChanged());
        assertEquals(true, lockedRes.reportedUserLocked());
        verify(spamRepo).markSpamReportResolved(6L, 25L);
        verify(lockService).setAccountLocked(25L, 28L, true);

        // Resolve without locking (NONE) must not call AccountLockService
        when(spamRepo.findAdminSpamReportById(7L))
                .thenReturn(Optional.of(resolvedUnlockedRow), Optional.of(resolvedUnlockedRow));
        when(spamRepo.markSpamReportResolved(7L, 25L)).thenReturn(true);
        SpamReportService.ResolvedSpamReportDto noneRes = service.resolveSpamReport(25L, 7L, "NONE");
        assertEquals("RESOLVED", noneRes.report().status());
        assertEquals(false, noneRes.accountLockChanged());
        assertEquals(false, noneRes.reportedUserLocked());

        // Failure in AccountLockService (e.g. target is ADMIN or deleted) propagates RuntimeException so @Transactional rolls back
        AdminSpamReportRow adminTargetReport = new AdminSpamReportRow(
                8L, "2026-12-08T21:02:00",
                27L, "spam_rep_a", "Người Báo Cáo A",
                25L, "admin", "Quản Trị Viên",
                false, false,
                null, null,
                "Test", "Test",
                "PENDING", null, null
        );
        when(spamRepo.findAdminSpamReportById(8L)).thenReturn(Optional.of(adminTargetReport));
        when(spamRepo.markSpamReportResolved(8L, 25L)).thenReturn(true);
        when(lockService.setAccountLocked(25L, 25L, true))
                .thenThrow(new ProfileException("FORBIDDEN", "Không được phép khóa tài khoản quản trị viên."));

        ProfileException lockFailed = assertThrows(
                ProfileException.class,
                () -> service.resolveSpamReport(25L, 8L, "LOCK")
        );
        assertEquals("FORBIDDEN", lockFailed.errorCode());
    }

    @Test
    void preservesEmailAddressAtSignWhenFilteringAdminSpamReportsByEmail() {
        SpamReportRepository spamRepo = mock(SpamReportRepository.class);
        UserAccountRepository accountRepo = mock(UserAccountRepository.class);

        AdminSpamReportRow row = new AdminSpamReportRow(
                9L, "2026-12-17T19:00:00",
                10L, "ngothuyduong", "Ngô Thùy Dương", "duong.ngo@chatsystem.vn",
                17L, "doanduckien", "Đoàn Trung Kiên", "kien.doan@chatsystem.vn",
                false, false,
                10L, "2026-12-17T18:55:00",
                "Gửi liên kết lạ", "Click link",
                "PENDING", null, null
        );
        when(spamRepo.findAdminSpamReports(null, null, "kien.doan@chatsystem.vn", "TIME_DESC"))
                .thenReturn(List.of(row));
        when(spamRepo.fetchAdminSpamReportSummary())
                .thenReturn(new AdminSpamReportSummaryRow(5, 2, 3, 3));

        SpamReportService service = new SpamReportService(spamRepo, accountRepo);
        AdminSpamReportListResultDto res = service.listAdminSpamReports(
                null, null, "kien.doan@chatsystem.vn", "TIME_DESC"
        );
        assertEquals(1, res.totalMatched());
        assertEquals("kien.doan@chatsystem.vn", res.reports().get(0).reportedEmail());
        assertEquals("duong.ngo@chatsystem.vn", res.reports().get(0).reporterEmail());
        verify(spamRepo).findAdminSpamReports(null, null, "kien.doan@chatsystem.vn", "TIME_DESC");
    }
}
