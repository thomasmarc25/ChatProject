package com.chatsystem.server.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * PostgreSQL data-access layer for {@code spam_reports} in {@code script/01_schema.sql}
 * and Admin Query 5 in {@code script/03_admin_queries.sql}.
 * Uses PostgreSQL server timestamps ({@code now()}) and enforces {@code status = 'PENDING'}
 * with {@code resolved_by IS NULL} and {@code resolved_at IS NULL} on initial submission.
 */
@Repository
public class SpamReportRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter LOCAL_VN_ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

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

    public record AdminSpamReportRow(
            long reportId,
            String createdAtVn,
            long reporterUserId,
            String reporterUsername,
            String reporterFullName,
            String reporterEmail,
            long reportedUserId,
            String reportedUsername,
            String reportedFullName,
            String reportedEmail,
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
        public AdminSpamReportRow(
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
            this(
                    reportId, createdAtVn,
                    reporterUserId, reporterUsername, reporterFullName, "",
                    reportedUserId, reportedUsername, reportedFullName, "",
                    reportedUserLocked, reportedUserSoftDeleted,
                    directMessageId, messageSentAtVn, reason, messageSnapshot,
                    status, resolvedByUsername, resolvedAtVn
            );
        }
    }

    public record AdminSpamReportSummaryRow(
            int totalReports,
            int pendingReports,
            int resolvedReports,
            int lockedReportedUsers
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

    /**
     * Admin Query 5 ({@code script/03_admin_queries.sql}):
     * Lists persisted {@code spam_reports} filtered by optional Vietnam calendar date range
     * {@code [fromDate, toDate]} (inclusive) and optional reported-username substring,
     * sorted by {@code TIME_DESC} | {@code TIME_ASC} | {@code USERNAME_ASC} | {@code USERNAME_DESC}.
     */
    public List<AdminSpamReportRow> findAdminSpamReports(
            LocalDate fromDate,
            LocalDate toDate,
            String reportedUsernameFilter,
            String sortBy
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT
                    sr.id AS report_id,
                    sr.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS reported_at_vn,
                    reporter.id AS reporter_user_id,
                    reporter.username AS reporter_username,
                    reporter.full_name AS reporter_full_name,
                    reporter.email AS reporter_email,
                    reported.id AS reported_user_id,
                    reported.username AS reported_username,
                    reported.full_name AS reported_full_name,
                    reported.email AS reported_email,
                    reported.is_locked AS reported_user_is_locked,
                    (reported.deleted_at IS NOT NULL) AS reported_user_soft_deleted,
                    sr.direct_message_id,
                    dm.sent_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS message_sent_at_vn,
                    sr.reason,
                    sr.message_snapshot,
                    sr.status,
                    resolver.username AS resolved_by_username,
                    sr.resolved_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS resolved_at_vn
                FROM spam_reports sr
                JOIN users reporter ON reporter.id = sr.reporter_id
                JOIN users reported ON reported.id = sr.reported_user_id
                LEFT JOIN users resolver ON resolver.id = sr.resolved_by
                LEFT JOIN direct_messages dm ON dm.id = sr.direct_message_id
                WHERE 1 = 1
                """);

        List<Object> params = new ArrayList<>();
        if (fromDate != null) {
            sql.append(" AND sr.created_at >= ?");
            params.add(fromDate.atStartOfDay(VN_ZONE).toOffsetDateTime());
        }
        if (toDate != null) {
            sql.append(" AND sr.created_at < ?");
            params.add(toDate.plusDays(1).atStartOfDay(VN_ZONE).toOffsetDateTime());
        }
        if (reportedUsernameFilter != null && !reportedUsernameFilter.isBlank()) {
            String trimmed = reportedUsernameFilter.strip();
            sql.append(" AND (reported.username ILIKE '%' || ? || '%' OR reported.email ILIKE '%' || ? || '%')");
            params.add(trimmed);
            params.add(trimmed);
        }

        String normalizedSort = sortBy == null ? "TIME_DESC" : sortBy;
        sql.append(switch (normalizedSort) {
            case "TIME_ASC" -> " ORDER BY sr.created_at ASC, sr.id ASC";
            case "USERNAME_ASC" -> " ORDER BY LOWER(reported.username) ASC, sr.created_at DESC, sr.id DESC";
            case "USERNAME_DESC" -> " ORDER BY LOWER(reported.username) DESC, sr.created_at DESC, sr.id DESC";
            default -> " ORDER BY sr.created_at DESC, sr.id DESC";
        });

        return jdbcTemplate.query(sql.toString(), this::mapAdminSpamReportRow, params.toArray());
    }

    /**
     * Fetches one persisted spam report by its primary key {@code spam_reports.id}.
     */
    public Optional<AdminSpamReportRow> findAdminSpamReportById(long reportId) {
        List<AdminSpamReportRow> rows = jdbcTemplate.query(
                """
                SELECT
                    sr.id AS report_id,
                    sr.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS reported_at_vn,
                    reporter.id AS reporter_user_id,
                    reporter.username AS reporter_username,
                    reporter.full_name AS reporter_full_name,
                    reporter.email AS reporter_email,
                    reported.id AS reported_user_id,
                    reported.username AS reported_username,
                    reported.full_name AS reported_full_name,
                    reported.email AS reported_email,
                    reported.is_locked AS reported_user_is_locked,
                    (reported.deleted_at IS NOT NULL) AS reported_user_soft_deleted,
                    sr.direct_message_id,
                    dm.sent_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS message_sent_at_vn,
                    sr.reason,
                    sr.message_snapshot,
                    sr.status,
                    resolver.username AS resolved_by_username,
                    sr.resolved_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS resolved_at_vn
                FROM spam_reports sr
                JOIN users reporter ON reporter.id = sr.reporter_id
                JOIN users reported ON reported.id = sr.reported_user_id
                LEFT JOIN users resolver ON resolver.id = sr.resolved_by
                LEFT JOIN direct_messages dm ON dm.id = sr.direct_message_id
                WHERE sr.id = ?
                """,
                this::mapAdminSpamReportRow,
                reportId
        );
        return rows.stream().findFirst();
    }

    /**
     * Marks a {@code spam_reports} row as {@code RESOLVED} with the acting administrator's ID
     * and PostgreSQL server timestamp {@code GREATEST(created_at, now())}, satisfying
     * {@code chk_spam_reports_resolution_consistency}.
     */
    public boolean markSpamReportResolved(long reportId, long resolvedByAdminId) {
        int updated = jdbcTemplate.update(
                """
                UPDATE spam_reports
                SET status = 'RESOLVED',
                    resolved_by = ?,
                    resolved_at = GREATEST(created_at, now())
                WHERE id = ?
                """,
                resolvedByAdminId,
                reportId
        );
        return updated > 0;
    }

    /**
     * System-wide counts across all persisted {@code spam_reports} for the Admin summary cards.
     */
    public AdminSpamReportSummaryRow fetchAdminSpamReportSummary() {
        return jdbcTemplate.queryForObject(
                """
                SELECT
                    COUNT(*)::INT AS total_reports,
                    COUNT(*) FILTER (WHERE sr.status = 'PENDING')::INT AS pending_reports,
                    COUNT(*) FILTER (WHERE sr.status = 'RESOLVED')::INT AS resolved_reports,
                    COUNT(DISTINCT sr.reported_user_id) FILTER (WHERE reported.is_locked = TRUE)::INT AS locked_reported_users
                FROM spam_reports sr
                JOIN users reported ON reported.id = sr.reported_user_id
                """,
                (rs, rowNum) -> new AdminSpamReportSummaryRow(
                        rs.getInt("total_reports"),
                        rs.getInt("pending_reports"),
                        rs.getInt("resolved_reports"),
                        rs.getInt("locked_reported_users")
                )
        );
    }

    private AdminSpamReportRow mapAdminSpamReportRow(ResultSet rs, int rowNum) throws SQLException {
        long dmIdRaw = rs.getLong("direct_message_id");
        Long dmId = rs.wasNull() ? null : dmIdRaw;
        return new AdminSpamReportRow(
                rs.getLong("report_id"),
                formatLocalVn(rs.getObject("reported_at_vn", LocalDateTime.class), rs.getTimestamp("reported_at_vn")),
                rs.getLong("reporter_user_id"),
                rs.getString("reporter_username"),
                rs.getString("reporter_full_name"),
                rs.getString("reporter_email"),
                rs.getLong("reported_user_id"),
                rs.getString("reported_username"),
                rs.getString("reported_full_name"),
                rs.getString("reported_email"),
                rs.getBoolean("reported_user_is_locked"),
                rs.getBoolean("reported_user_soft_deleted"),
                dmId,
                formatNullableLocalVn(rs.getObject("message_sent_at_vn", LocalDateTime.class), rs.getTimestamp("message_sent_at_vn")),
                rs.getString("reason"),
                rs.getString("message_snapshot"),
                rs.getString("status"),
                rs.getString("resolved_by_username"),
                formatNullableLocalVn(rs.getObject("resolved_at_vn", LocalDateTime.class), rs.getTimestamp("resolved_at_vn"))
        );
    }

    private static String formatLocalVn(LocalDateTime ldt, Timestamp fallback) {
        if (ldt != null) {
            return ldt.format(LOCAL_VN_ISO);
        }
        return fallback != null ? fallback.toLocalDateTime().format(LOCAL_VN_ISO) : null;
    }

    private static String formatNullableLocalVn(LocalDateTime ldt, Timestamp fallback) {
        if (ldt != null) {
            return ldt.format(LOCAL_VN_ISO);
        }
        return fallback != null ? fallback.toLocalDateTime().format(LOCAL_VN_ISO) : null;
    }

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
