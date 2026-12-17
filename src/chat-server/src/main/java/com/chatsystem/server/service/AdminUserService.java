package com.chatsystem.server.service;

import com.chatsystem.server.dto.AdminUserListItemDto;
import com.chatsystem.server.dto.AdminUserListResultDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.AdminChatGroupRepository;
import com.chatsystem.server.repository.AdminChatGroupRepository.AdminChatGroupRow;
import com.chatsystem.server.repository.AdminChatGroupRepository.AdminGroupMemberRow;
import com.chatsystem.server.repository.AdminUserRepository;
import com.chatsystem.server.repository.AdminUserRepository.AdminFriendStatRow;
import com.chatsystem.server.repository.AdminUserRepository.AdminFriendStatsSummaryRow;
import com.chatsystem.server.repository.AdminUserRepository.AdminNewRegistrationRow;
import com.chatsystem.server.repository.AdminUserRepository.AdminUserActivityRow;
import com.chatsystem.server.repository.AdminUserRepository.AdminUserFriendRow;
import com.chatsystem.server.repository.AdminUserRepository.AdminUserRow;
import com.chatsystem.server.repository.AdminUserRepository.MonthlyCountRow;
import com.chatsystem.server.repository.LoginHistoryRepository;
import com.chatsystem.server.repository.LoginHistoryRepository.AdminLoginHistoryRow;
import com.chatsystem.server.repository.LoginHistoryRepository.AdminLoginHistorySummary;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.repository.UserAccountRepository.UserDeletionRecord;
import com.chatsystem.server.security.PasswordHasher;
import com.chatsystem.server.service.AccountLockService.AccountLockResultDto;
import com.chatsystem.server.service.ForgotPasswordService.ForgotPasswordException;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.text.Collator;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Administrative user-directory query, update, lock/unlock, password-update, login-history,
 * and soft-deletion service backing {@code ADMIN_LIST_USERS}, {@code ADMIN_UPDATE_USER},
 * {@code ADMIN_SET_USER_LOCK}, {@code ADMIN_UPDATE_PASSWORD}, {@code ADMIN_LIST_LOGIN_HISTORY},
 * and {@code ADMIN_DELETE_USER}. Reuses Queries 1, 2A, and 3 from {@code script/03_admin_queries.sql}.
 */
@Service
public class AdminUserService {

    public static final int DEFAULT_PAGE_SIZE = 10;
    public static final int MAX_PAGE_SIZE = 200;
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record DeletedUserResultDto(
            long userId,
            String username,
            String fullName,
            String email,
            String deletionMode,
            String deletedAt,
            String message
    ) {
    }

    public record PasswordUpdateResultDto(
            long userId,
            String username,
            String fullName,
            String message
    ) {
    }

    public record PasswordResetResultDto(
            long userId,
            String username,
            String fullName,
            String email,
            String message
    ) {
    }

    public record AdminLoginHistoryItemDto(
            long loginId,
            long userId,
            String username,
            String fullName,
            String loginAt,
            String logoutAt,
            String ipAddress,
            boolean userSoftDeleted,
            String sessionNote
    ) {
    }

    public record AdminLoginHistoryResultDto(
            List<AdminLoginHistoryItemDto> records,
            int totalMatched,
            int systemTotalLogins,
            int systemUniqueUsers,
            int systemOpenSessions
    ) {
    }

    public record AdminUserFriendItemDto(
            long friendUserId,
            String friendUsername,
            String friendFullName,
            String friendEmail,
            boolean friendLocked,
            boolean friendOnline,
            String friendshipCreatedAt
    ) {
    }

    public record AdminChatGroupItemDto(
            long groupId,
            String groupName,
            long creatorUserId,
            String creatorUsername,
            String creatorFullName,
            boolean encrypted,
            int activeMemberCount,
            int activeAdminCount,
            int departedMemberCount,
            String createdAt
    ) {
    }

    public record AdminChatGroupListResultDto(
            List<AdminChatGroupItemDto> groups,
            int totalMatched,
            int systemTotalGroups,
            int systemEncryptedGroups,
            int systemStandardGroups,
            int systemActiveMemberships
    ) {
    }

    public record AdminGroupMemberItemDto(
            long groupId,
            long userId,
            String username,
            String fullName,
            String email,
            String groupRole,
            String systemRole,
            boolean accountLocked,
            boolean online,
            String joinedAt
    ) {
    }

    public record AdminNewRegistrationItemDto(
            long userId,
            String username,
            String fullName,
            String email,
            String gender,
            String role,
            String createdAtVn,
            boolean locked,
            boolean softDeleted
    ) {
    }

    public record AdminNewRegistrationsResultDto(
            List<AdminNewRegistrationItemDto> records,
            int totalMatched,
            int systemTotalRegistrations,
            int matchedActiveCount,
            int matchedSoftDeletedCount
    ) {
    }

    public record MonthlyRegistrationPointDto(
            int month,
            int count
    ) {
    }

