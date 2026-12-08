package com.chatsystem.server.repository;

import com.chatsystem.server.dto.DirectMessageDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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

    public record DirectConversationRow(
            long peerUserId,
            String peerUsername,
            String peerFullName,
            long lastMessageId,
            String lastMessageContent,
            String lastMessageSentAt,
            boolean lastMessageOutgoing
    ) {
    }

    public record HistoryHit(DirectMessageDto message, String peerUsername, String peerFullName) {
    }

    private final JdbcTemplate jdbcTemplate;

    public DirectMessageRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<UserRecord> findActiveUserByUsername(String username) {
        return findUser(username, false);
    }

    public Optional<UserRecord> findActiveUserById(long id) {
        return jdbcTemplate.query("""
                SELECT id, username, full_name, is_locked FROM users WHERE id = ? AND deleted_at IS NULL
                """, (rs, row) -> new UserRecord(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)),
                id).stream().findFirst();
    }

    public Optional<UserRecord> findHistoryPeer(String username) {
        return findUser(username, true);
    }

    private Optional<UserRecord> findUser(String username, boolean includeDeleted) {
        List<UserRecord> rows = jdbcTemplate.query(
                """
                SELECT id, username, full_name, is_locked
                FROM users
                WHERE LOWER(username) = LOWER(?)
                  AND (? OR deleted_at IS NULL)
                """,
                (rs, rowNum) -> new UserRecord(
                        rs.getLong("id"),
                        rs.getString("username"),
                        rs.getString("full_name"),
                        rs.getBoolean("is_locked")
                ),
                username, includeDeleted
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

    public Optional<DirectMessageDto> findSent(long sender, UUID requestId) {
        if (requestId == null) return Optional.empty();
        return jdbcTemplate.query("""
                SELECT dm.id, dm.content, dm.sent_at, sender.username AS sender_username,
                       sender.full_name AS sender_full_name, receiver.username AS receiver_username
                FROM direct_messages dm JOIN users sender ON sender.id = dm.sender_id
                JOIN users receiver ON receiver.id = dm.receiver_id
                WHERE dm.sender_id = ? AND dm.client_request_id = ?
                """, (rs, row) -> message(rs), sender, requestId).stream().findFirst();
    }

    public DirectMessageDto insertDirectMessage(UserRecord sender, UserRecord receiver, String content) {
        return insertDirectMessage(sender, receiver, content, null);
    }

    public DirectMessageDto insertDirectMessage(UserRecord sender, UserRecord receiver, String content, UUID requestId) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO direct_messages (sender_id, receiver_id, content, client_request_id)
                VALUES (?, ?, ?, ?)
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
                content,
                requestId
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
                (rs, rowNum) -> message(rs),
                viewerId,
                viewerId,
                peerId,
                peerId,
                viewerId
        );
    }

    public List<DirectConversationRow> findDirectConversationsForUser(long viewerId) {
        return jdbcTemplate.query(
                """
                SELECT latest.peer_user_id,
                       latest.peer_username,
                       latest.peer_full_name,
                       latest.last_message_id,
                       latest.last_message_content,
                       latest.last_message_sent_at,
                       latest.last_message_outgoing
                FROM (
                    SELECT DISTINCT ON (peer.id)
                           peer.id            AS peer_user_id,
                           peer.username      AS peer_username,
                           peer.full_name     AS peer_full_name,
                           dm.id              AS last_message_id,
                           dm.content         AS last_message_content,
                           dm.sent_at         AS last_message_sent_at,
                           (dm.sender_id = ?) AS last_message_outgoing
                    FROM direct_messages dm
                    JOIN users peer
                      ON peer.id = CASE WHEN dm.sender_id = ? THEN dm.receiver_id ELSE dm.sender_id END
                    LEFT JOIN direct_message_hidden dmh
                           ON dmh.message_id = dm.id
                          AND dmh.user_id = ?
                    WHERE (dm.sender_id = ? OR dm.receiver_id = ?)
                      AND dmh.message_id IS NULL
                      AND peer.deleted_at IS NULL
                    ORDER BY peer.id, dm.sent_at DESC, dm.id DESC
                ) latest
                ORDER BY latest.last_message_sent_at DESC, latest.last_message_id DESC
                """,
                (rs, rowNum) -> new DirectConversationRow(
                        rs.getLong("peer_user_id"),
                        rs.getString("peer_username"),
                        rs.getString("peer_full_name"),
                        rs.getLong("last_message_id"),
                        rs.getString("last_message_content"),
                        formatTimestamp(rs.getObject("last_message_sent_at", OffsetDateTime.class),
                                rs.getTimestamp("last_message_sent_at")),
                        rs.getBoolean("last_message_outgoing")
                ),
                viewerId,
                viewerId,
                viewerId,
                viewerId,
                viewerId
        );
    }

    public Optional<DirectConversationRow> findLatestDirectConversationWithPeer(long viewerId, long peerId) {
        List<DirectConversationRow> rows = jdbcTemplate.query(
                """
                SELECT peer.id            AS peer_user_id,
                       peer.username      AS peer_username,
                       peer.full_name     AS peer_full_name,
                       dm.id              AS last_message_id,
                       dm.content         AS last_message_content,
                       dm.sent_at         AS last_message_sent_at,
                       (dm.sender_id = ?) AS last_message_outgoing
                FROM direct_messages dm
                JOIN users peer
                  ON peer.id = ?
                LEFT JOIN direct_message_hidden dmh
                       ON dmh.message_id = dm.id
                      AND dmh.user_id = ?
                WHERE ((dm.sender_id = ? AND dm.receiver_id = ?)
                    OR (dm.sender_id = ? AND dm.receiver_id = ?))
                  AND dmh.message_id IS NULL
                  AND peer.deleted_at IS NULL
                ORDER BY dm.sent_at DESC, dm.id DESC
                LIMIT 1
                """,
                (rs, rowNum) -> new DirectConversationRow(
                        rs.getLong("peer_user_id"),
                        rs.getString("peer_username"),
                        rs.getString("peer_full_name"),
                        rs.getLong("last_message_id"),
                        rs.getString("last_message_content"),
                        formatTimestamp(rs.getObject("last_message_sent_at", OffsetDateTime.class),
                                rs.getTimestamp("last_message_sent_at")),
                        rs.getBoolean("last_message_outgoing")
                ),
                viewerId,
                peerId,
                viewerId,
                viewerId,
                peerId,
                peerId,
                viewerId
        );
        return rows.stream().findFirst();
    }

    public List<HistoryHit> search(long viewer, Long peer, String query) {
        return jdbcTemplate.query("""
                SELECT dm.id, dm.content, dm.sent_at, sender.username AS sender_username,
                       sender.full_name AS sender_full_name, receiver.username AS receiver_username,
                       CASE WHEN dm.sender_id = ? THEN receiver.username ELSE sender.username END AS peer_username,
                       CASE WHEN dm.sender_id = ? THEN receiver.full_name ELSE sender.full_name END AS peer_name
                FROM direct_messages dm
                JOIN users sender ON sender.id = dm.sender_id
                JOIN users receiver ON receiver.id = dm.receiver_id
                WHERE ? IN (dm.sender_id, dm.receiver_id)
                  AND (?::bigint IS NULL OR ? IN (dm.sender_id, dm.receiver_id))
                  AND strpos(lower(dm.content), lower(?)) > 0
                  AND NOT EXISTS (SELECT FROM direct_message_hidden h WHERE h.user_id = ? AND h.message_id = dm.id)
                ORDER BY dm.sent_at DESC, dm.id DESC
                """, (rs, row) -> new HistoryHit(message(rs), rs.getString("peer_username"), rs.getString("peer_name")),
                viewer, viewer, viewer, peer, peer, query, viewer);
    }

    public int hideConversation(long viewer, long peer) {
        return jdbcTemplate.update("""
                INSERT INTO direct_message_hidden (message_id, user_id)
                SELECT id, ? FROM direct_messages
                WHERE (sender_id = ? AND receiver_id = ?) OR (sender_id = ? AND receiver_id = ?)
                ON CONFLICT DO NOTHING
                """, viewer, viewer, peer, peer, viewer);
    }

    public int hideSelected(long viewer, long peer, List<Long> ids) {
        return jdbcTemplate.execute((org.springframework.jdbc.core.ConnectionCallback<Integer>) connection -> {
            var selected = connection.createArrayOf("bigint", ids.toArray(Long[]::new));
            try (var statement = connection.prepareStatement("""
                    WITH allowed AS (
                        SELECT id FROM direct_messages WHERE id = ANY(?)
                          AND ((sender_id = ? AND receiver_id = ?) OR (sender_id = ? AND receiver_id = ?))
                    ), hidden AS (
                        INSERT INTO direct_message_hidden (message_id, user_id)
                        SELECT id, ? FROM allowed WHERE (SELECT count(*) FROM allowed) = ?
                        ON CONFLICT DO NOTHING RETURNING message_id
                    )
                    SELECT (SELECT count(*) FROM allowed), (SELECT count(*) FROM hidden)
                    """)) {
                statement.setArray(1, selected);
                statement.setLong(2, viewer);
                statement.setLong(3, peer);
                statement.setLong(4, peer);
                statement.setLong(5, viewer);
                statement.setLong(6, viewer);
                statement.setInt(7, ids.size());
                try (var result = statement.executeQuery()) {
                    result.next();
                    if (result.getInt(1) != ids.size()) {
                        throw new IllegalArgumentException("Một hoặc nhiều tin nhắn nằm ngoài cuộc trò chuyện.");
                    }
                    return result.getInt(2);
                }
            } finally {
                selected.free();
            }
        });
    }

    private static DirectMessageDto message(ResultSet rs) throws SQLException {
        return new DirectMessageDto(rs.getLong("id"), rs.getString("sender_username"),
                rs.getString("sender_full_name"), rs.getString("receiver_username"), rs.getString("content"),
                formatTimestamp(rs.getObject("sent_at", OffsetDateTime.class), rs.getTimestamp("sent_at")));
    }

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
