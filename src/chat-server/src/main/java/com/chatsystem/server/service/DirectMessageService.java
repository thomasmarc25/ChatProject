package com.chatsystem.server.service;

import com.chatsystem.server.dto.DirectMessageDto;
import com.chatsystem.server.repository.DirectMessageRepository;
import com.chatsystem.server.repository.DirectMessageRepository.UserRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Validates and persists 1-to-1 private messages between existing friends,
 * including offline delivery (saving to {@code direct_messages} while the recipient is offline).
 */
@Service
public class DirectMessageService {

    private final DirectMessageRepository repository;

    public DirectMessageService(DirectMessageRepository repository) {
        this.repository = repository;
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
        repository.lockPair(sender.id(), receiver.id());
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

    private static String normalizeUsername(String raw) {
        return raw == null ? "" : raw.strip().replace("@", "");
    }
}
