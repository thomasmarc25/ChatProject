package com.chatsystem.server.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

/**
 * PostgreSQL data-access layer for {@code spam_reports} in {@code script/01_schema.sql}.
 * Uses PostgreSQL server timestamps ({@code now()}) and enforces {@code status = 'PENDING'}
 * with {@code resolved_by IS NULL} and {@code resolved_at IS NULL} on initial submission.
 */
@Repository
public class SpamReportRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record InsertedSpamReportRow(
            long id,
            long reporterId,
            long reportedUserId,
            Long directMessageId,
            String reason,
            String messageSnapshot,
            String status,
            String createdAt
    ) {
    }

    private final JdbcTemplate jdbcTemplate;

    public SpamReportRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public InsertedSpamReportRow insertSpamReport(
            long reporterId,
            long reportedUserId,
            Long directMessageId,
            String reason,
            String messageSnapshot
    ) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO spam_reports (
                    reporter_id,
                    reported_user_id,
                    direct_message_id,
                    reason,
                    message_snapshot,
                    status
                )
                VALUES (?, ?, ?, ?, ?, 'PENDING')
                RETURNING id, reporter_id, reported_user_id, direct_message_id, reason, message_snapshot, status, created_at
                """,
                (rs, rowNum) -> {
                    long dmIdRaw = rs.getLong("direct_message_id");
                    Long dmId = rs.wasNull() ? null : dmIdRaw;
                    return new InsertedSpamReportRow(
                            rs.getLong("id"),
                            rs.getLong("reporter_id"),
                            rs.getLong("reported_user_id"),
                            dmId,
                            rs.getString("reason"),
                            rs.getString("message_snapshot"),
                            rs.getString("status"),
                            formatTimestamp(rs.getObject("created_at", OffsetDateTime.class), rs.getTimestamp("created_at"))
                    );
                },
                reporterId,
                reportedUserId,
                new SqlParameterValue(Types.BIGINT, directMessageId),
                reason,
                new SqlParameterValue(Types.VARCHAR, messageSnapshot)
        );
    }

    /**
     * Checks that a referenced {@code direct_messages.id} exists and belongs to the conversation
     * between {@code userAId} and {@code userBId}, returning its text content if valid.
     */
    public Optional<String> findDirectMessageContentBetween(long messageId, long userAId, long userBId) {
        List<String> rows = jdbcTemplate.query(
                """
                SELECT content
                FROM direct_messages
                WHERE id = ?
                  AND (
                      (sender_id = ? AND receiver_id = ?)
                      OR
                      (sender_id = ? AND receiver_id = ?)
                  )
                """,
                (rs, rowNum) -> rs.getString("content"),
                messageId,
                userAId,
                userBId,
                userBId,
                userAId
        );
        return rows.stream().findFirst();
    }

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
