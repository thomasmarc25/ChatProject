package com.chatsystem.server.service;

import com.chatsystem.server.dto.DirectMessageDto;
import com.chatsystem.server.repository.DirectMessageRepository;
import com.chatsystem.server.repository.DirectMessageRepository.UserRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.UUID;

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
    public DirectMessageDto sendDirectMessage(long senderId, String rawReceiverUsername, String rawContent,
                                             UUID requestId) {
        String receiverUsername = normalizeUsername(rawReceiverUsername);
        String content = rawContent == null ? "" : rawContent.strip();

        if (receiverUsername.isEmpty()) {
            throw new IllegalArgumentException("Thiếu tên đăng nhập người nhận.");
        }
        if (content.isEmpty() || content.length() > 20_000) {
            throw new IllegalArgumentException("Tin nhắn phải có từ 1 đến 20.000 ký tự.");
        }
        UserRecord receiver = repository.findActiveUserByUsername(receiverUsername)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản người nhận: @" + receiverUsername));
        if (senderId == receiver.id()) throw new IllegalArgumentException("Không thể gửi tin nhắn riêng cho chính mình.");

        repository.lockPair(senderId, receiver.id());
        UserRecord sender = repository.findActiveUserById(senderId)
                .orElseThrow(() -> new IllegalStateException("Tài khoản người gửi không còn hoạt động."));
        UserRecord currentReceiver = repository.findActiveUserById(receiver.id())
                .orElseThrow(() -> new IllegalStateException("Tài khoản người nhận không còn hoạt động."));
        if (sender.locked()) {
            throw new IllegalStateException("Tài khoản người gửi @" + sender.username() + " đang bị khóa.");
        }
        if (currentReceiver.locked()) {
            throw new IllegalStateException("Tài khoản người nhận @" + currentReceiver.username() + " đang bị khóa.");
        }
        var previous = repository.findSent(sender.id(), requestId);
        if (previous.isPresent()) {
            DirectMessageDto message = previous.get();
            if (!message.receiverUsername().equals(currentReceiver.username()) || !message.content().equals(content)) {
                throw new IllegalArgumentException("Mã gửi đã được dùng cho tin nhắn khác.");
            }
            return message;
        }
        if (repository.isBlockedEitherWay(sender.id(), receiver.id())) {
            throw new IllegalStateException("Không thể nhắn tin do tồn tại trạng thái chặn giữa hai tài khoản.");
        }
        if (!repository.areFriends(sender.id(), receiver.id())) {
            throw new IllegalStateException("Hai tài khoản chưa là bạn bè nên không thể gửi tin nhắn riêng.");
        }

        return repository.insertDirectMessage(sender, currentReceiver, content, requestId);
    }

    @Transactional(readOnly = true)
    public List<DirectMessageDto> getDirectMessages(long viewer, String peerUsername) {
        return repository.findConversationMessages(viewer, historyPeer(viewer, peerUsername));
    }

    public List<DirectMessageRepository.HistoryHit> search(long viewer, String peer, String query, boolean allHistory) {
        String term = query.strip();
        if (term.isEmpty() || term.length() > 1000) throw new IllegalArgumentException("Nhập từ khóa tìm tin nhắn.");
        return repository.search(viewer, allHistory ? null : historyPeer(viewer, peer), term);
    }

    @Transactional
    public int hide(long viewer, String username, boolean all, List<Long> ids) {
        long peer = historyPeer(viewer, username);
        if (all) return repository.hideConversation(viewer, peer);
        if (ids.isEmpty() || ids.size() > 2000 || ids.stream().anyMatch(id -> id <= 0)) {
            throw new IllegalArgumentException("Danh sách tin nhắn không hợp lệ.");
        }
        return repository.hideSelected(viewer, peer, List.copyOf(new LinkedHashSet<>(ids)));
    }

    private long historyPeer(long viewer, String username) {
        long peer = repository.findHistoryPeer(normalizeUsername(username))
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản đối thoại.")).id();
        if (peer == viewer) throw new IllegalArgumentException("Cuộc trò chuyện không hợp lệ.");
        return peer;
    }

    private static String normalizeUsername(String raw) {
        return raw == null ? "" : raw.strip().replace("@", "");
    }
}
