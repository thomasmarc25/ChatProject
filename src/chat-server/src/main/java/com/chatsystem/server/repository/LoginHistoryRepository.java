package com.chatsystem.server.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * PostgreSQL data-access layer for {@code login_history} in {@code script/01_schema.sql}.
 * Uses PostgreSQL server timestamps ({@code now()}) for both {@code login_at} and {@code logout_at}.
 */
@Repository
public class LoginHistoryRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record LoginHistoryRecord(
            long id,
            long userId,
            String loginAt,
            String ipAddress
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

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
