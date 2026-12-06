package com.chatsystem.server.service;

import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class UserProfileServiceTest {

    @Test
    void validatesEditableFieldsAndRejectsDuplicateEmail() {
        UserAccountRepository repo = mock(UserAccountRepository.class);
        UserProfileService service = new UserProfileService(repo);

        ProfileException emptyName = assertThrows(ProfileException.class,
                () -> service.updateProfile(1L, "   ", "an@chatsystem.vn", null, null, "Nam"));
        assertEquals("VALIDATION_ERROR", emptyName.errorCode());

        ProfileException badEmail = assertThrows(ProfileException.class,
                () -> service.updateProfile(1L, "Nguyễn Văn An", "not-an-email", null, null, "Nam"));
        assertEquals("VALIDATION_ERROR", badEmail.errorCode());

        ProfileException badDob = assertThrows(ProfileException.class,
                () -> service.updateProfile(1L, "Nguyễn Văn An", "an@chatsystem.vn", null, "31/02/2002", "Nam"));
        assertEquals("VALIDATION_ERROR", badDob.errorCode());

        when(repo.existsByEmailIgnoreCaseExcludingUser("bichngoc.tran@chatsystem.vn", 1L)).thenReturn(true);
        ProfileException dupEmail = assertThrows(ProfileException.class,
                () -> service.updateProfile(1L, "Nguyễn Văn An", "bichngoc.tran@chatsystem.vn", null, "14/03/2002", "Nam"));
        assertEquals("DUPLICATE_EMAIL", dupEmail.errorCode());
    }

    @Test
    void updatesOwnPermittedFieldsWhenValid() {
        UserAccountRepository repo = mock(UserAccountRepository.class);
        UserProfileService service = new UserProfileService(repo);

        when(repo.existsByEmailIgnoreCaseExcludingUser("an.new@chatsystem.vn", 1L)).thenReturn(false);
        RegisteredUserDto updated = new RegisteredUserDto(
                1L, "nguyenvanan", "Nguyễn Văn An (Mới)", "an.new@chatsystem.vn",
                "99 Pasteur, Quận 1, TP.HCM", "2002-03-14", "MALE", "USER", "2026-01-01T06:30:00+07:00"
        );
        when(repo.updateUserProfile(
                eq(1L),
                eq("Nguyễn Văn An (Mới)"),
                eq("an.new@chatsystem.vn"),
                eq("99 Pasteur, Quận 1, TP.HCM"),
                eq(LocalDate.of(2002, 3, 14)),
                eq("MALE")
        )).thenReturn(Optional.of(updated));

        RegisteredUserDto result = service.updateProfile(
                1L, "  Nguyễn Văn An (Mới) ", "an.new@chatsystem.vn", "99 Pasteur, Quận 1, TP.HCM", "14/03/2002", "Nam"
        );
        assertEquals("Nguyễn Văn An (Mới)", result.fullName());
        assertEquals("USER", result.role());
        verify(repo).existsByEmailIgnoreCaseExcludingUser("an.new@chatsystem.vn", 1L);
        verify(repo).updateUserProfile(eq(1L), any(), any(), any(), any(), eq("MALE"));
        verifyNoMoreInteractions(repo);
    }
}