    public record YearlyRegistrationChartResultDto(
            int year,
            List<MonthlyRegistrationPointDto> months,
            int totalInYear,
            int peakMonthCount,
            int activeMonthsCount,
            int zeroMonthsCount
    ) {
    }

    public record AdminFriendStatItemDto(
            long userId,
            String username,
            String fullName,
            String createdAtVn,
            boolean locked,
            int directFriendsCount,
            int distinctFriendsWithFofCount,
            String reachableUsernamesSummary
    ) {
    }

    public record AdminFriendStatsResultDto(
            List<AdminFriendStatItemDto> records,
            int totalMatched,
            int systemTotalUsers,
            int systemUsersWithFriends,
            int systemMaxDirectFriends,
            int systemMaxFofFriends
    ) {
    }

    public record AdminUserActivityItemDto(
            long userId,
            String username,
            String fullName,
            String createdAtVn,
            boolean locked,
            boolean softDeleted,
            int appOpenCount,
            int distinctDirectRecipientsCount,
            int distinctGroupsMessagedCount
    ) {
    }

    public record AdminUserActivityResultDto(
            List<AdminUserActivityItemDto> records,
            int totalMatched,
            int totalActiveInPeriod,
            int sumAppOpens,
            int sumDirectRecipients,
            int sumGroupsMessaged
    ) {
    }

    public record MonthlyActivityPointDto(
            int month,
            int count
    ) {
    }

    public record YearlyActivityChartResultDto(
            int year,
            List<MonthlyActivityPointDto> months,
            int sumUserMonths,
            int peakMonthCount,
            int activeMonthsCount,
            int zeroMonthsCount
    ) {
    }

    private final AdminUserRepository adminUserRepository;
    private final PresenceService presenceService;
    private final UserAccountRepository userAccountRepository;
    private final UserProfileService userProfileService;
    private final AuthService authService;
    private final AccountLockService accountLockService;
    private final PasswordHasher passwordHasher;
    private final LoginHistoryRepository loginHistoryRepository;
    private final AdminChatGroupRepository adminChatGroupRepository;
    private final ForgotPasswordService forgotPasswordService;

    public AdminUserService(
            AdminUserRepository adminUserRepository,
            PresenceService presenceService,
            UserAccountRepository userAccountRepository,
            UserProfileService userProfileService,
            AuthService authService,
            AccountLockService accountLockService,
            PasswordHasher passwordHasher,
            LoginHistoryRepository loginHistoryRepository,
            AdminChatGroupRepository adminChatGroupRepository
    ) {
        this(
                adminUserRepository,
                presenceService,
                userAccountRepository,
                userProfileService,
                authSessionManager,
                accountLockService,
                passwordHasher,
                loginHistoryRepository,
                adminChatGroupRepository,
                null
        );
    }

