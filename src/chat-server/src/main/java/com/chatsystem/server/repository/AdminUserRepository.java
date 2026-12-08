package com.chatsystem.server.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * PostgreSQL data-access layer for Admin User Management, directly reusing
 * Queries 1, 2B, and 6 from {@code script/03_admin_queries.sql}.
 */
@Repository
public class AdminUserRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter ISO_LOCAL_DATE_TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
    private static final DateTimeFormatter LOCAL_VN_ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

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

    public record AdminNewRegistrationRow(
            long userId,
            String username,
            String fullName,
            String email,
            String gender,
            String role,
            String createdAtVn,
            boolean locked,
            boolean softDeleted
    ) {
    }

    public record MonthlyCountRow(
            int month,
            int count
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

    /**
     * Reuses Query 6 from {@code script/03_admin_queries.sql}:
     * Lists newly registered {@code role = 'USER'} accounts within the optional Vietnam
     * calendar date range {@code [fromDate, toDate]} (inclusive), filtered by optional name/username
     * substring, and sorted by {@code CREATED_ASC} | {@code CREATED_DESC} | {@code NAME_ASC} | {@code NAME_DESC}.
     * Explicitly retains soft-deleted accounts ({@code deleted_at IS NOT NULL}) per Rule 8
     * for accurate historical registration reporting.
     */
    public List<AdminNewRegistrationRow> findNewRegistrations(
            LocalDate fromDate,
            LocalDate toDate,
            String nameFilter,
            String sortBy
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT
                    u.id,
                    u.username,
                    u.full_name,
                    u.email,
                    u.gender,
                    u.role,
                    u.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS created_at_vn,
                    u.is_locked,
                    (u.deleted_at IS NOT NULL) AS is_soft_deleted
                FROM users u
                WHERE u.role = 'USER'
                """);

        List<Object> params = new ArrayList<>();
        if (fromDate != null) {
            sql.append(" AND u.created_at >= ?");
            params.add(fromDate.atStartOfDay(VN_ZONE).toOffsetDateTime());
        }
        if (toDate != null) {
            sql.append(" AND u.created_at < ?");
            params.add(toDate.plusDays(1).atStartOfDay(VN_ZONE).toOffsetDateTime());
        }
        if (nameFilter != null && !nameFilter.isBlank()) {
            String trimmed = nameFilter.strip();
            sql.append(" AND (u.full_name ILIKE '%' || ? || '%' OR u.username ILIKE '%' || ? || '%')");
            params.add(trimmed);
            params.add(trimmed);
        }

        String normalizedSort = sortBy == null ? "CREATED_ASC" : sortBy;
        sql.append(switch (normalizedSort) {
            case "NAME_ASC" -> " ORDER BY u.full_name ASC, u.id ASC";
            case "NAME_DESC" -> " ORDER BY u.full_name DESC, u.id DESC";
            case "CREATED_DESC" -> " ORDER BY u.created_at DESC, u.id DESC";
            default -> " ORDER BY u.created_at ASC, u.id ASC";
        });

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> {
                    LocalDateTime createdVn = rs.getObject("created_at_vn", LocalDateTime.class);
                    if (createdVn == null) {
                        Timestamp ts = rs.getTimestamp("created_at_vn");
                        createdVn = ts != null ? ts.toLocalDateTime() : null;
                    }
                    return new AdminNewRegistrationRow(
                            rs.getLong("id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            rs.getString("email"),
                            rs.getString("gender"),
                            rs.getString("role"),
                            createdVn != null ? createdVn.format(LOCAL_VN_ISO) : "",
                            rs.getBoolean("is_locked"),
                            rs.getBoolean("is_soft_deleted")
                    );
                },
                params.toArray()
        );
    }

    /**
     * Counts all historical {@code role = 'USER'} registrations (including soft-deleted accounts).
     */
    public int countAllUserRegistrations() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*)::INT FROM users WHERE role = 'USER'",
                Integer.class
        );
        return count != null ? count : 0;
    }

    /**
     * Reuses Query 7 from {@code script/03_admin_queries.sql}:
     * Returns all 12 calendar months (1..12) for {@code year} in {@code Asia/Ho_Chi_Minh}
     * via {@code generate_series(1, 12)}, including zero-count months and retaining historical
     * soft-deleted {@code role = 'USER'} registrations.
     */
    public List<MonthlyCountRow> findMonthlyRegistrationsForYear(int year) {
        return jdbcTemplate.query(
                """
                WITH params AS (
                    SELECT ?::INT AS target_year
                ),
                months AS (
                    SELECT
                        m.month_num,
                        make_timestamptz(p.target_year, m.month_num, 1, 0, 0, 0, 'Asia/Ho_Chi_Minh') AS month_start,
                        make_timestamptz(p.target_year, m.month_num, 1, 0, 0, 0, 'Asia/Ho_Chi_Minh') + INTERVAL '1 month' AS month_end
                    FROM params p
                    CROSS JOIN generate_series(1, 12) AS m(month_num)
                )
                SELECT
                    m.month_num AS month,
                    COUNT(u.id)::INT AS new_registrations_count
                FROM months m
                LEFT JOIN users u
                    ON u.role = 'USER'
                   AND u.created_at >= m.month_start
                   AND u.created_at < m.month_end
                GROUP BY m.month_num
                ORDER BY m.month_num ASC
                """,
                (rs, rowNum) -> new MonthlyCountRow(
                        rs.getInt("month"),
                        rs.getInt("new_registrations_count")
                ),
                year
        );
    }
}
