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

    public record AdminFriendStatRow(
            long userId,
            String username,
            String fullName,
            String createdAtVn,
            boolean locked,
            int directFriendsCount,
            int distinctFriendsWithFofCount,
            String reachableUsernamesSummary
    ) {
    }

    public record AdminFriendStatsSummaryRow(
            int totalActiveUsers,
            int usersWithDirectFriends,
            int maxDirectFriends,
            int maxFofFriends
    ) {
    }

    public record AdminUserActivityRow(
            long userId,
            String username,
            String fullName,
            String createdAtVn,
            boolean locked,
            boolean softDeleted,
            int appOpenCount,
            int distinctDirectRecipientsCount,
            int distinctGroupsMessagedCount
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
            sql.append(" AND (u.full_name ILIKE '%' || ? || '%' OR u.username ILIKE '%' || ? || '%' OR u.email ILIKE '%' || ? || '%')");
            params.add(trimmed);
            params.add(trimmed);
            params.add(trimmed);
        }

        String normalizedSort = sortBy == null ? "CREATED_ASC" : sortBy;
        sql.append(switch (normalizedSort) {
            case "NAME_ASC" -> " ORDER BY u.full_name ASC, u.id ASC";
            case "NAME_DESC" -> " ORDER BY u.full_name DESC, u.id DESC";
            case "EMAIL_ASC" -> " ORDER BY LOWER(u.email) ASC, u.id ASC";
            case "EMAIL_DESC" -> " ORDER BY LOWER(u.email) DESC, u.id DESC";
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

    /**
     * Reuses Query 10 from {@code script/03_admin_queries.sql}:
     * Returns all 12 calendar months (1..12) for {@code year} in {@code Asia/Ho_Chi_Minh}
     * via {@code generate_series(1, 12)}, counting {@code COUNT(DISTINCT aoe.user_id)}
     * from {@code app_open_events} per month (including zero-count months).
     */
    public List<MonthlyCountRow> findMonthlyDistinctAppOpeningUsersForYear(int year) {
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
                    COUNT(DISTINCT aoe.user_id)::INT AS active_app_opening_users_count
                FROM months m
                LEFT JOIN app_open_events aoe
                    ON aoe.opened_at >= m.month_start
                   AND aoe.opened_at < m.month_end
                GROUP BY m.month_num
                ORDER BY m.month_num ASC
                """,
                (rs, rowNum) -> new MonthlyCountRow(
                        rs.getInt("month"),
                        rs.getInt("active_app_opening_users_count")
                ),
                year
        );
    }

    /**
     * Reuses Query 8 from {@code script/03_admin_queries.sql}:
     * Computes accepted direct friends (1-hop) and distinct 1-or-2-hop friends (excluding self,
     * duplicates, and soft-deleted accounts/paths) for all active {@code role = 'USER'} accounts,
     * applying optional name/username filter, comparison filter ({@code ALL} | {@code EQ} | {@code LT} | {@code GT})
     * on {@code direct_friends_count}, and sorting.
     */
    public List<AdminFriendStatRow> findFriendStatistics(
            String nameFilter,
            String comparisonOp,
            Integer comparisonVal,
            String sortBy
    ) {
        String safeName = nameFilter == null ? "" : nameFilter.strip();
        String safeOp = (comparisonOp == null || comparisonOp.isBlank()) ? "ALL" : comparisonOp;
        long safeVal = comparisonVal != null ? comparisonVal.longValue() : 0L;
        String safeSort = (sortBy == null || sortBy.isBlank()) ? "CREATED_ASC" : sortBy;

        String orderClause = switch (safeSort) {
            case "NAME_ASC" -> "ORDER BY s.full_name ASC, s.id ASC";
            case "NAME_DESC" -> "ORDER BY s.full_name DESC, s.id DESC";
            case "CREATED_DESC" -> "ORDER BY s.created_at DESC, s.id DESC";
            default -> "ORDER BY s.created_at ASC, s.id ASC";
        };

        String sql = """
                WITH params AS (
                    SELECT
                        ?::TEXT   AS name_filter,
                        ?::TEXT   AS comparison_op,
                        ?::BIGINT AS comparison_val
                ),
                active_users AS (
                    SELECT id, username, full_name, created_at, is_locked
                    FROM users
                    WHERE deleted_at IS NULL
                      AND role = 'USER'
                ),
                directed_edges AS (
                    SELECT f.user_low_id AS u_id, f.user_high_id AS v_id
                    FROM friendships f
                    JOIN active_users u1 ON u1.id = f.user_low_id
                    JOIN active_users u2 ON u2.id = f.user_high_id
                    UNION ALL
                    SELECT f.user_high_id AS u_id, f.user_low_id AS v_id
                    FROM friendships f
                    JOIN active_users u1 ON u1.id = f.user_high_id
                    JOIN active_users u2 ON u2.id = f.user_low_id
                ),
                direct_counts AS (
                    SELECT
                        de.u_id AS user_id,
                        COUNT(DISTINCT de.v_id)::INT AS direct_friends_count
                    FROM directed_edges de
                    GROUP BY de.u_id
                ),
                one_or_two_hop_edges AS (
                    SELECT de.u_id AS user_id, de.v_id AS reachable_user_id
                    FROM directed_edges de
                    UNION
                    SELECT e1.u_id AS user_id, e2.v_id AS reachable_user_id
                    FROM directed_edges e1
                    JOIN directed_edges e2 ON e2.u_id = e1.v_id
                    WHERE e2.v_id <> e1.u_id
                ),
                fof_counts AS (
                    SELECT
                        h.user_id,
                        COUNT(DISTINCT h.reachable_user_id)::INT AS friends_with_fof_count,
                        STRING_AGG(DISTINCT '@' || ru.username, ', ' ORDER BY '@' || ru.username) AS reachable_usernames_summary
                    FROM one_or_two_hop_edges h
                    JOIN active_users ru ON ru.id = h.reachable_user_id
                    GROUP BY h.user_id
                ),
                user_friend_stats AS (
                    SELECT
                        au.id,
                        au.username,
                        au.full_name,
                        au.created_at,
                        au.is_locked,
                        COALESCE(dc.direct_friends_count, 0) AS direct_friends_count,
                        COALESCE(fc.friends_with_fof_count, 0) AS friends_with_fof_count,
                        COALESCE(fc.reachable_usernames_summary, 'Chưa có kết nối bạn bè') AS reachable_usernames_summary
                    FROM active_users au
                    LEFT JOIN direct_counts dc ON dc.user_id = au.id
                    LEFT JOIN fof_counts fc ON fc.user_id = au.id
                )
                SELECT
                    s.id AS user_id,
                    s.username,
                    s.full_name,
                    s.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS created_at_vn,
                    s.is_locked,
                    s.direct_friends_count,
                    s.friends_with_fof_count,
                    s.reachable_usernames_summary
                FROM user_friend_stats s
                CROSS JOIN params p
                WHERE (
                      p.name_filter = ''
                      OR s.full_name ILIKE '%' || p.name_filter || '%'
                      OR s.username ILIKE '%' || p.name_filter || '%'
                  )
                  AND (
                      p.comparison_op = 'ALL'
                      OR (p.comparison_op = 'EQ' AND s.direct_friends_count = p.comparison_val)
                      OR (p.comparison_op = 'LT' AND s.direct_friends_count < p.comparison_val)
                      OR (p.comparison_op = 'GT' AND s.direct_friends_count > p.comparison_val)
                  )
                """ + " " + orderClause;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> {
                    LocalDateTime createdVn = rs.getObject("created_at_vn", LocalDateTime.class);
                    if (createdVn == null) {
                        Timestamp ts = rs.getTimestamp("created_at_vn");
                        createdVn = ts != null ? ts.toLocalDateTime() : null;
                    }
                    return new AdminFriendStatRow(
                            rs.getLong("user_id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            createdVn != null ? createdVn.format(LOCAL_VN_ISO) : "",
                            rs.getBoolean("is_locked"),
                            rs.getInt("direct_friends_count"),
                            rs.getInt("friends_with_fof_count"),
                            rs.getString("reachable_usernames_summary")
                    );
                },
                safeName,
                safeOp,
                safeVal
        );
    }

    /**
     * System-wide summary metrics across all active {@code role = 'USER'} accounts for the
     * 4 summary stat cards on the Friend Statistics screen.
     */
    public AdminFriendStatsSummaryRow fetchFriendStatisticsSummary() {
        return jdbcTemplate.queryForObject(
                """
                WITH active_users AS (
                    SELECT id
                    FROM users
                    WHERE deleted_at IS NULL
                      AND role = 'USER'
                ),
                directed_edges AS (
                    SELECT f.user_low_id AS u_id, f.user_high_id AS v_id
                    FROM friendships f
                    JOIN active_users u1 ON u1.id = f.user_low_id
                    JOIN active_users u2 ON u2.id = f.user_high_id
                    UNION ALL
                    SELECT f.user_high_id AS u_id, f.user_low_id AS v_id
                    FROM friendships f
                    JOIN active_users u1 ON u1.id = f.user_high_id
                    JOIN active_users u2 ON u2.id = f.user_low_id
                ),
                direct_counts AS (
                    SELECT de.u_id AS user_id, COUNT(DISTINCT de.v_id)::INT AS direct_cnt
                    FROM directed_edges de
                    GROUP BY de.u_id
                ),
                one_or_two_hop AS (
                    SELECT de.u_id AS user_id, de.v_id AS target_id
                    FROM directed_edges de
                    UNION
                    SELECT e1.u_id AS user_id, e2.v_id AS target_id
                    FROM directed_edges e1
                    JOIN directed_edges e2 ON e2.u_id = e1.v_id
                    WHERE e2.v_id <> e1.u_id
                ),
                fof_counts AS (
                    SELECT h.user_id, COUNT(DISTINCT h.target_id)::INT AS fof_cnt
                    FROM one_or_two_hop h
                    GROUP BY h.user_id
                ),
                stats AS (
                    SELECT
                        au.id,
                        COALESCE(dc.direct_cnt, 0) AS direct_cnt,
                        COALESCE(fc.fof_cnt, 0) AS fof_cnt
                    FROM active_users au
                    LEFT JOIN direct_counts dc ON dc.user_id = au.id
                    LEFT JOIN fof_counts fc ON fc.user_id = au.id
                )
                SELECT
                    COUNT(*)::INT AS total_active_users,
                    COUNT(*) FILTER (WHERE direct_cnt > 0)::INT AS users_with_direct_friends,
                    COALESCE(MAX(direct_cnt), 0)::INT AS max_direct_friends,
                    COALESCE(MAX(fof_cnt), 0)::INT AS max_fof_friends
                FROM stats
                """,
                (rs, rowNum) -> new AdminFriendStatsSummaryRow(
                        rs.getInt("total_active_users"),
                        rs.getInt("users_with_direct_friends"),
                        rs.getInt("max_direct_friends"),
                        rs.getInt("max_fof_friends")
                )
        );
    }

    /**
     * Reuses Query 9A from {@code script/03_admin_queries.sql}:
     * Computes 3 independent pre-aggregated CTEs ({@code open_counts}, {@code dm_counts},
     * {@code gm_counts}) before joining to {@code users} so joins never multiply counts:
     * <ul>
     *   <li>{@code app_opens}: total {@code app_open_events} in {@code [fromDate, toDate]}</li>
     *   <li>{@code distinct_direct_recipients}: {@code COUNT(DISTINCT dm.receiver_id)} from
     *       {@code direct_messages} (ignoring {@code direct_message_hidden}; repeated DMs to
     *       the same recipient count strictly once)</li>
     *   <li>{@code distinct_groups_messaged}: {@code COUNT(DISTINCT gm.group_id)} from
     *       {@code group_messages} (repeated group messages in the same group count strictly once)</li>
     * </ul>
     * Only users with at least one metric &gt; 0 in the selected period are included.
     */
    public List<AdminUserActivityRow> findUserActivityMetrics(
            LocalDate fromDate,
            LocalDate toDate,
            String nameFilter,
            String filterMetric,
            String comparisonOp,
            Integer comparisonVal,
            String sortBy
    ) {
        List<Object> params = new ArrayList<>();
        StringBuilder sql = buildActiveUserMetricsCte(fromDate, toDate, params);

        String metricColumn = switch (filterMetric == null ? "APP_OPENS" : filterMetric) {
            case "DIRECT_RECIPIENTS" -> "m.distinct_direct_recipients";
            case "GROUPS_MESSAGED" -> "m.distinct_groups_messaged";
            default -> "m.app_opens";
        };
        String safeOp = (comparisonOp == null || comparisonOp.isBlank()) ? "ALL" : comparisonOp;
        String safeSort = (sortBy == null || sortBy.isBlank()) ? "CREATED_ASC" : sortBy;

        sql.append("""
                SELECT
                    m.user_id,
                    m.username,
                    m.full_name,
                    m.created_at_vn,
                    m.is_locked,
                    m.is_soft_deleted,
                    m.app_opens,
                    m.distinct_direct_recipients,
                    m.distinct_groups_messaged
                FROM active_user_metrics m
                WHERE 1 = 1
                """);

        if (nameFilter != null && !nameFilter.isBlank()) {
            String trimmed = nameFilter.strip();
            sql.append(" AND (m.full_name ILIKE '%' || ? || '%' OR m.username ILIKE '%' || ? || '%')");
            params.add(trimmed);
            params.add(trimmed);
        }

        if (!"ALL".equals(safeOp) && comparisonVal != null) {
            String sqlOp = switch (safeOp) {
                case "LT" -> "<";
                case "GT" -> ">";
                default -> "=";
            };
            sql.append(" AND ").append(metricColumn).append(" ").append(sqlOp).append(" ?");
            params.add(comparisonVal);
        }

        sql.append(switch (safeSort) {
            case "NAME_ASC" -> " ORDER BY m.full_name ASC, m.user_id ASC";
            case "NAME_DESC" -> " ORDER BY m.full_name DESC, m.user_id DESC";
            case "CREATED_DESC" -> " ORDER BY m.created_at DESC, m.user_id DESC";
            default -> " ORDER BY m.created_at ASC, m.user_id ASC";
        });

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> {
                    LocalDateTime createdVn = rs.getObject("created_at_vn", LocalDateTime.class);
                    if (createdVn == null) {
                        Timestamp ts = rs.getTimestamp("created_at_vn");
                        createdVn = ts != null ? ts.toLocalDateTime() : null;
                    }
                    return new AdminUserActivityRow(
                            rs.getLong("user_id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            createdVn != null ? createdVn.format(LOCAL_VN_ISO) : "",
                            rs.getBoolean("is_locked"),
                            rs.getBoolean("is_soft_deleted"),
                            rs.getInt("app_opens"),
                            rs.getInt("distinct_direct_recipients"),
                            rs.getInt("distinct_groups_messaged")
                    );
                },
                params.toArray()
        );
    }

    /**
     * Counts all {@code role = 'USER'} accounts that had at least one activity event
     * (app open, direct message sent, or group message sent) inside {@code [fromDate, toDate]},
     * prior to name and metric comparison filters.
     */
    public int countActiveUsersInPeriod(LocalDate fromDate, LocalDate toDate) {
        List<Object> params = new ArrayList<>();
        StringBuilder sql = buildActiveUserMetricsCte(fromDate, toDate, params);
        sql.append("SELECT COUNT(*)::INT FROM active_user_metrics");
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class, params.toArray());
        return count != null ? count : 0;
    }

    private static StringBuilder buildActiveUserMetricsCte(
            LocalDate fromDate,
            LocalDate toDate,
            List<Object> params
    ) {
        var startTs = fromDate != null ? fromDate.atStartOfDay(VN_ZONE).toOffsetDateTime() : null;
        var endTs = toDate != null ? toDate.plusDays(1).atStartOfDay(VN_ZONE).toOffsetDateTime() : null;

        StringBuilder sql = new StringBuilder();
        sql.append("WITH open_counts AS (\n");
        sql.append("    SELECT aoe.user_id, COUNT(*)::INT AS app_opens\n");
        sql.append("    FROM app_open_events aoe\n");
        sql.append("    WHERE 1 = 1\n");
        if (startTs != null) {
            sql.append("      AND aoe.opened_at >= ?\n");
            params.add(startTs);
        }
        if (endTs != null) {
            sql.append("      AND aoe.opened_at < ?\n");
            params.add(endTs);
        }
        sql.append("    GROUP BY aoe.user_id\n");
        sql.append("),\n");

        sql.append("dm_counts AS (\n");
        sql.append("    SELECT dm.sender_id AS user_id, COUNT(DISTINCT dm.receiver_id)::INT AS distinct_direct_recipients\n");
        sql.append("    FROM direct_messages dm\n");
        sql.append("    WHERE 1 = 1\n");
        if (startTs != null) {
            sql.append("      AND dm.sent_at >= ?\n");
            params.add(startTs);
        }
        if (endTs != null) {
            sql.append("      AND dm.sent_at < ?\n");
            params.add(endTs);
        }
        sql.append("    GROUP BY dm.sender_id\n");
        sql.append("),\n");

        sql.append("gm_counts AS (\n");
        sql.append("    SELECT gm.sender_id AS user_id, COUNT(DISTINCT gm.group_id)::INT AS distinct_groups_messaged\n");
        sql.append("    FROM group_messages gm\n");
        sql.append("    WHERE 1 = 1\n");
        if (startTs != null) {
            sql.append("      AND gm.sent_at >= ?\n");
            params.add(startTs);
        }
        if (endTs != null) {
            sql.append("      AND gm.sent_at < ?\n");
            params.add(endTs);
        }
        sql.append("    GROUP BY gm.sender_id\n");
        sql.append("),\n");

        sql.append("""
                active_user_metrics AS (
                    SELECT
                        u.id AS user_id,
                        u.username,
                        u.full_name,
                        u.created_at,
                        u.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS created_at_vn,
                        u.is_locked,
                        (u.deleted_at IS NOT NULL) AS is_soft_deleted,
                        COALESCE(oc.app_opens, 0) AS app_opens,
                        COALESCE(dc.distinct_direct_recipients, 0) AS distinct_direct_recipients,
                        COALESCE(gc.distinct_groups_messaged, 0) AS distinct_groups_messaged
                    FROM users u
                    LEFT JOIN open_counts oc ON oc.user_id = u.id
                    LEFT JOIN dm_counts dc   ON dc.user_id = u.id
                    LEFT JOIN gm_counts gc   ON gc.user_id = u.id
                    WHERE u.role = 'USER'
                      AND (
                          COALESCE(oc.app_opens, 0) > 0
                          OR COALESCE(dc.distinct_direct_recipients, 0) > 0
                          OR COALESCE(gc.distinct_groups_messaged, 0) > 0
                      )
                )
                """);
        return sql;
    }
}
