package com.chatsystem.server.service;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.chatsystem.server.repository.DirectMessageRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class GroupsService {
    public record Group(long id, String name, boolean encrypted, int version, long creatorId) {}
    public record Member(long id, String username, String name, String role, @JsonIgnore OffsetDateTime joinedAt) {}
    public record PublicKey(long id, long userId, String publicKey) {}
    public record Envelope(int version, byte[] wrappedKey) {}
    public record KeyPlan(int version, List<PublicKey> publicKeys) {}
    public record WrappedKey(long publicKeyId, byte[] wrappedKey) {}
    public record Message(long id, long senderId, String senderUsername, String senderName, String sentAt,
                          String content, byte[] ciphertext, byte[] nonce, Integer keyVersion) {}
    public record Snapshot(Group group, List<Member> members, List<Envelope> envelopes, List<Message> messages) {}

    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;
    private final DirectMessageRepository users;

    public GroupsService(JdbcTemplate db, DirectMessageRepository users) {
        this.db = db;
        this.named = new NamedParameterJdbcTemplate(db);
        this.users = users;
    }

    public List<Group> list(long viewer) {
        return db.query("""
                SELECT g.id, g.name, g.is_encrypted, g.created_by,
                    coalesce((SELECT max(v.key_version) FROM group_key_versions v WHERE v.group_id = g.id), 0) AS version
                FROM chat_groups g JOIN group_members m ON m.group_id = g.id
                WHERE m.user_id = ? AND m.left_at IS NULL ORDER BY g.created_at DESC, g.id DESC
                """, (rs, row) -> new Group(rs.getLong("id"), rs.getString("name"), rs.getBoolean("is_encrypted"),
                rs.getInt("version"), rs.getLong("created_by")), viewer);
    }

    @Transactional
    public long create(long viewer, String name, List<String> usernames, UUID requestId) {
        String title = validName(name);
        var previous = db.queryForList("SELECT id FROM chat_groups WHERE created_by = ? AND client_request_id = ?",
                Long.class, viewer, requestId);
        if (!previous.isEmpty()) return previous.getFirst();
        List<Long> initial = resolveUsers(usernames);
        if (initial.isEmpty() || initial.contains(viewer)) {
            throw new IllegalArgumentException("Chọn ít nhất một thành viên khác.");
        }
        var usersToLock = new ArrayList<>(initial);
        usersToLock.add(viewer);
        lockUsers(usersToLock);
        requireAvailable(usersToLock);
        var saved = db.queryForList("""
                INSERT INTO chat_groups (name, created_by, client_request_id) VALUES (?, ?, ?)
                ON CONFLICT (created_by, client_request_id) DO NOTHING RETURNING id
                """, Long.class, title, viewer, requestId);
        if (saved.isEmpty()) {
            return db.queryForObject("SELECT id FROM chat_groups WHERE created_by = ? AND client_request_id = ?",
                    Long.class, viewer, requestId);
        }
        long groupId = saved.getFirst();
        db.update("INSERT INTO group_members (group_id, user_id, role) VALUES (?, ?, 'ADMIN')", groupId, viewer);
        for (long member : initial) addMember(groupId, member);
        return groupId;
    }

    @Transactional
    public void rename(long viewer, long id, String name) {
        lockGroup(id, true);
        requireMember(viewer, members(id));
        db.update("UPDATE chat_groups SET name = ? WHERE id = ?", validName(name), id);
    }

    @Transactional
    public void promote(long viewer, long id, String username) {
        lockGroup(id, true);
        List<Member> members = members(id);
        requireAdmin(requireMember(viewer, members));
        Member target = memberByUsername(members, username);
        db.update("UPDATE group_members SET role = 'ADMIN' WHERE group_id = ? AND user_id = ?", id, target.id());
    }

    @Transactional
    public KeyPlan plan(long viewer, long id, String action, List<String> usernames) {
        Group group = lockGroup(id, false);
        MembershipChange change = membershipChange(group, viewer, action, usernames);
        boolean rotate = group.encrypted() || action.equals("ENABLE");
        return new KeyPlan(group.version(), rotate ? keysFor(change.remaining()) : List.of());
    }

    @Transactional
    public Group changeMembership(long viewer, long id, String action, List<String> usernames,
                                  int expectedVersion, List<WrappedKey> envelopes) {
        Group group = lockGroup(id, true);
        MembershipChange change = membershipChange(group, viewer, action, usernames);
        boolean rotate = group.encrypted() || action.equals("ENABLE");
        lockUsers(change.remaining());
        requireAvailable(change.added());
        if (rotate) {
            if (expectedVersion != group.version()) throw staleKeys();
            validateEnvelopes(keysFor(change.remaining()), envelopes);
        } else if (!envelopes.isEmpty()) {
            throw new IllegalArgumentException("Nhóm chưa bật mã hóa.");
        }

        for (long added : change.added()) addMember(id, added);
        if (change.removed() != null) {
            db.update("UPDATE group_members SET left_at = clock_timestamp() WHERE group_id = ? AND user_id = ?",
                    id, change.removed());
        }
        if (action.equals("ENABLE")) db.update("UPDATE chat_groups SET is_encrypted = true WHERE id = ?", id);
        int version = group.version();
        if (rotate) {
            version++;
            db.update("INSERT INTO group_key_versions (group_id, key_version, created_at) VALUES (?, ?, clock_timestamp())",
                    id, version);
            for (WrappedKey envelope : envelopes) {
                db.update("""
                        INSERT INTO group_key_envelopes (group_id, key_version, user_public_key_id, encrypted_group_key)
                        VALUES (?, ?, ?, ?)
                        """, id, version, envelope.publicKeyId(), envelope.wrappedKey());
            }
        }
        return new Group(id, group.name(), rotate, version, group.creatorId());
    }

    @Transactional
    public long registerKey(long viewer, String value) {
        RSAPublicKey key = decodePublicKey(value);
        String normalized = Base64.getEncoder().encodeToString(key.getEncoded());
        lockUsers(List.of(viewer));
        var previous = db.queryForList("""
                SELECT id FROM user_public_keys WHERE user_id = ? AND public_key = ? AND revoked_at IS NULL
                """, Long.class, viewer, normalized);
        if (!previous.isEmpty()) return previous.getFirst();
        return db.queryForObject("INSERT INTO user_public_keys (user_id, public_key) VALUES (?, ?) RETURNING id",
                Long.class, viewer, normalized);
    }

    @Transactional
    public Snapshot history(long viewer, long id, long keyId) {
        Group group = lockGroup(id, false);
        List<Member> members = members(id);
        Member actor = requireMember(viewer, members);
        var envelopes = db.query("""
                SELECT e.key_version, e.encrypted_group_key
                FROM group_key_envelopes e
                JOIN user_public_keys k ON k.id = e.user_public_key_id
                JOIN group_key_versions v ON v.group_id = e.group_id AND v.key_version = e.key_version
                WHERE e.group_id = ? AND k.id = ? AND k.user_id = ? AND k.revoked_at IS NULL
                  AND v.created_at >= ?
                ORDER BY e.key_version
                """, (rs, row) -> new Envelope(rs.getInt(1), rs.getBytes(2)), id, keyId, viewer, actor.joinedAt());
        var messages = db.query("""
                SELECT m.id, m.sender_id, u.username, u.full_name, m.sent_at, m.content, m.ciphertext, m.nonce, m.key_version
                FROM group_messages m JOIN users u ON u.id = m.sender_id
                WHERE m.group_id = ? AND (m.key_version IS NULL OR m.sent_at >= ?)
                  AND NOT EXISTS (SELECT FROM group_message_hidden h WHERE h.message_id = m.id AND h.user_id = ?)
                ORDER BY m.sent_at, m.id
                """, (rs, row) -> new Message(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getObject(5, OffsetDateTime.class).toString(), rs.getString(6), rs.getBytes(7), rs.getBytes(8),
                rs.getObject(9, Integer.class)), id, actor.joinedAt(), viewer);
        return new Snapshot(group, members, envelopes, messages);
    }

    @Transactional
    public long send(long viewer, long id, UUID requestId, String content, byte[] ciphertext, byte[] nonce, Integer version) {
        Group group = lockGroup(id, true);
        requireMember(viewer, members(id));
        var previous = db.queryForList("""
                SELECT id FROM group_messages WHERE group_id = ? AND sender_id = ? AND client_request_id = ?
                """, Long.class, id, viewer, requestId);
        if (!previous.isEmpty()) return previous.getFirst();

        if (group.encrypted()) {
            if (version == null || version != group.version()) throw staleKeys();
            if (content != null || ciphertext == null || ciphertext.length < 17 || ciphertext.length > 80_000
                    || nonce == null || nonce.length != 12) {
                throw new IllegalArgumentException("Gói tin mã hóa không hợp lệ.");
            }
            boolean formerMemberHasKey = Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS (
                        SELECT FROM group_key_envelopes e
                        JOIN user_public_keys k ON k.id = e.user_public_key_id
                        LEFT JOIN group_members m ON m.group_id = e.group_id AND m.user_id = k.user_id
                        JOIN users u ON u.id = k.user_id
                        WHERE e.group_id = ? AND e.key_version = ?
                          AND (m.user_id IS NULL OR m.left_at IS NOT NULL OR u.deleted_at IS NOT NULL OR k.revoked_at IS NOT NULL)
                    )
                    """, Boolean.class, id, version));
            if (formerMemberHasKey) throw staleKeys();
        } else if (content == null || content.isBlank() || content.length() > 20_000
                || ciphertext != null || nonce != null || version != null) {
            throw new IllegalArgumentException("Nội dung tin nhóm không hợp lệ.");
        }
        return db.queryForObject("""
                INSERT INTO group_messages (group_id, sender_id, content, ciphertext, nonce, key_version, client_request_id,
                                            sent_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, clock_timestamp()) RETURNING id
                """, Long.class, id, viewer, content, ciphertext, nonce, version, requestId);
    }

    private Group lockGroup(long id, boolean write) {
        var groups = db.query("""
                SELECT id, name, is_encrypted, created_by FROM chat_groups WHERE id = ?
                """ + (write ? " FOR UPDATE" : " FOR SHARE"),
                (rs, row) -> new Group(rs.getLong(1), rs.getString(2), rs.getBoolean(3), 0, rs.getLong(4)), id);
        if (groups.isEmpty()) throw new IllegalArgumentException("Không tìm thấy nhóm.");
        Group group = groups.getFirst();
        int version = db.queryForObject("SELECT coalesce(max(key_version), 0) FROM group_key_versions WHERE group_id = ?",
                Integer.class, id);
        return new Group(id, group.name(), group.encrypted(), version, group.creatorId());
    }

    private List<Member> members(long id) {
        return db.query("""
                SELECT u.id, u.username, u.full_name, m.role, m.joined_at
                FROM group_members m JOIN users u ON u.id = m.user_id
                WHERE m.group_id = ? AND m.left_at IS NULL AND u.deleted_at IS NULL
                ORDER BY m.joined_at, u.id
                """, (rs, row) -> new Member(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getObject(5, OffsetDateTime.class)), id);
    }

    private record MembershipChange(List<Long> remaining, List<Long> added, Long removed) {}

    private MembershipChange membershipChange(Group group, long viewer, String action, List<String> usernames) {
        List<Member> members = members(group.id());
        Member actor = requireMember(viewer, members);
        List<Long> remaining = new ArrayList<>(members.stream().map(Member::id).toList());
        List<Long> added = List.of();
        Long removed = null;
        switch (action) {
            case "ENABLE", "ROTATE" -> {
                requireAdmin(actor);
                if (action.equals("ENABLE") == group.encrypted()) {
                    throw new IllegalStateException("Trạng thái mã hóa của nhóm đã thay đổi.");
                }
            }
            case "ADD" -> {
                added = resolveUsers(usernames);
                if (added.isEmpty() || added.stream().anyMatch(remaining::contains)) {
                    throw new IllegalArgumentException("Chọn tài khoản chưa là thành viên.");
                }
                remaining.addAll(added);
            }
            case "REMOVE", "LEAVE" -> {
                if (action.equals("REMOVE")) requireAdmin(actor);
                if (action.equals("REMOVE") && usernames.size() != 1) {
                    throw new IllegalArgumentException("Chọn một thành viên để xóa.");
                }
                Member target = action.equals("LEAVE") ? actor : memberByUsername(members, usernames.getFirst());
                boolean hasAdmin = members.stream().anyMatch(m -> m.id() != target.id() && m.role().equals("ADMIN"));
                if (!hasAdmin) throw new IllegalStateException("Nhóm phải còn ít nhất một quản trị viên.");
                removed = target.id();
                remaining.remove(removed);
            }
            default -> throw new IllegalArgumentException("Thao tác nhóm không hợp lệ.");
        }
        return new MembershipChange(remaining, added, removed);
    }

    private List<Long> resolveUsers(List<String> usernames) {
        var ids = new LinkedHashSet<Long>();
        if (usernames.size() > 100) throw new IllegalArgumentException("Mỗi lần có thể thêm tối đa 100 thành viên.");
        for (String raw : usernames) {
            String username = raw.strip().replaceFirst("^@", "");
            var account = users.findActiveUserByUsername(username)
                    .filter(user -> !user.locked())
                    .orElseThrow(() -> new IllegalArgumentException("Tài khoản không khả dụng: @" + username));
            if (!ids.add(account.id())) throw new IllegalArgumentException("Thành viên bị trùng: @" + username);
        }
        return List.copyOf(ids);
    }

    private void addMember(long group, long user) {
        db.update("""
                INSERT INTO group_members (group_id, user_id, joined_at) VALUES (?, ?, clock_timestamp())
                ON CONFLICT (group_id, user_id) DO UPDATE
                  SET left_at = NULL, joined_at = excluded.joined_at, role = 'MEMBER'
                WHERE group_members.left_at IS NOT NULL
                """, group, user);
    }

    private void lockUsers(List<Long> ids) {
        named.queryForList("SELECT id FROM users WHERE id IN (:ids) ORDER BY id FOR UPDATE", Map.of("ids", ids), Long.class);
    }

    private void requireAvailable(List<Long> ids) {
        if (ids.isEmpty()) return;
        Integer count = named.queryForObject("""
                SELECT count(*) FROM users WHERE id IN (:ids) AND NOT is_locked AND deleted_at IS NULL
                """, Map.of("ids", ids), Integer.class);
        if (count == null || count != ids.size()) throw new IllegalStateException("Tài khoản thành viên không khả dụng.");
    }

    private List<PublicKey> keysFor(List<Long> ids) {
        List<PublicKey> keys = named.query("""
                SELECT id, user_id, public_key FROM user_public_keys
                WHERE user_id IN (:ids) AND revoked_at IS NULL ORDER BY user_id, id
                """, Map.of("ids", ids), (rs, row) -> new PublicKey(rs.getLong(1), rs.getLong(2), rs.getString(3)))
                .stream().filter(key -> {
                    try {
                        decodePublicKey(key.publicKey());
                        return true;
                    } catch (IllegalArgumentException ex) {
                        return false;
                    }
                }).toList();
        var registered = keys.stream().map(PublicKey::userId).collect(java.util.stream.Collectors.toSet());
        if (!registered.containsAll(ids)) throw new IllegalStateException("Mỗi thành viên cần đăng nhập để đăng ký khóa mã hóa.");
        return keys;
    }

    private void validateEnvelopes(List<PublicKey> keys, List<WrappedKey> envelopes) {
        Map<Long, Integer> expected = new HashMap<>();
        for (PublicKey key : keys) {
            expected.put(key.id(), decodePublicKey(key.publicKey()).getModulus().bitLength() / 8);
        }
        for (WrappedKey envelope : envelopes) {
            Integer length = expected.remove(envelope.publicKeyId());
            if (length == null || envelope.wrappedKey() == null || envelope.wrappedKey().length != length) throw staleKeys();
        }
        if (!expected.isEmpty()) throw staleKeys();
    }

    private static RSAPublicKey decodePublicKey(String value) {
        try {
            byte[] der = Base64.getDecoder().decode(value);
            var key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            int bits = key.getModulus().bitLength();
            if (bits == 2048 || bits == 3072 || bits == 4096) return key;
        } catch (GeneralSecurityException | IllegalArgumentException | ClassCastException ex) {
            throw new IllegalArgumentException("Khóa RSA công khai không hợp lệ.");
        }
        throw new IllegalArgumentException("Khóa RSA công khai không hợp lệ.");
    }

    private static Member requireMember(long viewer, List<Member> members) {
        return members.stream().filter(member -> member.id() == viewer).findFirst()
                .orElseThrow(() -> new IllegalStateException("Bạn không phải thành viên hiện tại của nhóm."));
    }

    private static Member memberByUsername(List<Member> members, String username) {
        String clean = username.strip().replaceFirst("^@", "");
        return members.stream().filter(member -> member.username().equalsIgnoreCase(clean)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy thành viên đang hoạt động."));
    }

    private static void requireAdmin(Member member) {
        if (!member.role().equals("ADMIN")) throw new IllegalStateException("Chỉ quản trị viên nhóm được thực hiện.");
    }

    private static String validName(String raw) {
        String name = raw.strip();
        if (name.isEmpty() || name.length() > 120) throw new IllegalArgumentException("Tên nhóm phải có từ 1 đến 120 ký tự.");
        return name;
    }

    private static IllegalStateException staleKeys() {
        return new IllegalStateException("Khóa nhóm hoặc danh sách thành viên đã thay đổi. Hãy tải lại và thử lại.");
    }
}
