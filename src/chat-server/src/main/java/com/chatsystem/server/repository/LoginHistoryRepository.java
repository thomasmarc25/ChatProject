package com.chatsystem.server.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * PostgreSQL data-access layer for {@code login_history} in {@code script/01_schema.sql}.
 * Uses PostgreSQL server timestamps ({@code now()}) for both {@code login_at} and {@code logout_at},
 * and reuses Query 2A and Query 3 from {@code script/03_admin_queries.sql} for Admin history views.
 */
@Repository
public class LoginHistoryRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter ISO_LOCAL_DATE_TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    public record LoginHistoryRecord(
            long id,
            long userId,
            String loginAt,
            String ipAddress
    ) {
    }

    public record AdminLoginHistoryRow(
            long loginId,
            long userId,
            String username,
            String fullName,
            String role,
            String loginAtVn,
            String logoutAtVn,
            String ipAddress,
            boolean userSoftDeleted
    ) {
    }

    public record AdminLoginHistorySummary(
            int totalLogins,
            int uniqueUsers,
            int openSessions
    ) {
    }

    private final JdbcTemplate jdbcTemplate;

    public LoginHistoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public LoginHistoryRecord recordLogin(long userId, String rawIpAddress) {
        String normalizedIp = (rawIpAddress == null || rawIpAddress.isBlank()) ? null : rawIpAddress.strip();
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO login_history (user_id, ip_address)
                VALUES (?, ?)
                RETURNING id, user_id, login_at, ip_address
                """,
                (rs, rowNum) -> new LoginHistoryRecord(
                        rs.getLong("id"),
                        rs.getLong("user_id"),
                        formatTimestamp(rs.getObject("login_at", OffsetDateTime.class), rs.getTimestamp("login_at")),
                        rs.getString("ip_address")
                ),
                userId,
                new SqlParameterValue(Types.VARCHAR, normalizedIp)
        );
    }

    public void recordLogout(long loginHistoryId) {
        jdbcTemplate.update(
                """
                UPDATE login_history
                SET logout_at = GREATEST(login_at, now())
                WHERE id = ?
                  AND logout_at IS NULL
                """,
                loginHistoryId
        );
    }

    public List<Long> recordLogoutForUser(long userId) {
        return jdbcTemplate.queryForList(
                """
                UPDATE login_history
                SET logout_at = GREATEST(login_at, now())
                WHERE user_id = ? AND logout_at IS NULL
                RETURNING id
                """,
                Long.class,
                userId
        );
    }

    /**
     * Reuses Query 2A (per-user login history) and Query 3 (system-wide chronological login history)
     * from {@code script/03_admin_queries.sql}. Retains historical rows of soft-deleted accounts
     * per Rule 8 and evaluates half-open time ranges {@code [startInclusive, endExclusive)} per Rule 9.
     */
    public List<AdminLoginHistoryRow> findAdminLoginHistory(
            Long targetUserId,
            String searchKeyword,
            OffsetDateTime startInclusive,
            OffsetDateTime endExclusive,
            boolean ascending
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT
                    lh.id AS login_id,
                    u.id AS user_id,
                    u.username,
                    u.full_name,
                    u.role,
                    lh.login_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS login_at_vn,
                    lh.logout_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS logout_at_vn,
                    lh.ip_address,
                    (u.deleted_at IS NOT NULL) AS is_user_soft_deleted
                FROM login_history lh
                JOIN users u ON u.id = lh.user_id
                WHERE 1 = 1
                """);
        List<Object> params = new ArrayList<>();

        if (targetUserId != null) {
            sql.append("  AND u.id = ?\n");
            params.add(targetUserId);
        }
        String keyword = searchKeyword == null ? "" : searchKeyword.strip();
        if (!keyword.isEmpty()) {
            sql.append("  AND (u.username ILIKE '%' || ? || '%' OR u.full_name ILIKE '%' || ? || '%')\n");
            params.add(keyword);
            params.add(keyword);
        }
        if (startInclusive != null) {
            sql.append("  AND lh.login_at >= ?\n");
            params.add(startInclusive);
        }
        if (endExclusive != null) {
            sql.append("  AND lh.login_at < ?\n");
            params.add(endExclusive);
        }

        if (ascending) {
            sql.append("ORDER BY lh.login_at ASC, lh.id ASC");
        } else {
            sql.append("ORDER BY lh.login_at DESC, lh.id DESC");
        }

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new AdminLoginHistoryRow(
                        rs.getLong("login_id"),
                        rs.getLong("user_id"),
                        rs.getString("username"),
                        rs.getString("full_name"),
                        rs.getString("role"),
                        formatLocalDateTime(rs.getObject("login_at_vn", LocalDateTime.class), rs.getTimestamp("login_at_vn")),
                        formatLocalDateTime(rs.getObject("logout_at_vn", LocalDateTime.class), rs.getTimestamp("logout_at_vn")),
                        rs.getString("ip_address"),
                        rs.getBoolean("is_user_soft_deleted")
                ),
                params.toArray()
        );
    }

    public AdminLoginHistorySummary fetchSystemSummary() {
        AdminLoginHistorySummary summary = jdbcTemplate.queryForObject(
                """
                SELECT
                    COUNT(*) AS total_logins,
                    COUNT(DISTINCT user_id) AS unique_users,
                    COUNT(*) FILTER (WHERE logout_at IS NULL) AS open_sessions
                FROM login_history
                """,
                (rs, rowNum) -> new AdminLoginHistorySummary(
                        rs.getInt("total_logins"),
                        rs.getInt("unique_users"),
                        rs.getInt("open_sessions")
                )
        );
        return summary != null ? summary : new AdminLoginHistorySummary(0, 0, 0);
    }

    private static String formatLocalDateTime(LocalDateTime ldt, Timestamp fallback) {
        LocalDateTime resolved = ldt != null ? ldt : (fallback != null ? fallback.toLocalDateTime() : null);
        return resolved != null ? resolved.format(ISO_LOCAL_DATE_TIME) : null;
    }

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
