package com.chatsystem.user;

import com.fasterxml.jackson.databind.JsonNode;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class GroupChatClient {
    record Member(long id, String username, String name, String role) {
        @Override public String toString() {
            return name + " (@" + username + ") · " + (role.equals("ADMIN") ? "Quản trị viên" : "Thành viên");
        }
    }

    record Snapshot(ChatData.Conversation conversation, List<Member> members, List<ChatData.Message> messages,
                    boolean currentKeyAvailable) {}

    private final DirectMessageTcpClient tcp;
    private final long viewerId;
    private GroupCrypto crypto;
    private long publicKeyId;

    GroupChatClient(DirectMessageTcpClient tcp, long viewerId) {
        this.tcp = tcp;
        this.viewerId = viewerId;
    }

    void register(String username, char[] password) throws IOException, GeneralSecurityException {
        GroupCrypto local = GroupCrypto.load(tcp.endpoint(), username, password);
        publicKeyId = tcp.request("REGISTER_GROUP_PUBLIC_KEY", Map.of("publicKey", local.publicKey()))
                .path("publicKeyId").asLong();
        crypto = local;
    }

    void changePassword(char[] current, char[] next, GroupCrypto.PasswordChange change) throws IOException {
        if (crypto == null) {
            change.send();
            return;
        }
        try {
            crypto.changePassword(current, next, change);
        } catch (GeneralSecurityException ex) {
            throw new IOException("Không thể cập nhật khóa mã hóa trên thiết bị.", ex);
        }
    }

    long viewerId() {
        return viewerId;
    }

    List<ChatData.Conversation> list() throws IOException {
        List<ChatData.Conversation> groups = new ArrayList<>();
        for (var group : tcp.request("LIST_GROUPS", Map.of()).path("groups")) {
            groups.add(conversation(group, List.of()));
        }
        return groups;
    }

    long create(String name, List<String> usernames, UUID requestId) throws IOException {
        return tcp.request("CREATE_GROUP", Map.of("name", name, "usernames", usernames, "requestId", requestId.toString()))
                .path("groupId").asLong();
    }

    void rename(long id, String name) throws IOException {
        tcp.request("RENAME_GROUP", Map.of("groupId", id, "name", name));
    }

    void promote(long id, String username) throws IOException {
        tcp.request("PROMOTE_GROUP_MEMBER", Map.of("groupId", id, "peerUsername", username));
    }

    void changeMembership(long id, String action, List<String> usernames) throws IOException, GeneralSecurityException {
        var plan = tcp.request("GROUP_KEY_PLAN", Map.of("groupId", id, "action", action, "usernames", usernames)).path("plan");
        List<Map<String, Object>> envelopes = new ArrayList<>();
        if (!plan.path("publicKeys").isEmpty()) {
            if (crypto == null) throw new IOException("Không mở được khóa mã hóa trên thiết bị này.");
            SecretKey newKey = GroupCrypto.newGroupKey();
            for (var key : plan.path("publicKeys")) {
                envelopes.add(Map.of("publicKeyId", key.path("id").asLong(), "wrappedKey",
                        Base64.getEncoder().encodeToString(GroupCrypto.wrap(newKey, key.path("publicKey").asText()))));
            }
        }
        tcp.request("CHANGE_GROUP_MEMBERSHIP", Map.of("groupId", id, "action", action, "usernames", usernames,
                "expectedVersion", plan.path("version").asInt(), "envelopes", envelopes));
    }

    Snapshot history(long id) throws IOException {
        JsonNode data = load(id);
        List<Member> members = new ArrayList<>();
        for (JsonNode member : data.path("members")) {
            members.add(new Member(member.path("id").asLong(), member.path("username").asText(),
                    member.path("name").asText(), member.path("role").asText()));
        }
        var keys = keys(data);
        List<ChatData.Message> messages = new ArrayList<>();
        for (JsonNode row : data.path("messages")) {
            boolean outgoing = row.path("senderId").asLong() == viewerId;
            String content = row.path("content").asText("");
            if (row.hasNonNull("keyVersion")) {
                int version = row.path("keyVersion").asInt();
                SecretKey key = keys.get(version);
                if (key == null) {
                    content = "[Thiết bị này chưa có khóa cho tin nhắn]";
                } else {
                    try {
                        content = GroupCrypto.open(key, id, version, row.path("senderId").asLong(),
                                row.path("nonce").binaryValue(), row.path("ciphertext").binaryValue());
                    } catch (GeneralSecurityException | IOException ex) {
                        content = "[Không thể xác thực tin nhắn mã hóa]";
                    }
                }
            }
            if (!outgoing) content = row.path("senderName").asText() + "\n" + content;
            messages.add(new ChatData.Message("gm-" + row.path("id").asLong(), content,
                    DirectMessageTcpClient.formatDisplayTime(row.path("sentAt").asText()), outgoing));
        }
        var group = data.path("group");
        return new Snapshot(conversation(group, members), List.copyOf(members), List.copyOf(messages),
                !group.path("encrypted").asBoolean() || keys.containsKey(group.path("version").asInt()));
    }

    void send(long id, String content, UUID requestId) throws IOException, GeneralSecurityException {
        if (content.isBlank() || content.length() > 20_000) throw new IOException("Tin nhắn phải có từ 1 đến 20.000 ký tự.");
        JsonNode data = load(id);
        var request = new HashMap<String, Object>();
        request.put("groupId", id);
        request.put("requestId", requestId.toString());
        if (data.path("group").path("encrypted").asBoolean()) {
            int version = data.path("group").path("version").asInt();
            SecretKey key = keys(data).get(version);
            if (key == null) throw new IOException("Thiết bị này chưa có khóa hiện tại của nhóm.");
            var encrypted = GroupCrypto.seal(key, id, version, viewerId, content);
            request.put("keyVersion", version);
            request.put("nonce", encrypted.nonce());
            request.put("ciphertext", encrypted.ciphertext());
        } else {
            request.put("content", content);
        }
        tcp.request("SEND_GROUP_MESSAGE", request);
    }

    private JsonNode load(long id) throws IOException {
        return tcp.request("GET_GROUP_HISTORY", Map.of("groupId", id, "publicKeyId", publicKeyId)).path("snapshot");
    }

    private Map<Integer, SecretKey> keys(JsonNode data) {
        var keys = new HashMap<Integer, SecretKey>();
        if (crypto != null) {
            for (JsonNode envelope : data.path("envelopes")) {
                try {
                    keys.put(envelope.path("version").asInt(), crypto.unwrap(envelope.path("wrappedKey").binaryValue()));
                } catch (GeneralSecurityException | IOException ex) {
                    // Display unavailable messages in their original positions.
                }
            }
        }
        return keys;
    }

    static long groupId(ChatData.Conversation conversation) {
        return Long.parseLong(conversation.username().substring("group-".length()));
    }

    private static ChatData.Conversation conversation(JsonNode group, List<Member> members) {
        var roles = members.stream().map(member -> new ChatData.GroupMember(member.username(),
                member.name(), member.role())).toList();
        boolean encrypted = group.path("encrypted").asBoolean();
        return new ChatData.Conversation("group-" + group.path("id").asLong(), group.path("name").asText(),
                "N", Ui.BLUE, "", "", false, true, encrypted, roles);
    }
}
