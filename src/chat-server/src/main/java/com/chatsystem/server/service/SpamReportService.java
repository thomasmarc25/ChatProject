package com.chatsystem.server.service;

import com.chatsystem.server.repository.SpamReportRepository;
import com.chatsystem.server.repository.SpamReportRepository.AdminSpamReportRow;
import com.chatsystem.server.repository.SpamReportRepository.AdminSpamReportSummaryRow;
import com.chatsystem.server.repository.SpamReportRepository.InsertedSpamReportRow;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Persists user-submitted spam reports into PostgreSQL {@code spam_reports}.
 * Always derives {@code reporter_id} from the authenticated server session,
 * validates the reported user, prevents self-reports ({@code chk_spam_reports_no_self}),
 * validates non-empty {@code reason} ({@code chk_spam_reports_reason_nonempty}),
 * and validates optional {@code direct_message_id} ownership.
 */
@Service
public class SpamReportService {

    public static final int MAX_REASON_LENGTH = 500;
    public static final int MAX_SNAPSHOT_LENGTH = 2000;

    public record SpamReportDto(
            long id,
            long reporterId,
            String reporterUsername,
            String reporterFullName,
            long reportedUserId,
            String reportedUsername,
            String reportedFullName,
            Long directMessageId,
            String reason,
            String messageSnapshot,
            String status,
            String createdAt
    ) {
    }

    public record AdminSpamReportItemDto(
            long reportId,
            String createdAtVn,
            long reporterUserId,
            String reporterUsername,
            String reporterFullName,
            long reportedUserId,
            String reportedUsername,
            String reportedFullName,
            boolean reportedUserLocked,
            boolean reportedUserSoftDeleted,
            Long directMessageId,
            String messageSentAtVn,
            String reason,
            String messageSnapshot,
            String status,
            String resolvedByUsername,
            String resolvedAtVn
    ) {
    }

    public record AdminSpamReportListResultDto(
            List<AdminSpamReportItemDto> reports,
            int totalMatched,
            int systemTotalReports,
            int systemPendingReports,
            int systemResolvedReports,
            int systemLockedReportedUsers
    ) {
    }

    private final SpamReportRepository spamReportRepository;
    private final UserAccountRepository userAccountRepository;

    public SpamReportService(
            SpamReportRepository spamReportRepository,
            UserAccountRepository userAccountRepository
    ) {
        this.spamReportRepository = spamReportRepository;
        this.userAccountRepository = userAccountRepository;
    }

