package com.chatsystem.server.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Read-only query for accepted direct friends of an authenticated user,
 * aligned with {@code friendships} and {@code users.deleted_at IS NULL}
 * in {@code script/01_schema.sql}.
 */
@Repository
public class FriendPresenceRepository {

    public record FriendSummary(long userId, String username, String fullName) {
    }

    private final JdbcTemplate jdbcTemplate;

    public FriendPresenceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<FriendSummary> findAcceptedFriends(long userId) {
        return jdbcTemplate.query(
                """
                SELECT friend.id AS friend_user_id,
                       friend.username AS friend_username,
                       friend.full_name AS friend_full_name
                FROM friendships f
                JOIN users friend
                  ON friend.id = CASE
                      WHEN f.user_low_id = ? THEN f.user_high_id
                      ELSE f.user_low_id
                  END
                WHERE (f.user_low_id = ? OR f.user_high_id = ?)
                  AND friend.deleted_at IS NULL AND NOT friend.is_locked
                  AND NOT EXISTS (
                      SELECT FROM user_blocks b WHERE (b.blocker_id = ? AND b.blocked_id = friend.id)
                                                 OR (b.blocked_id = ? AND b.blocker_id = friend.id)
                  )
                ORDER BY friend.full_name ASC, friend.id ASC
                """,
                (rs, rowNum) -> new FriendSummary(
                        rs.getLong("friend_user_id"),
                        rs.getString("friend_username"),
                        rs.getString("friend_full_name")
                ),
                userId,
                userId,
                userId,
                userId,
                userId
        );
    }
}
