package com.chatsystem.user;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class FriendRequestService {
    enum Decision { ACCEPTED, REJECTED }

    private final DirectMessageTcpClient client;

    FriendRequestService(DirectMessageTcpClient client) {
        this.client = client;
    }

    List<ReceivedFriendRequest> listPending() throws IOException {
        List<ReceivedFriendRequest> requests = new ArrayList<>();
        for (var row : client.request("LIST_FRIEND_REQUESTS", Map.of()).path("requests")) {
            requests.add(new ReceivedFriendRequest(row.path("id").asLong(), row.path("username").asText(),
                    row.path("fullName").asText(), OffsetDateTime.parse(row.path("sentAt").asText())));
        }
        return requests;
    }

    boolean respond(long requestId, Decision decision) throws IOException {
        return client.request("RESPOND_FRIEND_REQUEST", Map.of("requestId", requestId, "decision", decision.name()))
                .path("changed").asBoolean();
    }
}
