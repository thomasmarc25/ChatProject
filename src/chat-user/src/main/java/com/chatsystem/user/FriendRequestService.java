package com.chatsystem.user;

import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

final class FriendRequestService {
    enum Decision { ACCEPTED, REJECTED }

    private final FriendRequestDao dao = new FriendRequestDao();
    private final String recipientUsername;

    FriendRequestService(String recipientUsername) {
        this.recipientUsername = recipientUsername;
    }

    boolean isConfigured() {
        return dao.isConfigured();
    }

    List<ReceivedFriendRequest> listPending() throws SQLException {
        return dao.findPending(recipientUsername);
    }

    boolean respond(long requestId, Decision decision) throws SQLException {
        if (requestId <= 0) {
            throw new IllegalArgumentException("The friend request ID must be positive");
        }
        Objects.requireNonNull(decision);
        return dao.respond(recipientUsername, requestId, decision.name(), decision == Decision.ACCEPTED);
    }
}
