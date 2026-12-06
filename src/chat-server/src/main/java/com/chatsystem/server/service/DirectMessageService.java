package com.chatsystem.server.service;

import com.chatsystem.server.dto.DirectConversationDto;
import com.chatsystem.server.dto.DirectMessageDto;
import com.chatsystem.server.repository.DirectMessageRepository;
import com.chatsystem.server.repository.DirectMessageRepository.DirectConversationRow;
import com.chatsystem.server.repository.DirectMessageRepository.UserRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Validates and persists 1-to-1 private messages between existing friends,
 * including offline delivery (saving to {@code direct_messages} while the recipient is offline)
 * and loading the authenticated user's persisted direct conversations.
 */
@Service
public class DirectMessageService {

    private final DirectMessageRepository repository;
    private final PresenceService presenceService;

    public DirectMessageService(DirectMessageRepository repository, PresenceService presenceService) {
        this.repository = repository;
        this.presenceService = presenceService;
    }

    @Transactional
    public DirectMessageDto sendDirectMessage(String rawSenderUsername, String rawReceiverUsername, String rawContent) {
        String senderUsername = normalizeUsername(rawSenderUsername);
        String receiverUsername = normalizeUsername(rawReceiverUsername);
        String content = rawContent == null ? "" : rawContent.strip();

        if (senderUsername.isEmpty() || receiverUsername.isEmpty()) {
            throw new IllegalArgumentException("Thiếu tên đăng nhập người gửi hoặc người nhận.");
        }
        if (content.isEmpty()) {
            throw new IllegalArgumentException("Nội dung tin nhắn không được để trống.");
        }
        if (senderUsername.equalsIgnoreCase(receiverUsername)) {
            throw new IllegalArgumentException("Không thể gửi tin nhắn riêng cho chính mình.");
        }

        UserRecord sender = repository.findActiveUserByUsername(senderUsername)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản người gửi: @" + senderUsername));
        UserRecord receiver = repository.findActiveUserByUsername(receiverUsername)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản người nhận: @" + receiverUsername));

        if (sender.locked()) {
            throw new IllegalStateException("Tài khoản người gửi @" + sender.username() + " đang bị khóa.");
        }
        if (receiver.locked()) {
            throw new IllegalStateException("Tài khoản người nhận @" + receiver.username() + " đang bị khóa.");
        }
        if (repository.isBlockedEitherWay(sender.id(), receiver.id())) {
            throw new IllegalStateException("Không thể nhắn tin do tồn tại trạng thái chặn giữa hai tài khoản.");
        }
        if (!repository.areFriends(sender.id(), receiver.id())) {
            throw new IllegalStateException("Hai tài khoản chưa là bạn bè nên không thể gửi tin nhắn riêng.");
        }

        return repository.insertDirectMessage(sender, receiver, content);
    }

    @Transactional(readOnly = true)
    public List<DirectMessageDto> getDirectMessages(String rawViewerUsername, String rawPeerUsername) {
        String viewerUsername = normalizeUsername(rawViewerUsername);
        String peerUsername = normalizeUsername(rawPeerUsername);

        if (viewerUsername.isEmpty() || peerUsername.isEmpty()) {
            throw new IllegalArgumentException("Thiếu tên đăng nhập khi tải lịch sử trò chuyện.");
        }
        if (viewerUsername.equalsIgnoreCase(peerUsername)) {
            throw new IllegalArgumentException("Không thể tải lịch sử trò chuyện với chính mình.");
        }

        UserRecord viewer = repository.findActiveUserByUsername(viewerUsername)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản: @" + viewerUsername));
        UserRecord peer = repository.findActiveUserByUsername(peerUsername)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản đối thoại: @" + peerUsername));

        return repository.findConversationMessages(viewer.id(), peer.id());
    }

    @Transactional(readOnly = true)
    public List<DirectConversationDto> getDirectConversations(long viewerId) {
        if (viewerId <= 0) {
            throw new IllegalArgumentException("Thiếu mã tài khoản hợp lệ khi tải danh sách cuộc trò chuyện.");
        }
        List<DirectConversationRow> rows = repository.findDirectConversationsForUser(viewerId);
        List<DirectConversationDto> result = new ArrayList<>(rows.size());
        for (DirectConversationRow row : rows) {
            boolean online = presenceService != null && presenceService.isOnlineByUsername(row.peerUsername());
            result.add(new DirectConversationDto(
                    row.peerUserId(),
                    row.peerUsername(),
                    row.peerFullName(),
                    row.lastMessageId(),
                    row.lastMessageContent(),
                    row.lastMessageSentAt(),
                    row.lastMessageOutgoing(),
                    online
            ));
        }
        return result;
    }

    /**
     * Validates opening a 1-to-1 private conversation (including a first conversation with zero
     * persisted messages) against the authoritative server rules: active unlocked accounts,
     * no self-chat, no block in either direction, and existing friendship messaging rule.
     * Does not insert any placeholder row into {@code direct_messages}.
     */
    @Transactional(readOnly = true)
    public DirectConversationDto openDirectConversation(String rawActingUsername, String rawPeerUsername) {
        String actingUsername = normalizeUsername(rawActingUsername);
        String peerUsername = normalizeUsername(rawPeerUsername);

        if (actingUsername.isEmpty() || peerUsername.isEmpty()) {
            throw new IllegalArgumentException("Vui lòng chọn một người dùng hợp lệ để mở cuộc trò chuyện.");
        }
        if (actingUsername.equalsIgnoreCase(peerUsername)) {
            throw new IllegalArgumentException("Không thể mở cuộc trò chuyện riêng với chính mình.");
        }

        UserRecord acting = repository.findActiveUserByUsername(actingUsername)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản hiện tại: @" + actingUsername));
        UserRecord peer = repository.findActiveUserByUsername(peerUsername)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản đối thoại: @" + peerUsername));

        if (acting.locked()) {
            throw new IllegalStateException("Tài khoản @" + acting.username() + " đang bị khóa.");
        }
        if (peer.locked()) {
            throw new IllegalStateException("Tài khoản đối thoại @" + peer.username() + " đang bị khóa.");
        }
        if (repository.isBlockedEitherWay(acting.id(), peer.id())) {
            throw new IllegalStateException("Không thể mở cuộc trò chuyện do tồn tại trạng thái chặn giữa hai tài khoản.");
        }
        if (!repository.areFriends(acting.id(), peer.id())) {
            throw new IllegalStateException("Hai tài khoản chưa là bạn bè nên không thể nhắn tin riêng.");
        }

        boolean online = presenceService != null && presenceService.isOnlineByUsername(peer.username());
        Optional<DirectConversationRow> latest = repository.findLatestDirectConversationWithPeer(acting.id(), peer.id());
        if (latest.isPresent()) {
            DirectConversationRow row = latest.get();
            return new DirectConversationDto(
                    row.peerUserId(),
                    row.peerUsername(),
                    row.peerFullName(),
                    row.lastMessageId(),
                    row.lastMessageContent(),
                    row.lastMessageSentAt(),
                    row.lastMessageOutgoing(),
                    online
            );
        }
        return new DirectConversationDto(
                peer.id(),
                peer.username(),
                peer.fullName(),
                0L,
                "",
                "",
                false,
                online
        );
    }

    private static String normalizeUsername(String raw) {
        return raw == null ? "" : raw.strip().replace("@", "");
    }
}
