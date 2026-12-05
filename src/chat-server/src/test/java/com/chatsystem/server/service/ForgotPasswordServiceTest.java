package com.chatsystem.server.service;

import com.chatsystem.server.mail.PasswordResetMailSender;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.security.PasswordHasher;
import com.chatsystem.server.service.ForgotPasswordService.ForgotPasswordException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForgotPasswordServiceTest {

    @Test
    void generatesStrongRandomPasswords() {
        ForgotPasswordService service = new ForgotPasswordService(
                mock(UserAccountRepository.class), new PasswordHasher(), mock(PasswordResetMailSender.class));
        String p1 = service.generateRandomPassword();
        String p2 = service.generateRandomPassword();

        assertEquals(12, p1.length());
        assertNotEquals(p1, p2);
        assertTrue(p1.chars().anyMatch(Character::isUpperCase));
        assertTrue(p1.chars().anyMatch(Character::isLowerCase));
        assertTrue(p1.chars().anyMatch(Character::isDigit));
    }

    @Test
    void doesNotUpdateHashWhenMailNotConfiguredOrUserLockedOrMissing() {
        UserAccountRepository repo = mock(UserAccountRepository.class);
        PasswordHasher hasher = new PasswordHasher();
        PasswordResetMailSender mailSender = mock(PasswordResetMailSender.class);
        ForgotPasswordService service = new ForgotPasswordService(repo, hasher, mailSender);

        AuthUserRecord active = new AuthUserRecord(
                1L, "nguyenvanan", hasher.hash("Old#2026"), "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        AuthUserRecord locked = new AuthUserRecord(
                4L, "phamminhchau", hasher.hash("Old#2026"), "Phạm Minh Châu", "chau@chatsystem.vn",
                null, "2003-05-30", "FEMALE", "USER", true, "2026-01-24T14:20:00+07:00"
        );
        when(repo.findActiveByEmailIgnoreCase("an@chatsystem.vn")).thenReturn(Optional.of(active));
        when(repo.findActiveByEmailIgnoreCase("chau@chatsystem.vn")).thenReturn(Optional.of(locked));
        when(repo.findActiveByEmailIgnoreCase("missing@chatsystem.vn")).thenReturn(Optional.empty());
        when(mailSender.isConfigured()).thenReturn(false);

        assertEquals("NOT_FOUND", assertThrows(ForgotPasswordException.class,
                () -> service.resetPasswordByEmail("missing@chatsystem.vn")).errorCode());
        assertEquals("ACCOUNT_LOCKED", assertThrows(ForgotPasswordException.class,
                () -> service.resetPasswordByEmail("chau@chatsystem.vn")).errorCode());
        assertEquals("MAIL_NOT_CONFIGURED", assertThrows(ForgotPasswordException.class,
                () -> service.resetPasswordByEmail("an@chatsystem.vn")).errorCode());

        verify(repo, never()).updatePasswordHash(anyLong(), anyString());
    }

    @Test
    void throwsMailDeliveryFailedSoTransactionRollsBackOnSmtpError() {
        UserAccountRepository repo = mock(UserAccountRepository.class);
        PasswordHasher hasher = new PasswordHasher();
        PasswordResetMailSender mailSender = mock(PasswordResetMailSender.class);
        ForgotPasswordService service = new ForgotPasswordService(repo, hasher, mailSender);

        AuthUserRecord active = new AuthUserRecord(
                1L, "nguyenvanan", hasher.hash("Old#2026"), "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        when(repo.findActiveByEmailIgnoreCase("an@chatsystem.vn")).thenReturn(Optional.of(active));
        when(mailSender.isConfigured()).thenReturn(true);
        when(repo.updatePasswordHash(eq(1L), anyString())).thenReturn(true);
        doThrow(new MailSendException("SMTP down"))
                .when(mailSender).sendTemporaryPassword(eq("an@chatsystem.vn"), anyString(), eq("nguyenvanan"), anyString());

        ForgotPasswordException ex = assertThrows(ForgotPasswordException.class,
                () -> service.resetPasswordByEmail("an@chatsystem.vn"));
        assertEquals("MAIL_DELIVERY_FAILED", ex.errorCode());
    }

    @Test
    void hashesAndDeliversMatchingTemporaryPasswordOnSuccess() {
        UserAccountRepository repo = mock(UserAccountRepository.class);
        PasswordHasher hasher = new PasswordHasher();
        PasswordResetMailSender mailSender = mock(PasswordResetMailSender.class);
        ForgotPasswordService service = new ForgotPasswordService(repo, hasher, mailSender);

        String oldHash = hasher.hash("Old#2026");
        AuthUserRecord active = new AuthUserRecord(
                1L, "nguyenvanan", oldHash, "Nguyễn Văn An", "an@chatsystem.vn",
                null, "2002-03-14", "MALE", "USER", false, "2026-01-01T06:30:00+07:00"
        );
        when(repo.findActiveByEmailIgnoreCase("an@chatsystem.vn")).thenReturn(Optional.of(active));
        when(mailSender.isConfigured()).thenReturn(true);
        when(repo.updatePasswordHash(eq(1L), anyString())).thenReturn(true);

        service.resetPasswordByEmail("an@chatsystem.vn");

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> sentPwCaptor = ArgumentCaptor.forClass(String.class);
        verify(repo).updatePasswordHash(eq(1L), hashCaptor.capture());
        verify(mailSender).sendTemporaryPassword(eq("an@chatsystem.vn"), eq("Nguyễn Văn An"), eq("nguyenvanan"), sentPwCaptor.capture());

        assertTrue(hasher.matches(sentPwCaptor.getValue(), hashCaptor.getValue()));
        assertFalse(hasher.matches("Old#2026", hashCaptor.getValue()));
    }
}
