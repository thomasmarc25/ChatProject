package com.chatsystem.server.repository;

import com.chatsystem.server.dto.RegisteredUserDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

/**
 * PostgreSQL data-access layer for user account registration and authentication
 * against the authoritative {@code users} table in {@code script/01_schema.sql}.
 */
@Repository
public class UserAccountRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /**
     * Internal authentication record including {@code passwordHash} and {@code locked}.
     * Must never be serialized directly to TCP responses.
     */
    public record AuthUserRecord(
            long id,
            String username,
            String passwordHash,
            String fullName,
            String email,
            String address,
            String dateOfBirth,
            String gender,
            String role,
            boolean locked,
            String createdAt
    ) {
        public RegisteredUserDto toPublicDto() {
            return new RegisteredUserDto(
                    id,
                    username,
                    fullName,
                    email,
                    address,
                    dateOfBirth,
                    gender,
                    role,
                    createdAt
            );
        }
    }

    /**
     * Minimal projection including {@code deletedAt} used by soft-deletion checks
     * (Rule 8 of {@code docs/database-design.md}).
     */
    public record UserDeletionRecord(
            long id,
            String username,
            String fullName,
            String email,
            String role,
            String deletedAt
    ) {
    }

    /**
     * Projection returned after persisting {@code users.is_locked} changes.
     */
    public record UserLockRecord(
            long id,
            String username,
            String fullName,
            String email,
            String role,
            boolean locked,
            String updatedAt
    ) {
    }

    private final JdbcTemplate jdbcTemplate;

    public UserAccountRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean existsByUsernameIgnoreCase(String username) {
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM users
                    WHERE LOWER(username) = LOWER(?)
                )
                """,
                Boolean.class,
                username
        );
        return Boolean.TRUE.equals(exists);
    }

    public boolean existsByEmailIgnoreCase(String email) {
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM users
                    WHERE LOWER(email) = LOWER(?)
                )
                """,
                Boolean.class,
                email
        );
        return Boolean.TRUE.equals(exists);
    }

    public boolean existsByEmailIgnoreCaseExcludingUser(String email, long excludeUserId) {
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM users
                    WHERE LOWER(email) = LOWER(?)
                      AND id <> ?
                )
                """,
                Boolean.class,
                email,
                excludeUserId
        );
        return Boolean.TRUE.equals(exists);
    }

    /**
     * Updates ONLY the acting user's permitted self-profile columns ({@code full_name},
     * {@code email}, {@code address}, {@code date_of_birth}, {@code gender}) and refreshes
     * {@code updated_at}. Never modifies {@code username}, {@code password_hash}, {@code role},
     * {@code is_locked}, or {@code deleted_at}.
     */
    public Optional<RegisteredUserDto> updateUserProfile(
            long userId,
            String fullName,
            String email,
            String address,
            LocalDate dateOfBirth,
            String gender
    ) {
        List<RegisteredUserDto> rows = jdbcTemplate.query(
                """
                UPDATE users
                SET full_name     = ?,
                    email         = ?,
                    address       = ?,
                    date_of_birth = ?,
                    gender        = ?,
                    updated_at    = GREATEST(created_at, now())
                WHERE id = ?
                  AND deleted_at IS NULL
                RETURNING id, username, full_name, email, address, date_of_birth, gender, role, created_at
                """,
                (rs, rowNum) -> {
                    Date dob = rs.getDate("date_of_birth");
                    return new RegisteredUserDto(
                            rs.getLong("id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            rs.getString("email"),
                            rs.getString("address"),
                            dob != null ? dob.toLocalDate().toString() : null,
                            rs.getString("gender"),
                            rs.getString("role"),
                            formatTimestamp(rs.getObject("created_at", OffsetDateTime.class), rs.getTimestamp("created_at"))
                    );
                },
                fullName,
                email,
                new SqlParameterValue(Types.VARCHAR, address),
                new SqlParameterValue(Types.DATE, dateOfBirth != null ? Date.valueOf(dateOfBirth) : null),
                gender,
                userId
        );
        return rows.stream().findFirst();
    }

    /**
     * Updates ONLY {@code password_hash} and {@code updated_at} for an active account.
     */
    public boolean updatePasswordHash(long userId, String newPasswordHash) {
        int updated = jdbcTemplate.update(
                """
                UPDATE users
                SET password_hash = ?,
                    updated_at    = GREATEST(created_at, now())
                WHERE id = ?
                  AND deleted_at IS NULL
                """,
                newPasswordHash,
                userId
        );
        return updated == 1;
    }

    public RegisteredUserDto insertUser(
            String username,
            String passwordHash,
            String fullName,
            String email,
            String address,
            LocalDate dateOfBirth,
            String gender
    ) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO users (
                    username,
                    password_hash,
                    full_name,
                    email,
                    address,
                    date_of_birth,
                    gender,
                    role,
                    is_locked
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, 'USER', FALSE)
                RETURNING id, username, full_name, email, address, date_of_birth, gender, role, created_at
                """,
                (rs, rowNum) -> {
                    Date dob = rs.getDate("date_of_birth");
                    return new RegisteredUserDto(
                            rs.getLong("id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            rs.getString("email"),
                            rs.getString("address"),
                            dob != null ? dob.toLocalDate().toString() : null,
                            rs.getString("gender"),
                            rs.getString("role"),
                            formatTimestamp(rs.getObject("created_at", OffsetDateTime.class), rs.getTimestamp("created_at"))
                    );
                },
                username,
                passwordHash,
                fullName,
                email,
                new SqlParameterValue(Types.VARCHAR, address),
                new SqlParameterValue(Types.DATE, dateOfBirth != null ? Date.valueOf(dateOfBirth) : null),
                gender
        );
    }

    public Optional<AuthUserRecord> findActiveByUsernameIgnoreCase(String username) {
        List<AuthUserRecord> rows = jdbcTemplate.query(
                """
                SELECT id,
                       username,
                       password_hash,
                       full_name,
                       email,
                       address,
                       date_of_birth,
                       gender,
                       role,
                       is_locked,
                       created_at
                FROM users
                WHERE LOWER(username) = LOWER(?)
                  AND deleted_at IS NULL
                FOR SHARE
                """,
                UserAccountRepository::mapAuthUser,
                username
        );
        return rows.stream().findFirst();
    }

    public Optional<AuthUserRecord> findActiveByEmailIgnoreCase(String email) {
        List<AuthUserRecord> rows = jdbcTemplate.query(
                """
                SELECT id,
                       username,
                       password_hash,
                       full_name,
                       email,
                       address,
                       date_of_birth,
                       gender,
                       role,
                       is_locked,
                       created_at
                FROM users
                WHERE LOWER(email) = LOWER(?)
                  AND deleted_at IS NULL
                """,
                UserAccountRepository::mapAuthUser,
                email
        );
        return rows.stream().findFirst();
    }

    public Optional<AuthUserRecord> findActiveById(long userId) {
        List<AuthUserRecord> rows = jdbcTemplate.query(
                """
                SELECT id,
                       username,
                       password_hash,
                       full_name,
                       email,
                       address,
                       date_of_birth,
                       gender,
                       role,
                       is_locked,
                       created_at
                FROM users
                WHERE id = ?
                  AND deleted_at IS NULL
                """,
                UserAccountRepository::mapAuthUser,
                userId
        );
        return rows.stream().findFirst();
    }

    public Optional<UserDeletionRecord> lockUserIncludingDeleted(long userId) {
        List<UserDeletionRecord> rows = jdbcTemplate.query(
                """
                SELECT id, username, full_name, email, role, deleted_at
                FROM users
                WHERE id = ?
                FOR NO KEY UPDATE
                """,
                UserAccountRepository::mapDeletionRecord,
                userId
        );
        return rows.stream().findFirst();
    }

    public List<Long> lockActiveGroupIds(long userId) {
        return jdbcTemplate.queryForList(
                """
                SELECT g.id
                FROM chat_groups g
                JOIN group_members gm ON gm.group_id = g.id
                WHERE gm.user_id = ? AND gm.left_at IS NULL
                ORDER BY g.id
                FOR UPDATE OF g
                """,
                Long.class,
                userId
        );
    }

    public List<Long> findActiveGroupIds(long userId) {
        return jdbcTemplate.queryForList(
                "SELECT group_id FROM group_members WHERE user_id = ? AND left_at IS NULL",
                Long.class, userId
        );
    }

    /** Reads the current roster after the caller locks the affected groups. */
    public List<String> findSoleAdminGroupNamesWithOtherActiveMembers(long userId) {
        return jdbcTemplate.queryForList(
                """
                SELECT g.name
                FROM group_members gm
                JOIN chat_groups g ON g.id = gm.group_id
                WHERE gm.user_id = ?
                  AND gm.left_at IS NULL
                  AND gm.role = 'ADMIN'
                  AND EXISTS (
                      SELECT 1
                      FROM group_members other_m
                      JOIN users other_u ON other_u.id = other_m.user_id
                      WHERE other_m.group_id = gm.group_id
                        AND other_m.user_id <> gm.user_id
                        AND other_m.left_at IS NULL
                        AND other_u.deleted_at IS NULL
                  )
                  AND NOT EXISTS (
                      SELECT 1
                      FROM group_members other_admin
                      JOIN users other_au ON other_au.id = other_admin.user_id
                      WHERE other_admin.group_id = gm.group_id
                        AND other_admin.user_id <> gm.user_id
                        AND other_admin.left_at IS NULL
                        AND other_admin.role = 'ADMIN'
                        AND other_au.deleted_at IS NULL
                  )
                ORDER BY g.id ASC
                """,
                String.class,
                userId
        );
    }

    /**
     * Marks all currently active group memberships of a soft-deleted user as left so active
     * group member counts and admin views remain consistent.
     */
    public int markUserLeftAllActiveGroups(long userId) {
        return jdbcTemplate.update(
                """
                UPDATE group_members
                SET left_at = GREATEST(joined_at, clock_timestamp())
                WHERE user_id = ?
                  AND left_at IS NULL
                """,
                userId
        );
    }

    /**
     * Soft-deletes an active user account per Rule 8 of {@code docs/database-design.md} and
     * {@code script/01_schema.sql}: sets {@code users.deleted_at} and {@code users.updated_at}
     * without executing a physical {@code DELETE}, preserving all {@code ON DELETE RESTRICT}
     * historical/audit foreign keys across login, app-open, friendship, message, and spam-report tables.
     */
    public Optional<UserDeletionRecord> softDeleteUser(long userId) {
        List<UserDeletionRecord> rows = jdbcTemplate.query(
                """
                UPDATE users
                SET deleted_at = GREATEST(created_at, now()),
                    updated_at = GREATEST(created_at, now())
                WHERE id = ?
                  AND deleted_at IS NULL
                RETURNING id, username, full_name, email, role, deleted_at
                """,
                UserAccountRepository::mapDeletionRecord,
                userId
        );
        return rows.stream().findFirst();
    }

    /**
     * Persists ONLY {@code is_locked} and {@code updated_at} for an active (non-deleted) account.
     * Shared by both Admin User Management and Admin Spam Report handling.
     */
    public Optional<UserLockRecord> updateLockStatus(long userId, boolean locked) {
        List<UserLockRecord> rows = jdbcTemplate.query(
                """
                UPDATE users
                SET is_locked  = ?,
                    updated_at = GREATEST(created_at, now())
                WHERE id = ?
                  AND deleted_at IS NULL
                RETURNING id, username, full_name, email, role, is_locked, updated_at
                """,
                (rs, rowNum) -> new UserLockRecord(
                        rs.getLong("id"),
                        rs.getString("username"),
                        rs.getString("full_name"),
                        rs.getString("email"),
                        rs.getString("role"),
                        rs.getBoolean("is_locked"),
                        formatTimestamp(
                                rs.getObject("updated_at", OffsetDateTime.class),
                                rs.getTimestamp("updated_at")
                        )
                ),
                locked,
                userId
        );
        return rows.stream().findFirst();
    }

    private static UserDeletionRecord mapDeletionRecord(ResultSet rs, int rowNum) throws SQLException {
        OffsetDateTime deletedOdt = rs.getObject("deleted_at", OffsetDateTime.class);
        Timestamp deletedTs = rs.getTimestamp("deleted_at");
        String deletedAtFormatted = (deletedOdt != null || deletedTs != null)
                ? formatTimestamp(deletedOdt, deletedTs)
                : null;
        return new UserDeletionRecord(
                rs.getLong("id"),
                rs.getString("username"),
                rs.getString("full_name"),
                rs.getString("email"),
                rs.getString("role"),
                deletedAtFormatted
        );
    }

    private static AuthUserRecord mapAuthUser(ResultSet rs, int rowNum) throws SQLException {
        Date dob = rs.getDate("date_of_birth");
        return new AuthUserRecord(
                rs.getLong("id"),
                rs.getString("username"),
                rs.getString("password_hash"),
                rs.getString("full_name"),
                rs.getString("email"),
                rs.getString("address"),
                dob != null ? dob.toLocalDate().toString() : null,
                rs.getString("gender"),
                rs.getString("role"),
                rs.getBoolean("is_locked"),
                formatTimestamp(rs.getObject("created_at", OffsetDateTime.class), rs.getTimestamp("created_at"))
        );
    }

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
