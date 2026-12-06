package com.chatsystem.server.service;

import com.chatsystem.server.dto.AdminUserListResultDto;
import com.chatsystem.server.repository.AdminUserRepository;
import com.chatsystem.server.repository.AdminUserRepository.AdminUserRow;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminUserServiceTest {

    @Test
    void computesSummaryCountsAppliesPresenceFilterAndPaginates() {
        AdminUserRepository repo = mock(AdminUserRepository.class);
        PresenceService presence = mock(PresenceService.class);

        List<AdminUserRow> allUsers = List.of(
                new AdminUserRow(1L, "user1", "Nguyễn Một", "Q1", "2002-01-01", "MALE", "u1@test.vn", "USER", false, "ACTIVE", "2026-01-01T09:00:00"),
                new AdminUserRow(2L, "user2", "Trần Hai", "Q2", "2002-02-02", "FEMALE", "u2@test.vn", "USER", false, "ACTIVE", "2026-01-02T09:00:00"),
                new AdminUserRow(3L, "user3", "Lê Ba", "Q3", "2002-03-03", "MALE", "u3@test.vn", "USER", true, "LOCKED", "2026-01-03T09:00:00")
        );
        when(repo.findUsers("", "ALL", "CREATED_ASC")).thenReturn(allUsers);
        when(presence.isOnlineByUsername("user1")).thenReturn(true);
        when(presence.isOnlineByUsername("user2")).thenReturn(false);
        when(presence.isOnlineByUsername("user3")).thenReturn(false);

        AdminUserService service = new AdminUserService(repo, presence);

        // Page 1 with pageSize 2
        AdminUserListResultDto page1 = service.listUsers("", "ALL", "ALL", "CREATED_ASC", 1, 2);
        assertEquals(3, page1.systemTotal());
        assertEquals(1, page1.systemOnline());
        assertEquals(1, page1.systemOffline());
        assertEquals(1, page1.systemLocked());
        assertEquals(3, page1.totalMatched());
        assertEquals(2, page1.totalPages());
        assertEquals(1, page1.page());
        assertEquals(2, page1.users().size());
        assertTrue(page1.users().get(0).online());
        assertFalse(page1.users().get(1).online());

        // Page 2 with pageSize 2
        AdminUserListResultDto page2 = service.listUsers("", "ALL", "ALL", "CREATED_ASC", 2, 2);
        assertEquals(1, page2.users().size());
        assertEquals("user3", page2.users().get(0).username());
        assertTrue(page2.users().get(0).locked());

        // Presence filter = ONLINE
        AdminUserListResultDto onlineOnly = service.listUsers("", "ALL", "ONLINE", "CREATED_ASC", 1, 10);
        assertEquals(1, onlineOnly.totalMatched());
        assertEquals(3, onlineOnly.systemTotal());
        assertEquals("user1", onlineOnly.users().get(0).username());
    }
}