    @Autowired
    public AdminUserService(
            AdminUserRepository adminUserRepository,
            PresenceService presenceService,
            UserAccountRepository userAccountRepository,
            UserProfileService userProfileService,
            AuthSessionManager authSessionManager,
            AccountLockService accountLockService,
            PasswordHasher passwordHasher,
            LoginHistoryRepository loginHistoryRepository,
            AdminChatGroupRepository adminChatGroupRepository,
            ForgotPasswordService forgotPasswordService
    ) {
        this.adminUserRepository = adminUserRepository;
        this.presenceService = presenceService;
        this.userAccountRepository = userAccountRepository;
        this.userProfileService = userProfileService;
        this.authService = authService;
        this.accountLockService = accountLockService;
        this.passwordHasher = passwordHasher;
        this.loginHistoryRepository = loginHistoryRepository;
        this.adminChatGroupRepository = adminChatGroupRepository;
        this.forgotPasswordService = forgotPasswordService;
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

    /**
     * Soft-deletes a target {@code USER} account by its persistent PostgreSQL {@code users.id},
     * following Rule 8 of {@code docs/database-design.md} and the {@code ON DELETE RESTRICT}
     * foreign-key design in {@code script/01_schema.sql}. Sets {@code users.deleted_at} so
     * historical logs/messages remain intact while hiding the account from active directories
     * and blocking future authentication. Immediately revokes active sessions for the deleted user.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DeletedUserResultDto deleteUser(long actingAdminId, long targetUserId) {
        if (targetUserId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã tài khoản cần xóa không hợp lệ.");
        }
        if (actingAdminId > 0 && actingAdminId == targetUserId) {
            throw new ProfileException(
                    "DELETE_RESTRICTED",
                    "Không thể xóa chính tài khoản quản trị viên đang đăng nhập."
            );
        }

        // Match the group membership lock order: groups first, then the account.
        Set<Long> lockedGroups = Set.copyOf(userAccountRepository.lockActiveGroupIds(targetUserId));
        UserDeletionRecord existing = userAccountRepository.lockUserIncludingDeleted(targetUserId)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy tài khoản (ID #" + targetUserId + ") trong hệ thống."
                ));

        if (!"USER".equalsIgnoreCase(existing.role())) {
            throw new ProfileException(
                    "DELETE_RESTRICTED",
                    "Không được phép xóa tài khoản quản trị viên (ADMIN) qua màn hình Quản lý người dùng."
            );
        }

        if (existing.deletedAt() != null) {
            throw new ProfileException(
                    "ALREADY_DELETED",
                    "Tài khoản @" + existing.username() + " (ID #" + targetUserId + ") đã được xóa trước đó."
            );
        }

        // Creation or an invitation may have committed before the account lock was acquired.
        // Retry in a new transaction if it introduced a group whose row we did not lock.
        if (!lockedGroups.containsAll(userAccountRepository.findActiveGroupIds(targetUserId))) {
            throw new ProfileException(
                    "DELETE_RESTRICTED",
                    "Danh sách nhóm của tài khoản vừa thay đổi. Vui lòng thử xóa lại."
            );
        }

        // A separate statement at READ COMMITTED sees membership changes made by the previous lock holder.
        List<String> soleAdminGroups = userAccountRepository.findSoleAdminGroupNamesWithOtherActiveMembers(targetUserId);
        if (!soleAdminGroups.isEmpty()) {
            throw new ProfileException(
                    "DELETE_RESTRICTED",
                    "Không thể xóa tài khoản @" + existing.username()
                            + " vì đang là quản trị viên duy nhất của nhóm: "
                            + String.join(", ", soleAdminGroups)
                            + ". Vui lòng chỉ định thêm quản trị viên khác cho nhóm trước khi xóa."
            );
        }

        UserDeletionRecord deleted;
        try {
            deleted = userAccountRepository.softDeleteUser(targetUserId)
                    .orElseThrow(() -> new ProfileException(
                            "ALREADY_DELETED",
                            "Tài khoản @" + existing.username() + " (ID #" + targetUserId + ") đã được xóa trước đó."
                    ));
            userAccountRepository.markUserLeftAllActiveGroups(targetUserId);
        } catch (DataIntegrityViolationException ex) {
            throw new ProfileException(
                    "DELETE_RESTRICTED",
                    "Không thể xóa tài khoản @" + existing.username()
                            + " do ràng buộc khóa ngoại hoặc toàn vẹn dữ liệu trong cơ sở dữ liệu."
            );
        }

        authService.revokeUserSessions(targetUserId);

        String summaryMessage = "Đã xóa mềm tài khoản @" + deleted.username()
                + " (ID #" + deleted.id() + "). Dữ liệu lịch sử liên quan vẫn được bảo toàn.";
        return new DeletedUserResultDto(
                deleted.id(),
                deleted.username(),
                deleted.fullName(),
                deleted.email(),
                "SOFT_DELETE",
                deleted.deletedAt(),
                summaryMessage
        );
    }

    /**
     * Persists lock/unlock state for a target {@code USER} account by delegating to the
     * shared {@link AccountLockService} operation (also reused by Admin Spam Reports).
     */
    @Transactional
    public AccountLockResultDto setUserLocked(long actingAdminId, long targetUserId, boolean locked) {
        return accountLockService.setAccountLocked(actingAdminId, targetUserId, locked);
    }

    /**
     * Updates {@code password_hash} in PostgreSQL for a single active {@code USER} account
     * identified strictly by {@code targetUserId}. Validates length and confirmation match,
     * hashes with PBKDF2-HMAC-SHA256, and never logs or returns plaintext passwords or hashes.
     */
    @Transactional
    public PasswordUpdateResultDto updateUserPassword(
            long actingAdminId,
            long targetUserId,
            String newPassword,
            String confirmNewPassword
    ) {
        if (targetUserId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã tài khoản cần cập nhật mật khẩu không hợp lệ.");
        }
        if (newPassword == null || newPassword.isBlank()) {
            throw new ProfileException("VALIDATION_ERROR", "Vui lòng nhập mật khẩu mới.");
        }
        if (newPassword.length() < 8) {
            throw new ProfileException("VALIDATION_ERROR", "Mật khẩu mới phải có độ dài tối thiểu 8 ký tự.");
        }
        if (newPassword.length() > 128) {
            throw new ProfileException("VALIDATION_ERROR", "Mật khẩu mới không được vượt quá 128 ký tự.");
        }
        if (confirmNewPassword == null || !newPassword.equals(confirmNewPassword)) {
            throw new ProfileException("VALIDATION_ERROR", "Mật khẩu xác nhận không khớp với mật khẩu mới.");
        }

        AuthUserRecord target = userAccountRepository.findActiveById(targetUserId)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy tài khoản đang hoạt động (ID #" + targetUserId + ")."
                ));

        if (!"USER".equalsIgnoreCase(target.role())) {
            throw new ProfileException(
                    "FORBIDDEN",
                    "Không được phép đặt lại mật khẩu tài khoản quản trị viên (ADMIN) qua màn hình Quản lý người dùng."
            );
        }

        String newHash = passwordHasher.hash(newPassword);
        boolean updated = userAccountRepository.updatePasswordHash(targetUserId, newHash);
        if (!updated) {
            throw new ProfileException(
                    "NOT_FOUND",
                    "Không thể cập nhật mật khẩu vì tài khoản (ID #" + targetUserId + ") không còn hoạt động."
            );
        }

        authService.revokeUserSessions(targetUserId);
        String message = "Đã cập nhật mật khẩu mới cho tài khoản @" + target.username()
                + " (ID #" + target.id() + ").";
        return new PasswordUpdateResultDto(target.id(), target.username(), target.fullName(), message);
    }

