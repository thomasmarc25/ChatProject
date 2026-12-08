package com.chatsystem.server.service;

import com.chatsystem.server.repository.SpamReportRepository;
import com.chatsystem.server.repository.SpamReportRepository.InsertedSpamReportRow;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
}
