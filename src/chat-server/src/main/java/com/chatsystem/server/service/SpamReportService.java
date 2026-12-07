package com.chatsystem.server.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class SpamReportService {
    private final JdbcTemplate db;

    public SpamReportService(JdbcTemplate db) {
        this.db = db;
    }

    public long report(long reporter, String username, long messageId, String rawReason) {
        String reason = rawReason.strip();
        if (reason.isBlank() || reason.length() > 1000) {
            throw new IllegalArgumentException("Lý do báo cáo phải có từ 1 đến 1000 ký tự.");
        }
        String peer = username.strip().replaceFirst("^@", "");
        var ids = db.queryForList("""
                INSERT INTO spam_reports (reporter_id, reported_user_id, direct_message_id, reason, message_snapshot)
                SELECT d.receiver_id, d.sender_id, d.id, ?, d.content
                FROM direct_messages d JOIN users u ON u.id = d.sender_id
                WHERE d.receiver_id = ? AND lower(u.username) = lower(?)
                  AND (? = 0 OR d.id = ?)
                  AND NOT EXISTS (
                      SELECT FROM direct_message_hidden h WHERE h.message_id = d.id AND h.user_id = d.receiver_id
                  )
                ORDER BY d.sent_at DESC, d.id DESC LIMIT 1 RETURNING id
                """, Long.class, reason, reporter, peer, messageId, messageId);
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy tin nhắn đã nhận của người dùng này.");
        }
        return ids.getFirst();
    }
}
