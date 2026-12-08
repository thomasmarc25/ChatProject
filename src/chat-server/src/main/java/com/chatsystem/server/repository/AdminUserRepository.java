package com.chatsystem.server.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * PostgreSQL data-access layer for Admin User Management, directly reusing
 * Query 1 from {@code script/03_admin_queries.sql}.
 */
@Repository
public class AdminUserRepository {

    private static final DateTimeFormatter ISO_LOCAL_DATE_TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    public record AdminUserRow(
            long id,
            String username,
            String fullName,
            String address,
            String dateOfBirth,
            String gender,
            String email,
            String role,
            boolean locked,
            String accountStatus,
            String createdAtVn
    ) {
    }

    public record AdminUserFriendRow(
            long friendUserId,
            String friendUsername,
            String friendFullName,
            String friendEmail,
            boolean friendLocked,
            String friendshipCreatedAtVn
    ) {
    }

    private final JdbcTemplate jdbcTemplate;

    public AdminUserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Reuses Query 1 from {@code script/03_admin_queries.sql}:
     * excludes soft-deleted accounts ({@code deleted_at IS NULL}), restricts to {@code role = 'USER'},
     * filters by search keyword ({@code username} or {@code full_name} ILIKE) and status
     * ({@code ALL}, {@code ACTIVE}, {@code LOCKED}), and sorts by {@code NAME_ASC}, {@code NAME_DESC},
     * {@code CREATED_ASC}, or {@code CREATED_DESC}.
     */
    public List<AdminUserRow> findUsers(String searchKeyword, String statusFilter, String sortBy) {
        String keyword = searchKeyword == null ? "" : searchKeyword.strip();
        String status = statusFilter == null ? "ALL" : statusFilter;
        String sort = sortBy == null ? "CREATED_ASC" : sortBy;

        return jdbcTemplate.query(
                """
                WITH params AS (
                    SELECT
                        ?::TEXT AS search_keyword,
                        ?::TEXT AS status_filter,
                        ?::TEXT AS sort_by
                )
                SELECT
                    u.id,
                    u.username,
                    u.full_name,
                    u.address,
                    u.date_of_birth,
                    u.gender,
                    u.email,
                    u.role,
                    u.is_locked,
                    CASE
                        WHEN u.is_locked THEN 'LOCKED'
                        ELSE 'ACTIVE'
                    END AS account_status,
                    u.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS created_at_vn
                FROM users u
                CROSS JOIN params p
                WHERE u.deleted_at IS NULL
                  AND u.role = 'USER'
                  AND (
                      p.search_keyword = ''
                      OR u.username ILIKE '%' || p.search_keyword || '%'
                      OR u.full_name ILIKE '%' || p.search_keyword || '%'
                  )
                  AND (
                      p.status_filter = 'ALL'
                      OR (p.status_filter = 'ACTIVE' AND u.is_locked = FALSE)
                      OR (p.status_filter = 'LOCKED' AND u.is_locked = TRUE)
                  )
                ORDER BY
                    CASE WHEN p.sort_by = 'NAME_ASC'     THEN u.full_name END ASC,
                    CASE WHEN p.sort_by = 'NAME_DESC'    THEN u.full_name END DESC,
                    CASE WHEN p.sort_by = 'CREATED_ASC'  THEN u.created_at END ASC,
                    CASE WHEN p.sort_by = 'CREATED_DESC' THEN u.created_at END DESC,
                    u.id ASC
                """,
                (rs, rowNum) -> {
                    Date dob = rs.getDate("date_of_birth");
                    LocalDate dobLocal = dob != null ? dob.toLocalDate() : null;
                    LocalDateTime createdVn = rs.getObject("created_at_vn", LocalDateTime.class);
                    if (createdVn == null) {
                        Timestamp ts = rs.getTimestamp("created_at_vn");
                        createdVn = ts != null ? ts.toLocalDateTime() : null;
                    }
                    return new AdminUserRow(
                            rs.getLong("id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            rs.getString("address"),
                            dobLocal != null ? dobLocal.toString() : null,
                            rs.getString("gender"),
                            rs.getString("email"),
                            rs.getString("role"),
                            rs.getBoolean("is_locked"),
                            rs.getString("account_status"),
                            createdVn != null ? createdVn.format(ISO_LOCAL_DATE_TIME) : ""
                    );
                },
                keyword,
                status,
                sort
        );
    }

    /**
     * Reuses Query 2B from {@code script/03_admin_queries.sql}: returns ONLY accepted direct
     * friendships from {@code friendships} for an active target user, excluding soft-deleted
     * friends ({@code friend.deleted_at IS NULL}) and never including {@code PENDING},
     * {@code REJECTED}, or {@code CANCELLED} rows from {@code friend_requests}.
     */
    public List<AdminUserFriendRow> findAcceptedDirectFriends(long targetUserId) {
        return jdbcTemplate.query(
                """
                SELECT
                    friend.id AS friend_user_id,
                    friend.username AS friend_username,
                    friend.full_name AS friend_full_name,
                    friend.email AS friend_email,
                    friend.is_locked AS friend_is_locked,
                    f.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS friendship_created_at_vn
                FROM users tu
                JOIN friendships f
                    ON f.user_low_id = tu.id OR f.user_high_id = tu.id
                JOIN users friend
                    ON friend.id = CASE
                        WHEN f.user_low_id = tu.id THEN f.user_high_id
                        ELSE f.user_low_id
                    END
                WHERE tu.id = ?
                  AND tu.deleted_at IS NULL
                  AND friend.deleted_at IS NULL
                ORDER BY friend.full_name ASC, friend.id ASC
                """,
                (rs, rowNum) -> {
                    LocalDateTime createdVn = rs.getObject("friendship_created_at_vn", LocalDateTime.class);
                    if (createdVn == null) {
                        Timestamp ts = rs.getTimestamp("friendship_created_at_vn");
                        createdVn = ts != null ? ts.toLocalDateTime() : null;
                    }
                    return new AdminUserFriendRow(
                            rs.getLong("friend_user_id"),
                            rs.getString("friend_username"),
                            rs.getString("friend_full_name"),
                            rs.getString("friend_email"),
                            rs.getBoolean("friend_is_locked"),
                            createdVn != null ? createdVn.format(ISO_LOCAL_DATE_TIME) : ""
                    );
                },
                targetUserId
        );
    }
}
