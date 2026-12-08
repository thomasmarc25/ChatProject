package com.chatsystem.server.service;

import com.chatsystem.server.repository.SpamReportRepository;
import com.chatsystem.server.repository.SpamReportRepository.InsertedSpamReportRow;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.service.SpamReportService.SpamReportDto;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.junit.jupiter.api.Test;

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
}
