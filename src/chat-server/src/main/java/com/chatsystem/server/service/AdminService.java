package com.chatsystem.server.service;

import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.security.PasswordHasher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

@Service
public class AdminService {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final JdbcTemplate db;
    private final AuthSessionManager sessions;
    private final PasswordHasher passwords;
    private final UserProfileService profiles;

    public AdminService(JdbcTemplate db, AuthSessionManager sessions, PasswordHasher passwords,
                        UserProfileService profiles) {
        this.db = db;
        this.sessions = sessions;
        this.passwords = passwords;
        this.profiles = profiles;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> snapshot() {
        var users = db.queryForList("""
                SELECT id, username, full_name, email, address, date_of_birth::text, gender, role,
                       (created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS created_at,
                       is_locked, deleted_at IS NOT NULL AS deleted
                FROM users ORDER BY id
                """);
        for (var user : users) {
            user.put("online", !Boolean.TRUE.equals(user.get("deleted")) && !Boolean.TRUE.equals(user.get("is_locked"))
                    && sessions.isUserOnline(((Number) user.get("id")).longValue()));
        }
        return Map.of(
                "users", users,
                "logins", db.queryForList("""
                        SELECT l.id, l.user_id, u.username, u.full_name, l.ip_address,
                               (l.login_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS login_at,
                               (l.logout_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS logout_at
                        FROM login_history l JOIN users u ON u.id = l.user_id
                        ORDER BY l.login_at DESC, l.id DESC
                        """),
                "friendships", db.queryForList("""
                        SELECT user_low_id, user_high_id,
                               (f.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date::text AS created_on
                        FROM friendships f
                        JOIN users lo ON lo.id = f.user_low_id AND lo.deleted_at IS NULL
                        JOIN users hi ON hi.id = f.user_high_id AND hi.deleted_at IS NULL
                        ORDER BY user_low_id, user_high_id
                        """),
                "groups", db.queryForList("""
                        SELECT id, name, created_by, is_encrypted,
                               (created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS created_at
                        FROM chat_groups ORDER BY id
                        """),
                "members", db.queryForList("""
                        SELECT group_id, user_id, gm.role, u.role AS system_role,
                               (joined_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS joined_at,
                               (left_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS left_at,
                               left_at IS NULL AND u.deleted_at IS NULL AS current_member
                        FROM group_members gm JOIN users u ON u.id = gm.user_id
                        ORDER BY group_id, joined_at, user_id
                        """),
                "reports", db.queryForList("""
                        SELECT s.id, s.reporter_id, s.reported_user_id, s.direct_message_id,
                               s.reason, s.message_snapshot, s.status, resolver.username AS resolved_by,
                               (s.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS created_at,
                               (s.resolved_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS resolved_at,
                               (d.sent_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS message_sent_at
                        FROM spam_reports s
                        LEFT JOIN direct_messages d ON d.id = s.direct_message_id
                        LEFT JOIN users resolver ON resolver.id = s.resolved_by
                        ORDER BY s.created_at DESC, s.id DESC
                        """),
                "monthlyActivity", db.queryForList("""
                        SELECT EXTRACT(YEAR FROM local_month)::int AS year,
                               EXTRACT(MONTH FROM local_month)::int AS month,
                               COUNT(DISTINCT user_id)::int AS count
                        FROM (
                            SELECT date_trunc('month', opened_at AT TIME ZONE 'Asia/Ho_Chi_Minh') AS local_month,
                                   user_id
                            FROM app_open_events
                        ) events GROUP BY local_month ORDER BY local_month
                        """));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> activity(String rawFrom, String rawTo) {
        var from = parseDate(rawFrom);
        var to = parseDate(rawTo);
        if (to.isBefore(from)) throw new IllegalArgumentException("Ngày kết thúc phải từ ngày bắt đầu.");
        var start = from.atStartOfDay(VN).toOffsetDateTime();
        var end = to.plusDays(1).atStartOfDay(VN).toOffsetDateTime();
        return db.queryForList("""
                WITH opens AS (
                    SELECT user_id, count(*) AS count FROM app_open_events
                    WHERE opened_at >= ? AND opened_at < ? GROUP BY user_id
                ), direct AS (
                    SELECT sender_id, count(DISTINCT receiver_id) AS count FROM direct_messages
                    WHERE sent_at >= ? AND sent_at < ? GROUP BY sender_id
                ), groups AS (
                    SELECT sender_id, count(DISTINCT group_id) AS count FROM group_messages
                    WHERE sent_at >= ? AND sent_at < ? GROUP BY sender_id
                )
                SELECT u.id, u.username, u.full_name, u.is_locked, u.deleted_at IS NOT NULL AS deleted,
                       (u.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::text AS created_at,
                       COALESCE(o.count, 0) AS opens, COALESCE(d.count, 0) AS direct,
                       COALESCE(g.count, 0) AS groups
                FROM users u
                LEFT JOIN opens o ON o.user_id = u.id
                LEFT JOIN direct d ON d.sender_id = u.id
                LEFT JOIN groups g ON g.sender_id = u.id
                WHERE u.role = 'USER' AND (o.count IS NOT NULL OR d.count IS NOT NULL OR g.count IS NOT NULL)
                ORDER BY u.id
                """, start, end, start, end, start, end);
    }

    @Transactional
    public void updateUser(long userId, String rawUsername, String fullName, String email,
                           String address, String birth, String gender) {
        String username = rawUsername.strip();
        AccountRegistrationService.validateUsername(username);
        profiles.updateProfile(userId, fullName, email, address, birth, gender);
        try {
            db.update("UPDATE users SET username = ? WHERE id = ?", username, userId);
        } catch (DuplicateKeyException ex) {
            throw new IllegalArgumentException("Tên đăng nhập đã được sử dụng.");
        }
    }

    @Transactional
    public void setLocked(long adminId, long userId, boolean locked, long reportId) {
        if (adminId == userId && locked) {
            throw new IllegalArgumentException("Không thể tự khóa tài khoản đang quản trị.");
        }
        requireWritten(db.update("""
                UPDATE users SET is_locked = ?, updated_at = GREATEST(created_at, now())
                WHERE id = ? AND deleted_at IS NULL
                """, locked, userId));
        if (reportId > 0 && locked) {
            db.update("""
                    UPDATE spam_reports SET status = 'RESOLVED', resolved_by = ?, resolved_at = GREATEST(now(), created_at)
                    WHERE id = ? AND reported_user_id = ? AND status = 'PENDING'
                    """, adminId, reportId, userId);
        }
        if (locked) endSessions(userId);
    }

    @Transactional
    public void setReportedUserLocked(long adminId, long reportId, boolean locked) {
        var targets = db.queryForList("SELECT reported_user_id FROM spam_reports WHERE id = ?", Long.class, reportId);
        if (targets.isEmpty()) throw new IllegalArgumentException("Không tìm thấy báo cáo.");
        setLocked(adminId, targets.getFirst(), locked, reportId);
    }

    @Transactional
    public void deleteUser(long adminId, long userId) {
        if (adminId == userId) throw new IllegalArgumentException("Không thể xóa tài khoản đang quản trị.");
        db.queryForList("""
                SELECT g.id FROM chat_groups g JOIN group_members m ON m.group_id = g.id
                WHERE m.user_id = ? AND m.left_at IS NULL ORDER BY g.id FOR UPDATE OF g
                """, Long.class, userId);
        requireWritten(db.update("""
                UPDATE users SET deleted_at = GREATEST(created_at, now()), updated_at = GREATEST(created_at, now())
                WHERE id = ? AND deleted_at IS NULL
                """, userId));
        // Preserve history and give any group with remaining members a current administrator.
        db.update("""
                WITH replacements AS (
                    SELECT DISTINCT ON (m.group_id) m.group_id, m.user_id
                    FROM group_members gone
                    JOIN group_members m ON m.group_id = gone.group_id AND m.left_at IS NULL
                    JOIN users u ON u.id = m.user_id AND u.deleted_at IS NULL
                    WHERE gone.user_id = ? AND gone.left_at IS NULL AND gone.role = 'ADMIN'
                      AND NOT EXISTS (
                          SELECT FROM group_members a JOIN users active ON active.id = a.user_id
                          WHERE a.group_id = m.group_id AND a.role = 'ADMIN'
                            AND a.left_at IS NULL AND active.deleted_at IS NULL
                      )
                    ORDER BY m.group_id, u.is_locked, m.joined_at, m.user_id
                )
                UPDATE group_members m SET role = 'ADMIN'
                FROM replacements r WHERE m.group_id = r.group_id AND m.user_id = r.user_id
                """, userId);
        db.update("UPDATE group_members SET left_at = GREATEST(joined_at, now()) WHERE user_id = ? AND left_at IS NULL",
                userId);
        db.update("""
                UPDATE friend_requests SET status = 'CANCELLED', responded_at = GREATEST(created_at, now())
                WHERE status = 'PENDING' AND (sender_id = ? OR receiver_id = ?)
                """, userId, userId);
        endSessions(userId);
    }

    @Transactional
    public void setPassword(long userId, String password) {
        if (password.isBlank() || password.length() < 8 || password.length() > 128) {
            throw new IllegalArgumentException("Mật khẩu phải có từ 8 đến 128 ký tự.");
        }
        requireWritten(db.update("""
                UPDATE users SET password_hash = ?, updated_at = GREATEST(created_at, now())
                WHERE id = ? AND deleted_at IS NULL
                """, passwords.hash(password), userId));
        endSessions(userId);
    }

    private void endSessions(long userId) {
        db.update("""
                UPDATE login_history SET logout_at = GREATEST(login_at, now())
                WHERE user_id = ? AND logout_at IS NULL
                """, userId);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sessions.invalidateAllForUser(userId);
            }
        });
    }

    private static void requireWritten(int updated) {
        if (updated != 1) throw new IllegalArgumentException("Không tìm thấy tài khoản đang hoạt động.");
    }

    private static LocalDate parseDate(String raw) {
        try {
            LocalDate date = LocalDate.parse(raw);
            if (date.getYear() >= 1900 && date.getYear() <= 9999) return date;
        } catch (DateTimeParseException ignored) {
        }
        throw new IllegalArgumentException("Ngày phải có định dạng yyyy-MM-dd.");
    }
}