    /**
     * Admin 1.5 ({@code ADMIN_RESET_PASSWORD}): generates a random temporary password via
     * {@link ForgotPasswordService}, persists its PBKDF2 hash, and emails it to the target
     * active {@code USER}'s registered email address. If SMTP delivery fails or SMTP is not
     * configured, the transaction rolls back so the previous password hash remains intact and
     * active sessions are NOT revoked. Never logs or returns plaintext passwords.
     */
    @Transactional(rollbackFor = Exception.class)
    public PasswordResetResultDto resetUserPasswordAndSendEmail(long actingAdminId, long targetUserId) {
        if (targetUserId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã tài khoản cần khởi tạo lại mật khẩu không hợp lệ.");
        }
        AuthUserRecord target = userAccountRepository.findActiveById(targetUserId)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy tài khoản đang hoạt động (ID #" + targetUserId + ")."
                ));
        if (!"USER".equalsIgnoreCase(target.role())) {
            throw new ProfileException(
                    "FORBIDDEN",
                    "Không được phép khởi tạo lại mật khẩu tài khoản quản trị viên (ADMIN) qua màn hình Quản lý người dùng."
            );
        }
        if (forgotPasswordService == null) {
            throw new ProfileException(
                    "MAIL_NOT_CONFIGURED",
                    "Dịch vụ gửi email khôi phục mật khẩu chưa được khởi tạo trên máy chủ."
            );
        }

        try {
            forgotPasswordService.resetPasswordForAdminTarget(target);
        } catch (ForgotPasswordException ex) {
            throw new ProfileException(ex.errorCode(), ex.getMessage());
        }

        if (authSessionManager != null) {
            authSessionManager.invalidateAllForUser(targetUserId);
        }

