package com.chatsystem.server.service;

import com.chatsystem.server.dto.AdminUserListItemDto;
import com.chatsystem.server.dto.AdminUserListResultDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.AdminUserRepository;
import com.chatsystem.server.repository.AdminUserRepository.AdminUserRow;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Administrative user-directory query and update service backing {@code ADMIN_LIST_USERS}
 * and {@code ADMIN_UPDATE_USER}. Reuses Query 1 from {@code script/03_admin_queries.sql}
 * via {@link AdminUserRepository}, live presence from {@link PresenceService}, and profile
 * validation from {@link UserProfileService}.
 */
@Service
public class AdminUserService {

    public static final int DEFAULT_PAGE_SIZE = 10;
    public static final int MAX_PAGE_SIZE = 200;

    private final AdminUserRepository adminUserRepository;
    private final PresenceService presenceService;
    private final UserAccountRepository userAccountRepository;
    private final UserProfileService userProfileService;

    public AdminUserService(
            AdminUserRepository adminUserRepository,
            PresenceService presenceService,
            UserAccountRepository userAccountRepository,
            UserProfileService userProfileService
    ) {
        this.adminUserRepository = adminUserRepository;
        this.presenceService = presenceService;
        this.userAccountRepository = userAccountRepository;
        this.userProfileService = userProfileService;
    }

    @Transactional(readOnly = true)
    public AdminUserListResultDto listUsers(
            String rawSearch,
            String rawStatusFilter,
            String rawPresenceFilter,
            String rawSortBy,
            int requestedPage,
            int requestedPageSize
    ) {
        String searchKeyword = rawSearch == null ? "" : rawSearch.strip();
        String statusFilter = normalizeStatusFilter(rawStatusFilter);
        String presenceFilter = normalizePresenceFilter(rawPresenceFilter);
        String sortBy = normalizeSortBy(rawSortBy);
        int pageSize = requestedPageSize <= 0
                ? DEFAULT_PAGE_SIZE
                : Math.min(requestedPageSize, MAX_PAGE_SIZE);

        // Compute authoritative system-wide summary counts across all non-deleted USER accounts (Query 1 base)
        List<AdminUserRow> allRows = adminUserRepository.findUsers("", "ALL", "CREATED_ASC");
        int systemTotal = allRows.size();
        int systemOnline = 0;
        int systemOffline = 0;
        int systemLocked = 0;
        for (AdminUserRow row : allRows) {
            boolean online = presenceService != null && presenceService.isOnlineByUsername(row.username());
            if (row.locked()) {
                systemLocked++;
            } else if (online) {
                systemOnline++;
            } else {
                systemOffline++;
            }
        }

        // Reuse Query 1 from script/03_admin_queries.sql with active search, status filter, and sort order
        List<AdminUserRow> queriedRows = (searchKeyword.isEmpty() && "ALL".equals(statusFilter) && "CREATED_ASC".equals(sortBy))
                ? allRows
                : adminUserRepository.findUsers(searchKeyword, statusFilter, sortBy);

        List<AdminUserListItemDto> matched = new ArrayList<>(queriedRows.size());
        for (AdminUserRow row : queriedRows) {
            boolean online = presenceService != null && presenceService.isOnlineByUsername(row.username());
            if ("ONLINE".equals(presenceFilter) && !online) {
                continue;
            }
            if ("OFFLINE".equals(presenceFilter) && online) {
                continue;
            }
            matched.add(new AdminUserListItemDto(
                    row.id(),
                    row.username(),
                    row.fullName(),
                    row.address(),
                    row.dateOfBirth(),
                    row.gender(),
                    row.email(),
                    row.role(),
                    row.locked(),
                    online,
                    row.accountStatus(),
                    row.createdAtVn()
            ));
        }

        int totalMatched = matched.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalMatched / pageSize));
        int effectivePage = Math.min(Math.max(1, requestedPage), totalPages);
        int fromIndex = Math.min((effectivePage - 1) * pageSize, totalMatched);
        int toIndex = Math.min(fromIndex + pageSize, totalMatched);

        List<AdminUserListItemDto> pageItems = List.copyOf(matched.subList(fromIndex, toIndex));
        return new AdminUserListResultDto(
                pageItems,
                totalMatched,
                systemTotal,
                systemOnline,
                systemOffline,
                systemLocked,
                effectivePage,
                pageSize,
                totalPages
        );
    }

    /**
     * Updates permitted profile fields ({@code fullName}, {@code email}, {@code address},
     * {@code dateOfBirth}, {@code gender}) for a specific active {@code USER} account identified
     * strictly by its persistent PostgreSQL {@code users.id}. Reuses {@link UserProfileService}
     * validation and uniqueness checks; never alters {@code username}, {@code role},
     * {@code is_locked}, or {@code password_hash}.
     */
    @Transactional
    public RegisteredUserDto updateUser(
            long targetUserId,
            String fullName,
            String email,
            String address,
            String dateOfBirth,
            String gender
    ) {
        if (targetUserId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã tài khoản cần chỉnh sửa không hợp lệ.");
        }
        AuthUserRecord target = userAccountRepository.findActiveById(targetUserId)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy người dùng (ID #" + targetUserId + ") đang hoạt động."
                ));
        if (!"USER".equalsIgnoreCase(target.role())) {
            throw new ProfileException(
                    "FORBIDDEN",
                    "Không được phép chỉnh sửa tài khoản quản trị viên qua màn hình Quản lý người dùng."
            );
        }
        return userProfileService.updateProfile(targetUserId, fullName, email, address, dateOfBirth, gender);
    }

    private static String normalizeStatusFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ALL";
        }
        String upper = raw.strip().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "ACTIVE", "HOẠT ĐỘNG" -> "ACTIVE";
            case "LOCKED", "ĐÃ KHÓA" -> "LOCKED";
            default -> "ALL";
        };
    }

    private static String normalizePresenceFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ALL";
        }
        String upper = raw.strip().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "ONLINE", "TRỰC TUYẾN" -> "ONLINE";
            case "OFFLINE", "NGOẠI TUYẾN" -> "OFFLINE";
            default -> "ALL";
        };
    }

    private static String normalizeSortBy(String raw) {
        if (raw == null || raw.isBlank()) {
            return "CREATED_ASC";
        }
        String upper = raw.strip().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "NAME_ASC" -> "NAME_ASC";
            case "NAME_DESC" -> "NAME_DESC";
            case "CREATED_DESC" -> "CREATED_DESC";
            default -> "CREATED_ASC";
        };
    }
}
