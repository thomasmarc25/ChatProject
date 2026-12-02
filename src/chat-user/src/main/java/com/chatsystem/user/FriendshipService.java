package com.chatsystem.user;

import java.sql.SQLException;
import java.util.List;

final class FriendshipService {
    private final FriendshipDao dao = new FriendshipDao();
    private final String currentUsername;

    FriendshipService(String currentUsername) {
        this.currentUsername = currentUsername;
    }

    boolean isConfigured() {
        return dao.isConfigured();
    }

    List<FriendshipDao.Friend> listFriends() throws SQLException {
        return dao.findFriends(currentUsername);
    }

    boolean unfriend(long friendId) throws SQLException {
        if (friendId <= 0) {
            throw new IllegalArgumentException("The friend ID must be positive");
        }
        return dao.removeFriendship(currentUsername, friendId);
    }
}
