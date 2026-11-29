package com.chatsystem.user;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

final class FriendRequestDao {
    private static final String ELIGIBLE_REQUEST = """
            r.sender_id = sender.id AND r.receiver_id = receiver.id
            AND lower(receiver.username) = lower(?)
            AND r.status = 'PENDING'
            AND sender.deleted_at IS NULL AND receiver.deleted_at IS NULL
            AND NOT sender.is_locked AND NOT receiver.is_locked
            AND receiver.role = 'USER'
            AND NOT EXISTS (
                SELECT 1 FROM user_blocks b
                WHERE (b.blocker_id = r.sender_id AND b.blocked_id = r.receiver_id)
                   OR (b.blocker_id = r.receiver_id AND b.blocked_id = r.sender_id)
            )
            """;

    private static final String FIND_PENDING = """
            SELECT r.id, sender.username, sender.full_name, r.created_at
            FROM friend_requests r
            JOIN users sender ON sender.id = r.sender_id
            JOIN users receiver ON receiver.id = r.receiver_id
            WHERE
            """ + ELIGIBLE_REQUEST + "ORDER BY r.created_at DESC, r.id DESC";

    private static final String RESPOND = """
            UPDATE friend_requests r
            SET status = ?, responded_at = GREATEST(CURRENT_TIMESTAMP, r.created_at)
            FROM users sender, users receiver
            WHERE r.id = ? AND
            """ + ELIGIBLE_REQUEST + "RETURNING r.sender_id, r.receiver_id";

    private static final String ADD_FRIENDSHIP = """
            INSERT INTO friendships (user_low_id, user_high_id)
            VALUES (?, ?)
            ON CONFLICT (user_low_id, user_high_id) DO NOTHING
            """;

    private final String url;
    private final Properties connectionProperties = new Properties();

    FriendRequestDao() {
        Map<String, String> environment = System.getenv();
        url = environment.getOrDefault("CHATSYSTEM_DB_URL", "").strip();
        connectionProperties.setProperty("user", environment.getOrDefault("CHATSYSTEM_DB_USER", "postgres"));
        connectionProperties.setProperty("password", environment.getOrDefault("CHATSYSTEM_DB_PASSWORD", ""));
        connectionProperties.setProperty("connectTimeout", "5");
        connectionProperties.setProperty("socketTimeout", "10");
    }

    boolean isConfigured() {
        return url.startsWith("jdbc:postgresql:");
    }

    private Connection openConnection() throws SQLException {
        return DriverManager.getConnection(url, connectionProperties);
    }

    List<ReceivedFriendRequest> findPending(String recipientUsername) throws SQLException {
        List<ReceivedFriendRequest> requests = new ArrayList<>();
        try (Connection connection = openConnection();
             var query = connection.prepareStatement(FIND_PENDING)) {
            query.setString(1, recipientUsername);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    requests.add(new ReceivedFriendRequest(
                            rows.getLong("id"),
                            rows.getString("username"),
                            rows.getString("full_name"),
                            rows.getObject("created_at", OffsetDateTime.class)));
                }
            }
        }
        return requests;
    }

    boolean respond(String recipientUsername, long requestId, String newStatus, boolean createFriendship)
            throws SQLException {
        try (Connection connection = openConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var update = connection.prepareStatement(RESPOND)) {
                    update.setString(1, newStatus);
                    update.setLong(2, requestId);
                    update.setString(3, recipientUsername);
                    try (ResultSet updated = update.executeQuery()) {
                        if (!updated.next()) {
                            connection.rollback();
                            return false;
                        }
                        if (createFriendship) {
                            addFriendship(connection, updated.getLong("sender_id"), updated.getLong("receiver_id"));
                        }
                    }
                }
                connection.commit();
                return true;
            } catch (SQLException error) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
                throw error;
            }
        }
    }

    private void addFriendship(Connection connection, long senderId, long receiverId) throws SQLException {
        try (var insert = connection.prepareStatement(ADD_FRIENDSHIP)) {
            insert.setLong(1, Math.min(senderId, receiverId));
            insert.setLong(2, Math.max(senderId, receiverId));
            insert.executeUpdate();
        }
    }
}
