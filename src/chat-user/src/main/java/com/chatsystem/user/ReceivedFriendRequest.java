package com.chatsystem.user;

import java.time.OffsetDateTime;

record ReceivedFriendRequest(long id, String senderUsername, String senderName, OffsetDateTime sentAt) {
}
