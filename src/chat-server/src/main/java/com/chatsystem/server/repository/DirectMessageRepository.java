package com.chatsystem.server.repository;

import com.chatsystem.server.dto.DirectMessageDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

/**
 * PostgreSQL data-access layer for 1-to-1 private messages using the authoritative
 * {@code script/01_schema.sql} tables ({@code users}, {@code friendships},
 * {@code user_blocks}, {@code direct_messages}, and {@code direct_message_hidden}).
 */
@Repository
public class DirectMessageRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record UserRecord(long id, String username, String fullName, boolean locked) {
    }

    private final JdbcTemplate jdbcTemplate;

    public DirectMessageRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<UserRecord> findActiveUserByUsername(String username) {
        List<UserRecord> rows = jdbcTemplate.query(
                """
                SELECT id, username, full_name, is_locked
                FROM users
                WHERE LOWER(username) = LOWER(?)
                  AND deleted_at IS NULL
                """,
                (rs, rowNum) -> new UserRecord(
                        rs.getLong("id"),
                        rs.getString("username"),
                        rs.getString("full_name"),
                        rs.getBoolean("is_locked")
                ),
                username
        );
        return rows.stream().findFirst();
    }

    public boolean areFriends(long userIdA, long userIdB) {
        long low = Math.min(userIdA, userIdB);
        long high = Math.max(userIdA, userIdB);
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM friendships
                    WHERE user_low_id = ?
                      AND user_high_id = ?
                )
                """,
                Boolean.class,
                low,
                high
        );
        return Boolean.TRUE.equals(exists);
    }


    public void lockPair(long first, long second) {
        jdbcTemplate.queryForList("SELECT id FROM users WHERE id IN (?, ?) ORDER BY id FOR UPDATE",
                Long.class, first, second);
    }

    public boolean isBlockedEitherWay(long userIdA, long userIdB) {
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM user_blocks
                    WHERE (blocker_id = ? AND blocked_id = ?)
                       OR (blocker_id = ? AND blocked_id = ?)
                )
                """,
                Boolean.class,
                userIdA,
                userIdB,
                userIdB,
                userIdA
        );
        return Boolean.TRUE.equals(exists);
    }

    public DirectMessageDto insertDirectMessage(UserRecord sender, UserRecord receiver, String content) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO direct_messages (sender_id, receiver_id, content)
                VALUES (?, ?, ?)
                RETURNING id, sent_at
                """,
                (rs, rowNum) -> {
                    long id = rs.getLong("id");
                    String sentAtIso = formatTimestamp(rs.getObject("sent_at", OffsetDateTime.class), rs.getTimestamp("sent_at"));
                    return new DirectMessageDto(
                            id,
                            sender.username(),
                            sender.fullName(),
                            receiver.username(),
                            content,
                            sentAtIso
                    );
                },
                sender.id(),
                receiver.id(),
                content
        );
    }

    public List<DirectMessageDto> findConversationMessages(long viewerId, long peerId) {
        return jdbcTemplate.query(
                """
                SELECT dm.id,
                       sender.username   AS sender_username,
                       sender.full_name  AS sender_full_name,
                       receiver.username AS receiver_username,
                       dm.content,
                       dm.sent_at
                FROM direct_messages dm
                JOIN users sender ON sender.id = dm.sender_id
                JOIN users receiver ON receiver.id = dm.receiver_id
                LEFT JOIN direct_message_hidden dmh
                       ON dmh.message_id = dm.id
                      AND dmh.user_id = ?
                WHERE ((dm.sender_id = ? AND dm.receiver_id = ?)
                    OR (dm.sender_id = ? AND dm.receiver_id = ?))
                  AND dmh.message_id IS NULL
                ORDER BY dm.sent_at ASC, dm.id ASC
                """,
                (rs, rowNum) -> new DirectMessageDto(
                        rs.getLong("id"),
                        rs.getString("sender_username"),
                        rs.getString("sender_full_name"),
                        rs.getString("receiver_username"),
                        rs.getString("content"),
                        formatTimestamp(rs.getObject("sent_at", OffsetDateTime.class), rs.getTimestamp("sent_at"))
                ),
                viewerId,
                viewerId,
                peerId,
                peerId,
                viewerId
        );
    }

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
