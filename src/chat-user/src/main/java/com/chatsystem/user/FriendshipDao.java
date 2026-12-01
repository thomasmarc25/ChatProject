package com.chatsystem.user;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

final class FriendshipDao {
    private static final String ACTIVE_USER = """
            lower(me.username) = lower(?) AND me.deleted_at IS NULL
            AND NOT me.is_locked AND me.role = 'USER'
            """;

    private static final String FIND_FRIENDS = """
            SELECT peer.id, peer.username, peer.full_name
            FROM users me
            JOIN friendships f ON f.user_low_id = me.id OR f.user_high_id = me.id
            JOIN users peer ON peer.id = CASE
                WHEN f.user_low_id = me.id THEN f.user_high_id ELSE f.user_low_id END
            WHERE peer.deleted_at IS NULL AND
            """ + ACTIVE_USER + "ORDER BY peer.full_name, peer.username";

    private static final String REMOVE_FRIENDSHIP = """
            DELETE FROM friendships f
            USING users me
            WHERE
            """ + ACTIVE_USER + """
            AND f.user_low_id = LEAST(me.id, ?) AND f.user_high_id = GREATEST(me.id, ?)
            """;

    record Friend(long id, String username, String fullName) {}

    private final ChatDatabase database = new ChatDatabase();

    boolean isConfigured() {
        return database.isConfigured();
    }

    List<Friend> findFriends(String currentUsername) throws SQLException {
        List<Friend> friends = new ArrayList<>();
        try (var connection = database.openConnection();
             var query = connection.prepareStatement(FIND_FRIENDS)) {
            query.setString(1, currentUsername);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    friends.add(new Friend(rows.getLong("id"), rows.getString("username"),
                            rows.getString("full_name")));
                }
            }
        }
        return friends;
    }

    boolean removeFriendship(String currentUsername, long friendId) throws SQLException {
        try (var connection = database.openConnection();
             var delete = connection.prepareStatement(REMOVE_FRIENDSHIP)) {
            delete.setString(1, currentUsername);
            delete.setLong(2, friendId);
            delete.setLong(3, friendId);
            return delete.executeUpdate() == 1;
        }
    }
}