    @Transactional
    public SpamReportDto submitReport(
            long authenticatedReporterId,
            String rawReportedUsername,
            Long rawReportedUserId,
            Long directMessageId,
            String rawReason,
            String rawMessageSnapshot
    ) {
        if (authenticatedReporterId <= 0) {
            throw new ProfileException("UNAUTHENTICATED", "Phiên đăng nhập không hợp lệ để gửi báo cáo spam.");
        }

        AuthUserRecord reporter = userAccountRepository.findActiveById(authenticatedReporterId)
                .orElseThrow(() -> new ProfileException(
                        "UNAUTHENTICATED",
                        "Tài khoản người báo cáo không còn hoạt động."
                ));

        AuthUserRecord reported = resolveReportedUser(rawReportedUsername, rawReportedUserId);

        if (reporter.id() == reported.id()) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Không thể tự báo cáo spam chính tài khoản của bạn."
            );
        }

        String reason = rawReason == null ? "" : rawReason.strip();
        if (reason.isEmpty()) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Vui lòng chọn hoặc nhập lý do báo cáo spam."
            );
        }
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Lý do báo cáo spam không được vượt quá " + MAX_REASON_LENGTH + " ký tự."
            );
        }

        String snapshot = (rawMessageSnapshot == null || rawMessageSnapshot.isBlank())
                ? null
                : rawMessageSnapshot.strip();
        if (snapshot != null && snapshot.length() > MAX_SNAPSHOT_LENGTH) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Bản chụp/mô tả tin nhắn không được vượt quá " + MAX_SNAPSHOT_LENGTH + " ký tự."
            );
        }

        if (directMessageId != null) {
            if (directMessageId <= 0) {
                throw new ProfileException("VALIDATION_ERROR", "Mã tin nhắn đính kèm không hợp lệ.");
            }
            String messageContent = spamReportRepository
                    .findDirectMessageContentBetween(directMessageId, reporter.id(), reported.id())
                    .orElseThrow(() -> new ProfileException(
                            "VALIDATION_ERROR",
                            "Tin nhắn đính kèm không tồn tại trong cuộc trò chuyện giữa hai tài khoản."
                    ));
            if (snapshot == null && messageContent != null && !messageContent.isBlank()) {
                snapshot = messageContent.length() > MAX_SNAPSHOT_LENGTH
                        ? messageContent.substring(0, MAX_SNAPSHOT_LENGTH)
                        : messageContent;
            }
        }

        InsertedSpamReportRow inserted = spamReportRepository.insertSpamReport(
                reporter.id(),
                reported.id(),
                directMessageId,
                reason,
                snapshot
        );

        return new SpamReportDto(
                inserted.id(),
                reporter.id(),
                reporter.username(),
                reporter.fullName(),
                reported.id(),
                reported.username(),
                reported.fullName(),
                inserted.directMessageId(),
                inserted.reason(),
                inserted.messageSnapshot(),
                inserted.status(),
                inserted.createdAt()
        );
    }

    private AuthUserRecord resolveReportedUser(String rawReportedUsername, Long rawReportedUserId) {
        if (rawReportedUserId != null) {
            if (rawReportedUserId <= 0) {
                throw new ProfileException("VALIDATION_ERROR", "Mã tài khoản bị báo cáo không hợp lệ.");
            }
            return userAccountRepository.findActiveById(rawReportedUserId)
                    .orElseThrow(() -> new ProfileException(
                            "NOT_FOUND",
                            "Không tìm thấy tài khoản bị báo cáo (ID #" + rawReportedUserId + ")."
                    ));
        }
        String username = rawReportedUsername == null ? "" : rawReportedUsername.strip().replace("@", "");
        if (username.isEmpty()) {
            throw new ProfileException("VALIDATION_ERROR", "Vui lòng chọn tài khoản bị báo cáo spam.");
        }
        return userAccountRepository.findActiveByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy tài khoản @" + username + " để gửi báo cáo spam."
                ));
    }

    /**
     * Admin-only read-only listing of persisted {@code spam_reports} (Query 5 in {@code script/03_admin_queries.sql}),
     * supporting optional Vietnam date range {@code [fromDate, toDate]}, reported-username substring filter,
     * and sorting ({@code TIME_DESC} | {@code TIME_ASC} | {@code USERNAME_ASC} | {@code USERNAME_DESC}).
     */
    @Transactional(readOnly = true)
    public AdminSpamReportListResultDto listAdminSpamReports(
            String rawFromDate,
            String rawToDate,
            String rawReportedUsername,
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

        String reportedFilter = rawReportedUsername == null
                ? ""
                : rawReportedUsername.strip().replace("@", "");
        String sortBy = normalizeAdminSortBy(rawSortBy);

        List<AdminSpamReportRow> rows = spamReportRepository.findAdminSpamReports(
                fromDate,
                toDate,
                reportedFilter,
                sortBy
        );
        AdminSpamReportSummaryRow summary = spamReportRepository.fetchAdminSpamReportSummary();

        List<AdminSpamReportItemDto> items = new ArrayList<>(rows.size());
        for (AdminSpamReportRow row : rows) {
            items.add(toAdminItemDto(row));
        }

        return new AdminSpamReportListResultDto(
                List.copyOf(items),
                items.size(),
                summary != null ? summary.totalReports() : items.size(),
                summary != null ? summary.pendingReports() : 0,
                summary != null ? summary.resolvedReports() : 0,
                summary != null ? summary.lockedReportedUsers() : 0
        );
    }

    /**
     * Admin-only read-only detail lookup of a single persisted {@code spam_reports} record by ID.
     */
    @Transactional(readOnly = true)
    public AdminSpamReportItemDto getAdminSpamReportDetail(long reportId) {
        if (reportId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã báo cáo spam không hợp lệ.");
        }
        AdminSpamReportRow row = spamReportRepository.findAdminSpamReportById(reportId)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy báo cáo spam #" + reportId + "."
                ));
        return toAdminItemDto(row);
    }

    private static AdminSpamReportItemDto toAdminItemDto(AdminSpamReportRow row) {
        return new AdminSpamReportItemDto(
                row.reportId(),
                row.createdAtVn(),
                row.reporterUserId(),
                row.reporterUsername(),
                row.reporterFullName(),
                row.reportedUserId(),
                row.reportedUsername(),
                row.reportedFullName(),
                row.reportedUserLocked(),
                row.reportedUserSoftDeleted(),
                row.directMessageId(),
                row.messageSentAtVn(),
                row.reason(),
                row.messageSnapshot(),
                row.status(),
                row.resolvedByUsername(),
                row.resolvedAtVn()
        );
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

    private static String normalizeAdminSortBy(String raw) {
        if (raw == null || raw.isBlank()) {
            return "TIME_DESC";
        }
        String upper = raw.strip().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "TIME_ASC" -> "TIME_ASC";
            case "USERNAME_ASC" -> "USERNAME_ASC";
            case "USERNAME_DESC" -> "USERNAME_DESC";
            default -> "TIME_DESC";
        };
    }
}
