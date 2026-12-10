package com.chatsystem.server.service;

import com.chatsystem.server.repository.DirectMessageRepository;
import com.chatsystem.server.repository.DirectMessageRepository.UserRecord;
import com.chatsystem.server.security.AuthSessionManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

@Service
public class SocialService {
    public record Person(long id, String username, String fullName, boolean online) {}
    public record Request(long id, String username, String fullName, String sentAt) {}

    private final JdbcTemplate db;
    private final DirectMessageRepository users;
    private final AuthSessionManager sessions;

    public SocialService(JdbcTemplate db, DirectMessageRepository users, AuthSessionManager sessions) {
        this.db = db;
        this.users = users;
        this.sessions = sessions;
    }

    public List<Person> friends(long viewer) {
        return db.query("""
                SELECT u.id, u.username, u.full_name, u.is_locked
                FROM friendships f
                JOIN users u ON u.id = CASE WHEN f.user_low_id = ? THEN f.user_high_id ELSE f.user_low_id END
                WHERE ? IN (f.user_low_id, f.user_high_id) AND u.deleted_at IS NULL
                ORDER BY lower(u.full_name), u.id
                """, (rs, row) -> new Person(rs.getLong(1), rs.getString(2), rs.getString(3),
                !rs.getBoolean(4) && sessions.isUserOnline(rs.getLong(1))), viewer, viewer);
    }

    public List<Person> search(long viewer, String keyword) {
        String query = keyword.strip().replaceFirst("^@", "");
        return db.query("""
                SELECT u.id, u.username, u.full_name FROM users u
                WHERE u.id <> ? AND u.role = 'USER' AND u.deleted_at IS NULL AND NOT u.is_locked
                  AND (strpos(lower(u.username), lower(?)) > 0 OR strpos(lower(u.full_name), lower(?)) > 0)
                  AND NOT EXISTS (
                      SELECT FROM user_blocks b WHERE (b.blocker_id = ? AND b.blocked_id = u.id)
                                                 OR (b.blocked_id = ? AND b.blocker_id = u.id)
                  )
                ORDER BY lower(u.full_name), u.id
                LIMIT 200
                """, (rs, row) -> new Person(rs.getLong(1), rs.getString(2), rs.getString(3),
                sessions.isUserOnline(rs.getLong(1))), viewer, query, query, viewer, viewer);
    }

    public List<Request> incoming(long viewer) {
        return db.query("""
                SELECT f.id, u.username, u.full_name, f.created_at FROM friend_requests f
                JOIN users u ON u.id = f.sender_id
                WHERE f.receiver_id = ? AND f.status = 'PENDING' AND u.deleted_at IS NULL
                ORDER BY f.created_at DESC, f.id DESC
                """, (rs, row) -> new Request(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getObject(4, OffsetDateTime.class).toString()), viewer);
    }

    public Person directPeer(long viewer, String username) {
        UserRecord user = peer(viewer, username);
        if (users.isBlockedEitherWay(viewer, user.id())) {
            throw new IllegalStateException("Không thể mở cuộc trò chuyện với tài khoản này.");
        }
        return new Person(user.id(), user.username(), user.fullName(), !user.locked() && sessions.isUserOnline(user.id()));
    }

    public List<Person> directPeers(long viewer) {
        return db.query("""
                SELECT u.id, u.username, u.full_name, u.is_locked FROM users u
                JOIN (
                    SELECT receiver_id AS peer FROM direct_messages WHERE sender_id = ?
                    UNION SELECT sender_id FROM direct_messages WHERE receiver_id = ?
                    UNION SELECT user_high_id FROM friendships WHERE user_low_id = ?
                    UNION SELECT user_low_id FROM friendships WHERE user_high_id = ?
                ) p ON p.peer = u.id
                WHERE u.deleted_at IS NULL ORDER BY lower(u.full_name), u.id
                """, (rs, row) -> new Person(rs.getLong(1), rs.getString(2), rs.getString(3),
                !rs.getBoolean(4) && sessions.isUserOnline(rs.getLong(1))), viewer, viewer, viewer, viewer);
    }

    @Transactional
    public void invite(long viewer, String username) {
        long peer = peer(viewer, username).id();
        users.lockPair(viewer, peer);
        requirePairAvailable(viewer, peer);
        if (users.areFriends(viewer, peer)) throw new IllegalStateException("Hai tài khoản đã là bạn bè.");
        int inserted = db.update("""
                INSERT INTO friend_requests (sender_id, receiver_id) VALUES (?, ?) ON CONFLICT DO NOTHING
                """, viewer, peer);
        if (inserted == 0) throw new IllegalStateException("Đã có lời mời đang chờ giữa hai tài khoản.");
    }

    @Transactional
    public boolean respond(long viewer, long requestId, boolean accept) {
        var senders = db.queryForList("""
                SELECT sender_id FROM friend_requests WHERE id = ? AND receiver_id = ? AND status = 'PENDING'
                """, Long.class, requestId, viewer);
        if (senders.isEmpty()) return false;
        long sender = senders.getFirst();
        users.lockPair(viewer, sender);
        if (accept) requirePairAvailable(viewer, sender);
        int changed = db.update("""
                UPDATE friend_requests SET status = ?, responded_at = clock_timestamp()
                WHERE id = ? AND receiver_id = ? AND status = 'PENDING'
                """, accept ? "ACCEPTED" : "REJECTED", requestId, viewer);
        if (changed == 0) return false;
        if (accept) {
            db.update("""
                    INSERT INTO friendships (user_low_id, user_high_id) VALUES (?, ?) ON CONFLICT DO NOTHING
                    """, Math.min(viewer, sender), Math.max(viewer, sender));
        }
        return true;
    }

    @Transactional
    public boolean unfriend(long viewer, String username) {
        long peer = peer(viewer, username).id();
        users.lockPair(viewer, peer);
        return removeFriendship(viewer, peer) > 0;
    }

    @Transactional
    public void block(long viewer, String username) {
        long peer = peer(viewer, username).id();
        users.lockPair(viewer, peer);
        db.update("INSERT INTO user_blocks (blocker_id, blocked_id) VALUES (?, ?) ON CONFLICT DO NOTHING", viewer, peer);
        removeFriendship(viewer, peer);
        db.update("""
                UPDATE friend_requests SET status = 'CANCELLED', responded_at = clock_timestamp()
                WHERE status = 'PENDING' AND ((sender_id = ? AND receiver_id = ?) OR (sender_id = ? AND receiver_id = ?))
                """, viewer, peer, peer, viewer);
    }

    private int removeFriendship(long viewer, long peer) {
        return db.update("DELETE FROM friendships WHERE user_low_id = ? AND user_high_id = ?",
                Math.min(viewer, peer), Math.max(viewer, peer));
    }

    private UserRecord peer(long viewer, String username) {
        UserRecord peer = users.findActiveUserByUsername(username.strip().replaceFirst("^@", ""))
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản."));
        if (peer.id() == viewer) throw new IllegalArgumentException("Không thể thao tác với chính mình.");
        return peer;
    }

    private void requirePairAvailable(long viewer, long peer) {
        Integer valid = db.queryForObject("""
                SELECT count(*) FROM users WHERE id IN (?, ?) AND deleted_at IS NULL AND NOT is_locked
                """, Integer.class, viewer, peer);
        if (valid == null || valid != 2 || users.isBlockedEitherWay(viewer, peer)) {
            throw new IllegalStateException("Không thể kết bạn giữa hai tài khoản này.");
        }
    }
}
