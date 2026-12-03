package com.chatsystem.server.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TcpSessions {
    public record Account(long id, String username, String fullName, String role) {}
    private record Credential(Account account, String hash) {}

    private final JdbcTemplate db;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, Account> sessions = new ConcurrentHashMap<>();

    public TcpSessions(JdbcTemplate db) {
        this.db = db;
    }

    public String login(String username, String password) {
        var credentials = db.query("""
                SELECT id, username, full_name, role, password_hash FROM users
                WHERE lower(username) = lower(?) AND deleted_at IS NULL AND NOT is_locked
                """, (rs, row) -> new Credential(
                new Account(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), rs.getString(5)),
                username.strip().replaceFirst("^@", ""));
        if (credentials.isEmpty() || !matches(password, credentials.getFirst().hash())) {
            throw new IllegalArgumentException("Tên đăng nhập hoặc mật khẩu không hợp lệ.");
        }

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(token, credentials.getFirst().account());
        return token;
    }

    public Account require(String token) {
        Account account = sessions.get(token);
        if (account != null && Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT FROM users WHERE id = ? AND username = ?
                               AND deleted_at IS NULL AND NOT is_locked)
                """, Boolean.class, account.id(), account.username()))) {
            return account;
        }
        logout(token);
        throw new IllegalStateException("Phiên đã hết hạn. Vui lòng đăng nhập lại.");
    }

    public boolean online(long userId) {
        return sessions.values().stream().anyMatch(account -> account.id() == userId);
    }

    public void logout(String token) {
        if (token != null) sessions.remove(token);
    }

    private static boolean matches(String password, String hash) {
        if (password.length() > 1024 || !hash.startsWith("{pbkdf2@sha256$") || !hash.endsWith("}")) {
            return false;
        }
        try {
            String[] parts = hash.substring(1, hash.length() - 1).split("\\$");
            if (parts.length != 4) return false;
            int iterations = Integer.parseInt(parts[1]);
            if (iterations < 1 || iterations > 2_000_000) return false;
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            if (expected.length != 32) return false;
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            try {
                byte[] actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                        .generateSecret(spec).getEncoded();
                return MessageDigest.isEqual(expected, actual);
            } finally {
                spec.clearPassword();
            }
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            return false;
        }
    }
}