        String message = "Đã khởi tạo mật khẩu ngẫu nhiên mới và gửi tới email " + target.email()
                + " cho tài khoản @" + target.username() + " (ID #" + target.id() + ").";
        return new PasswordResetResultDto(target.id(), target.username(), target.fullName(), target.email(), message);
    }

    /**
     * Queries real {@code login_history} records from PostgreSQL for either the system-wide
     * view ({@code targetUserId == null}, Query 3) or a single selected account
     * ({@code targetUserId != null}, Query 2A), preserving chronological sorting
     * ({@code DESC} newest-first or {@code ASC} oldest-first) and optional search/date filters.
     */
    @Transactional(readOnly = true)
    public AdminLoginHistoryResultDto listLoginHistory(
            Long targetUserId,
            String rawSearch,
            String rawFromDate,
            String rawToDate,
            String rawSortOrder
    ) {
        if (targetUserId != null && targetUserId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã tài khoản cần xem lịch sử đăng nhập không hợp lệ.");
        }

        LocalDate fromDate = parseOptionalDate(rawFromDate, "Từ ngày");
        LocalDate toDate = parseOptionalDate(rawToDate, "Đến ngày");
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Lỗi khoảng thời gian: 'Từ ngày' (" + fromDate
                            + ") không được lớn hơn 'Đến ngày' (" + toDate + ")."
            );
        }

        OffsetDateTime startInclusive = fromDate != null
                ? fromDate.atStartOfDay(VN_ZONE).toOffsetDateTime()
                : null;
        OffsetDateTime endExclusive = toDate != null
                ? toDate.plusDays(1).atStartOfDay(VN_ZONE).toOffsetDateTime()
                : null;

        boolean ascending = "ASC".equalsIgnoreCase(rawSortOrder == null ? "" : rawSortOrder.strip());
        String keyword = rawSearch == null ? "" : rawSearch.strip();

        List<AdminLoginHistoryRow> rows = loginHistoryRepository.findAdminLoginHistory(
                targetUserId,
                keyword,
                startInclusive,
                endExclusive,
                ascending
        );
        AdminLoginHistorySummary summary = loginHistoryRepository.fetchSystemSummary();

        List<AdminLoginHistoryItemDto> items = new ArrayList<>(rows.size());
        for (AdminLoginHistoryRow row : rows) {
            items.add(new AdminLoginHistoryItemDto(
                    row.loginId(),
                    row.userId(),
                    row.username(),
                    row.fullName(),
                    row.loginAtVn(),
                    row.logoutAtVn(),
                    row.ipAddress(),
                    row.userSoftDeleted(),
                    buildLoginHistoryNote(row)
            ));
        }

        return new AdminLoginHistoryResultDto(
                List.copyOf(items),
                items.size(),
                summary.totalLogins(),
                summary.uniqueUsers(),
                summary.openSessions()
        );
    }

    /**
     * Lists ONLY actual accepted direct friendships from PostgreSQL {@code friendships}
     * (reusing Query 2B from {@code script/03_admin_queries.sql}) for a selected active user,
     * enriched with live online presence from {@link PresenceService}. Pending or rejected
     * requests in {@code friend_requests} are never returned.
     */
    @Transactional(readOnly = true)
    public List<AdminUserFriendItemDto> listUserFriends(long targetUserId) {
        if (targetUserId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã tài khoản cần xem danh sách bạn bè không hợp lệ.");
        }
        userAccountRepository.findActiveById(targetUserId)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy tài khoản đang hoạt động (ID #" + targetUserId + ")."
                ));

        List<AdminUserFriendRow> rows = adminUserRepository.findAcceptedDirectFriends(targetUserId);
        List<AdminUserFriendItemDto> items = new ArrayList<>(rows.size());
        for (AdminUserFriendRow row : rows) {
            boolean online = presenceService != null && presenceService.isOnlineByUsername(row.friendUsername());
            items.add(new AdminUserFriendItemDto(
                    row.friendUserId(),
                    row.friendUsername(),
                    row.friendFullName(),
                    row.friendEmail(),
                    row.friendLocked(),
                    online,
                    row.friendshipCreatedAtVn()
            ));
        }
        return List.copyOf(items);
    }

    /**
     * Read-only Admin chat-group directory query (Query 4A in {@code script/03_admin_queries.sql}).
     */
    @Transactional(readOnly = true)
    public AdminChatGroupListResultDto listChatGroups(String rawNameFilter, String rawSortBy) {
        String filter = rawNameFilter == null ? "" : rawNameFilter.strip();
        String sortBy = normalizeSortBy(rawSortBy);

        List<AdminChatGroupRow> allGroups = adminChatGroupRepository.findChatGroups("", "CREATED_ASC");
        int systemTotal = allGroups.size();
        int systemEncrypted = 0;
        int systemActiveMemberships = 0;
        for (AdminChatGroupRow row : allGroups) {
            if (row.encrypted()) {
                systemEncrypted++;
            }
            systemActiveMemberships += row.activeMemberCount();
        }
        int systemStandard = systemTotal - systemEncrypted;

        List<AdminChatGroupRow> queried = (filter.isEmpty() && "CREATED_ASC".equals(sortBy))
                ? allGroups
                : adminChatGroupRepository.findChatGroups(filter, sortBy);

        List<AdminChatGroupItemDto> items = new ArrayList<>(queried.size());
        for (AdminChatGroupRow row : queried) {
            items.add(new AdminChatGroupItemDto(
                    row.groupId(),
                    row.groupName(),
                    row.creatorUserId(),
                    row.creatorUsername(),
                    row.creatorFullName(),
                    row.encrypted(),
                    row.activeMemberCount(),
                    row.activeAdminCount(),
                    row.departedMemberCount(),
                    row.createdAtVn()
            ));
        }

        return new AdminChatGroupListResultDto(
                List.copyOf(items),
                items.size(),
                systemTotal,
                systemEncrypted,
                systemStandard,
                systemActiveMemberships
        );
    }

    /**
     * Read-only inspection of current members (Query 4B) or current group admins (Query 4C)
     * for a selected chat group, enriched with live server presence.
     */
    @Transactional(readOnly = true)
    public List<AdminGroupMemberItemDto> listGroupMembers(long groupId, boolean adminsOnly) {
        if (groupId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã nhóm chat không hợp lệ.");
        }
        if (!adminChatGroupRepository.existsGroup(groupId)) {
            throw new ProfileException("NOT_FOUND", "Không tìm thấy nhóm chat (ID #" + groupId + ").");
        }
        List<AdminGroupMemberRow> rows = adminChatGroupRepository.findCurrentGroupMembers(groupId, adminsOnly);
        List<AdminGroupMemberItemDto> items = new ArrayList<>(rows.size());
        for (AdminGroupMemberRow row : rows) {
            boolean online = presenceService != null && presenceService.isOnlineByUsername(row.username());
            items.add(new AdminGroupMemberItemDto(
                    row.groupId(),
                    row.userId(),
                    row.username(),
                    row.fullName(),
                    row.email(),
                    row.groupRole(),
                    row.systemRole(),
                    row.accountLocked(),
                    online,
                    row.joinedAtVn()
            ));
        }
        return List.copyOf(items);
    }

    /**
     * Admin new-registrations report query (Query 6 in {@code script/03_admin_queries.sql}).
     * Retains soft-deleted {@code USER} accounts per Rule 8, enforces {@code YYYY-MM-DD}
     * date-range bounds in {@code Asia/Ho_Chi_Minh}, filters by full name or username,
     * and preserves sorting by creation time or Vietnamese alphabetical full name.
     */
    @Transactional(readOnly = true)
    public AdminNewRegistrationsResultDto listNewRegistrations(
            String rawFromDate,
            String rawToDate,
            String rawNameFilter,
            String rawSortBy
    ) {
        LocalDate fromDate = parseOptionalDate(rawFromDate, "Từ ngày");
        LocalDate toDate = parseOptionalDate(rawToDate, "Đến ngày");
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Lỗi khoảng thời gian: 'Từ ngày' (" + fromDate
                            + ") không được lớn hơn 'Đến ngày' (" + toDate + ")."
            );
        }

        String nameFilter = rawNameFilter == null ? "" : rawNameFilter.strip();
        String sortBy = normalizeNewRegistrationSortBy(rawSortBy);

        List<AdminNewRegistrationRow> rows = adminUserRepository.findNewRegistrations(
                fromDate,
                toDate,
                nameFilter,
                sortBy
        );
        int systemTotal = adminUserRepository.countAllUserRegistrations();

        List<AdminNewRegistrationItemDto> items = new ArrayList<>(rows.size());
        int activeCount = 0;
        int softDeletedCount = 0;
        for (AdminNewRegistrationRow row : rows) {
            if (row.softDeleted()) {
                softDeletedCount++;
            } else if (!row.locked()) {
                activeCount++;
            }
            items.add(new AdminNewRegistrationItemDto(
                    row.userId(),
                    row.username(),
                    row.fullName(),
                    row.email(),
                    row.gender(),
                    row.role(),
                    row.createdAtVn(),
                    row.locked(),
                    row.softDeleted()
            ));
        }

        if ("NAME_ASC".equals(sortBy) || "NAME_DESC".equals(sortBy)) {
            Collator viCollator = Collator.getInstance(Locale.of("vi", "VN"));
            boolean ascending = "NAME_ASC".equals(sortBy);
            items.sort((a, b) -> {
                int cmp = ascending
                        ? viCollator.compare(a.fullName(), b.fullName())
                        : viCollator.compare(b.fullName(), a.fullName());
                return cmp != 0 ? cmp : Long.compare(a.userId(), b.userId());
            });
        }

        return new AdminNewRegistrationsResultDto(
                List.copyOf(items),
                items.size(),
                systemTotal,
                activeCount,
                softDeletedCount
        );
    }

    /**
     * Annual Registration Chart query (Query 7 in {@code script/03_admin_queries.sql}).
     * Always returns all 12 calendar months (1..12) for {@code year}, including zero-count months.
     */
    @Transactional(readOnly = true)
    public YearlyRegistrationChartResultDto getYearlyRegistrationChart(int year) {
        if (year < 1970 || year > 2100) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Năm thống kê không hợp lệ (" + year + "). Vui lòng chọn năm trong khoảng 1970–2100."
            );
        }

        List<MonthlyCountRow> rows = adminUserRepository.findMonthlyRegistrationsForYear(year);
        int[] countsByMonth = new int[12];
        if (rows != null) {
            for (MonthlyCountRow row : rows) {
                if (row.month() >= 1 && row.month() <= 12) {
                    countsByMonth[row.month() - 1] = Math.max(0, row.count());
                }
            }
        }

        List<MonthlyRegistrationPointDto> points = new ArrayList<>(12);
        int total = 0;
        int peak = 0;
        int activeMonths = 0;
        int zeroMonths = 0;
        for (int i = 0; i < 12; i++) {
            int c = countsByMonth[i];
            points.add(new MonthlyRegistrationPointDto(i + 1, c));
            total += c;
            if (c > peak) {
                peak = c;
            }
            if (c > 0) {
                activeMonths++;
            } else {
                zeroMonths++;
            }
        }

        return new YearlyRegistrationChartResultDto(
                year,
                List.copyOf(points),
                total,
                peak,
                activeMonths,
                zeroMonths
        );
    }

    /**
     * Annual Activity Chart query (Query 10 in {@code script/03_admin_queries.sql}).
     * Counts {@code COUNT(DISTINCT aoe.user_id)} from {@code app_open_events} per calendar month
     * in {@code Asia/Ho_Chi_Minh} and always returns all 12 calendar months (1..12) for {@code year},
     * including zero-count months and empty years.
     */
    @Transactional(readOnly = true)
    public YearlyActivityChartResultDto getYearlyActivityChart(int year) {
        if (year < 1970 || year > 2100) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Năm thống kê không hợp lệ (" + year + "). Vui lòng chọn năm trong khoảng 1970–2100."
            );
        }

        List<MonthlyCountRow> rows = adminUserRepository.findMonthlyDistinctAppOpeningUsersForYear(year);
        int[] countsByMonth = new int[12];
        if (rows != null) {
            for (MonthlyCountRow row : rows) {
                if (row.month() >= 1 && row.month() <= 12) {
                    countsByMonth[row.month() - 1] = Math.max(0, row.count());
                }
            }
        }

        List<MonthlyActivityPointDto> points = new ArrayList<>(12);
        int sumUserMonths = 0;
        int peak = 0;
        int activeMonths = 0;
        int zeroMonths = 0;
        for (int i = 0; i < 12; i++) {
            int c = countsByMonth[i];
            points.add(new MonthlyActivityPointDto(i + 1, c));
            sumUserMonths += c;
            if (c > peak) {
                peak = c;
            }
            if (c > 0) {
                activeMonths++;
            } else {
                zeroMonths++;
            }
        }

        return new YearlyActivityChartResultDto(
                year,
                List.copyOf(points),
                sumUserMonths,
                peak,
                activeMonths,
                zeroMonths
        );
    }

    /**
     * Admin Friendship Statistics query (Query 8 in {@code script/03_admin_queries.sql}).
     * Counts accepted direct friends (1-hop) and distinct 1-or-2-hop friends excluding self,
     * duplicates, and soft-deleted accounts/paths, preserving name filter, comparison filter
     * ({@code ALL} | {@code EQ} | {@code LT} | {@code GT}), and Vietnamese name / creation-date sorting.
     */
    @Transactional(readOnly = true)
    public AdminFriendStatsResultDto listFriendStatistics(
            String rawNameFilter,
            String rawComparisonOp,
            Integer comparisonVal,
            String rawSortBy
    ) {
        String op = normalizeComparisonOp(rawComparisonOp, comparisonVal);
        if (!"ALL".equals(op)) {
            if (comparisonVal == null || comparisonVal < 0) {
                throw new ProfileException(
                        "VALIDATION_ERROR",
                        "Lỗi bộ lọc số lượng bạn trực tiếp: Giá trị phải là số nguyên không âm (>= 0)."
                );
            }
        }

        String nameFilter = rawNameFilter == null ? "" : rawNameFilter.strip();
        String sortBy = normalizeSortBy(rawSortBy);

        List<AdminFriendStatRow> rows = adminUserRepository.findFriendStatistics(
                nameFilter,
                op,
                comparisonVal,
                sortBy
        );
        AdminFriendStatsSummaryRow summary = adminUserRepository.fetchFriendStatisticsSummary();

        List<AdminFriendStatItemDto> items = new ArrayList<>(rows.size());
        for (AdminFriendStatRow row : rows) {
            items.add(new AdminFriendStatItemDto(
                    row.userId(),
                    row.username(),
                    row.fullName(),
                    row.createdAtVn(),
                    row.locked(),
                    row.directFriendsCount(),
                    row.distinctFriendsWithFofCount(),
                    row.reachableUsernamesSummary()
            ));
        }

        if ("NAME_ASC".equals(sortBy) || "NAME_DESC".equals(sortBy)) {
            Collator viCollator = Collator.getInstance(Locale.of("vi", "VN"));
            boolean ascending = "NAME_ASC".equals(sortBy);
            items.sort((a, b) -> {
                int cmp = ascending
                        ? viCollator.compare(a.fullName(), b.fullName())
                        : viCollator.compare(b.fullName(), a.fullName());
                return cmp != 0 ? cmp : Long.compare(a.userId(), b.userId());
            });
        }

        return new AdminFriendStatsResultDto(
                List.copyOf(items),
                items.size(),
                summary != null ? summary.totalActiveUsers() : items.size(),
                summary != null ? summary.usersWithDirectFriends() : 0,
                summary != null ? summary.maxDirectFriends() : 0,
                summary != null ? summary.maxFofFriends() : 0
        );
    }

    /**
     * Admin Active Users &amp; 3 Independent Activity Metrics query (Query 9A in
     * {@code script/03_admin_queries.sql}).
     * Evaluates app openings, distinct direct-message recipients, and distinct groups messaged
     * inside {@code [rawFromDate, rawToDate]} in {@code Asia/Ho_Chi_Minh}, preserving name filter,
     * concrete metric comparison filter ({@code APP_OPENS} | {@code DIRECT_RECIPIENTS} |
     * {@code GROUPS_MESSAGED} with {@code ALL} | {@code EQ} | {@code LT} | {@code GT}),
     * and creation-date or Vietnamese full-name sorting.
     */
    @Transactional(readOnly = true)
    public AdminUserActivityResultDto listUserActivity(
            String rawFromDate,
            String rawToDate,
            String rawNameFilter,
            String rawFilterMetric,
            String rawComparisonOp,
            Integer comparisonVal,
            String rawSortBy
    ) {
        LocalDate fromDate = parseOptionalDate(rawFromDate, "Từ ngày");
        LocalDate toDate = parseOptionalDate(rawToDate, "Đến ngày");
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Lỗi khoảng thời gian: 'Từ ngày' (" + fromDate + ") không được lớn hơn 'Đến ngày' (" + toDate + ")."
            );
        }

        String filterMetric = normalizeActivityMetric(rawFilterMetric);
        String op = normalizeComparisonOp(rawComparisonOp, comparisonVal);
        if (!"ALL".equals(op)) {
            if (comparisonVal == null || comparisonVal < 0) {
                throw new ProfileException(
                        "VALIDATION_ERROR",
                        "Lỗi bộ lọc chỉ số hoạt động: Giá trị so sánh không được là số âm (" + comparisonVal + ")."
                );
            }
        }

        String nameFilter = rawNameFilter == null ? "" : rawNameFilter.strip();
        String sortBy = normalizeSortBy(rawSortBy);

        List<AdminUserActivityRow> rows = adminUserRepository.findUserActivityMetrics(
                fromDate,
                toDate,
                nameFilter,
                filterMetric,
                op,
                comparisonVal,
                sortBy
        );
        int totalActiveInPeriod = adminUserRepository.countActiveUsersInPeriod(fromDate, toDate);

        List<AdminUserActivityItemDto> items = new ArrayList<>(rows.size());
        int sumAppOpens = 0;
        int sumDirectRecipients = 0;
        int sumGroupsMessaged = 0;
        for (AdminUserActivityRow row : rows) {
            sumAppOpens += row.appOpenCount();
            sumDirectRecipients += row.distinctDirectRecipientsCount();
            sumGroupsMessaged += row.distinctGroupsMessagedCount();
            items.add(new AdminUserActivityItemDto(
                    row.userId(),
                    row.username(),
                    row.fullName(),
                    row.createdAtVn(),
                    row.locked(),
                    row.softDeleted(),
                    row.appOpenCount(),
                    row.distinctDirectRecipientsCount(),
                    row.distinctGroupsMessagedCount()
            ));
        }

        if ("NAME_ASC".equals(sortBy) || "NAME_DESC".equals(sortBy)) {
            Collator viCollator = Collator.getInstance(Locale.of("vi", "VN"));
            boolean ascending = "NAME_ASC".equals(sortBy);
            items.sort((a, b) -> {
                int cmp = ascending
                        ? viCollator.compare(a.fullName(), b.fullName())
                        : viCollator.compare(b.fullName(), a.fullName());
                return cmp != 0 ? cmp : Long.compare(a.userId(), b.userId());
            });
        }

        return new AdminUserActivityResultDto(
                List.copyOf(items),
                items.size(),
                Math.max(totalActiveInPeriod, items.size()),
                sumAppOpens,
                sumDirectRecipients,
                sumGroupsMessaged
        );
    }

    private static String normalizeActivityMetric(String rawMetric) {
        if (rawMetric == null || rawMetric.isBlank()) {
            return "APP_OPENS";
        }
        String trimmed = rawMetric.strip();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "APP_OPENS", "SỐ LẦN MỞ ỨNG DỤNG" -> "APP_OPENS";
            case "DIRECT_RECIPIENTS", "PEOPLE_CHATTED", "SỐ NGƯỜI ĐÃ CHAT" -> "DIRECT_RECIPIENTS";
            case "GROUPS_MESSAGED", "GROUPS_CHATTED", "SỐ NHÓM ĐÃ CHAT" -> "GROUPS_MESSAGED";
            default -> throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Chỉ số hoạt động không hợp lệ: \"" + trimmed
                            + "\". Chỉ hỗ trợ 3 chỉ số: Số lần mở ứng dụng, Số người đã chat, Số nhóm đã chat."
            );
        };
    }

    private static String normalizeComparisonOp(String rawOp, Integer comparisonVal) {
        if (comparisonVal == null) {
            return "ALL";
        }
        if (rawOp == null || rawOp.isBlank()) {
            return "ALL";
        }
        String trimmed = rawOp.strip().toUpperCase(Locale.ROOT);
        return switch (trimmed) {
            case "ALL" -> "ALL";
            case "EQ", "=" -> "EQ";
            case "LT", "<" -> "LT";
            case "GT", ">" -> "GT";
            default -> throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Toán tử so sánh số bạn trực tiếp không hợp lệ: " + rawOp + " (chỉ hỗ trợ =, <, >)."
            );
        };
    }

    private static LocalDate parseOptionalDate(String raw, String fieldLabel) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.strip();
        try {
            return LocalDate.parse(trimmed);
        } catch (DateTimeParseException ex) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Lỗi khoảng thời gian: '" + fieldLabel + "' (\"" + trimmed
                            + "\") không đúng định dạng YYYY-MM-DD (ví dụ: 2026-03-01)."
            );
        }
    }

    private static String buildLoginHistoryNote(AdminLoginHistoryRow row) {
        if (row.userSoftDeleted()) {
            return "Tài khoản đã xóa mềm (giữ lịch sử)";
        }
        if ("ADMIN".equalsIgnoreCase(row.role())) {
            return "Phiên quản trị viên (ADMIN)";
        }
        return row.logoutAtVn() == null ? "Phiên xác thực đang mở" : "Phiên xác thực đã kết thúc";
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

    private static String normalizeNewRegistrationSortBy(String raw) {
        if (raw == null || raw.isBlank()) {
            return "CREATED_ASC";
        }
        String upper = raw.strip().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "NAME_ASC" -> "NAME_ASC";
            case "NAME_DESC" -> "NAME_DESC";
            case "EMAIL_ASC" -> "EMAIL_ASC";
            case "EMAIL_DESC" -> "EMAIL_DESC";
            case "CREATED_DESC" -> "CREATED_DESC";
            default -> "CREATED_ASC";
        };
    }
}
