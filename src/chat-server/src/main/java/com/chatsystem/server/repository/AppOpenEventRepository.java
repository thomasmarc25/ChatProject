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
import java.util.UUID;

/**
 * PostgreSQL data-access layer for {@code app_open_events} in {@code script/01_schema.sql}.
 * Enforces at most one row per {@code (launch_id, user_id)} via {@code ON CONFLICT DO NOTHING}
 * and records {@code opened_at} using PostgreSQL's server timestamp ({@code DEFAULT now()}).
 */
@Repository
public class AppOpenEventRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record AppOpenRecord(
            long id,
            String launchId,
            long userId,
            String openedAt,
            boolean created
    ) {
    }

    private final JdbcTemplate jdbcTemplate;

    public AppOpenEventRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public AppOpenRecord recordIfAbsent(UUID launchId, long userId) {
        List<AppOpenRecord> inserted = jdbcTemplate.query(
                """
                INSERT INTO app_open_events (launch_id, user_id)
                VALUES (?, ?)
                ON CONFLICT (launch_id, user_id) DO NOTHING
                RETURNING id, launch_id, user_id, opened_at
                """,
                (rs, rowNum) -> new AppOpenRecord(
                        rs.getLong("id"),
                        rs.getObject("launch_id", UUID.class).toString(),
                        rs.getLong("user_id"),
                        formatTimestamp(rs.getObject("opened_at", OffsetDateTime.class), rs.getTimestamp("opened_at")),
                        true
                ),
                new SqlParameterValue(Types.OTHER, launchId),
                userId
        );
        if (!inserted.isEmpty()) {
            return inserted.get(0);
        }

        return jdbcTemplate.queryForObject(
                """
                SELECT id, launch_id, user_id, opened_at
                FROM app_open_events
                WHERE launch_id = ?
                  AND user_id = ?
                """,
                (rs, rowNum) -> new AppOpenRecord(
                        rs.getLong("id"),
                        rs.getObject("launch_id", UUID.class).toString(),
                        rs.getLong("user_id"),
                        formatTimestamp(rs.getObject("opened_at", OffsetDateTime.class), rs.getTimestamp("opened_at")),
                        false
                ),
                new SqlParameterValue(Types.OTHER, launchId),
                userId
        );
    }

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
