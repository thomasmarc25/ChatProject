package com.chatsystem.server.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * PostgreSQL data-access layer for read-only Admin Chat-Group inspection,
 * directly reusing Queries 4A, 4B, and 4C from {@code script/03_admin_queries.sql}.
 */
@Repository
public class AdminChatGroupRepository {

    private static final DateTimeFormatter ISO_LOCAL_DATE_TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    public record AdminChatGroupRow(
            long groupId,
            String groupName,
            long creatorUserId,
            String creatorUsername,
            String creatorFullName,
            boolean encrypted,
            int activeMemberCount,
            int activeAdminCount,
            int departedMemberCount,
            String createdAtVn
    ) {
    }

    public record AdminGroupMemberRow(
            long groupId,
            long userId,
            String username,
            String fullName,
            String email,
            String groupRole,
            String systemRole,
            boolean accountLocked,
            String joinedAtVn
    ) {
    }

    private final JdbcTemplate jdbcTemplate;

    public AdminChatGroupRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Reuses Query 4A from {@code script/03_admin_queries.sql}: lists chat groups filtered by
     * name and sorted by {@code NAME_ASC}, {@code NAME_DESC}, {@code CREATED_ASC}, or
     * {@code CREATED_DESC}, with active member/admin counts ({@code left_at IS NULL} and
     * {@code deleted_at IS NULL}) and departed count ({@code left_at IS NOT NULL}).
     */
    public List<AdminChatGroupRow> findChatGroups(String groupNameFilter, String sortBy) {
        String filter = groupNameFilter == null ? "" : groupNameFilter.strip();
        String sort = sortBy == null ? "CREATED_ASC" : sortBy;

        return jdbcTemplate.query(
                """
                WITH params AS (
                    SELECT
                        ?::TEXT AS group_name_filter,
                        ?::TEXT AS sort_by
                ),
                membership_counts AS (
                    SELECT
                        gm.group_id,
                        COUNT(*) FILTER (WHERE gm.left_at IS NULL AND u.deleted_at IS NULL) AS active_member_count,
                        COUNT(*) FILTER (WHERE gm.left_at IS NULL AND gm.role = 'ADMIN' AND u.deleted_at IS NULL) AS active_admin_count,
                        COUNT(*) FILTER (WHERE gm.left_at IS NOT NULL) AS departed_member_count
                    FROM group_members gm
                    JOIN users u ON u.id = gm.user_id
                    GROUP BY gm.group_id
                )
                SELECT
                    cg.id AS group_id,
                    cg.name AS group_name,
                    creator.id AS created_by_user_id,
                    creator.username AS created_by_username,
                    creator.full_name AS created_by_full_name,
                    cg.is_encrypted,
                    COALESCE(mc.active_member_count, 0) AS active_member_count,
                    COALESCE(mc.active_admin_count, 0) AS active_admin_count,
                    COALESCE(mc.departed_member_count, 0) AS departed_member_count,
                    cg.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS created_at_vn
                FROM chat_groups cg
                JOIN users creator ON creator.id = cg.created_by
                LEFT JOIN membership_counts mc ON mc.group_id = cg.id
                CROSS JOIN params p
                WHERE p.group_name_filter = ''
                   OR cg.name ILIKE '%' || p.group_name_filter || '%'
                ORDER BY
                    CASE WHEN p.sort_by = 'NAME_ASC'     THEN cg.name END ASC,
                    CASE WHEN p.sort_by = 'NAME_DESC'    THEN cg.name END DESC,
                    CASE WHEN p.sort_by = 'CREATED_ASC'  THEN cg.created_at END ASC,
                    CASE WHEN p.sort_by = 'CREATED_DESC' THEN cg.created_at END DESC,
                    cg.id ASC
                """,
                (rs, rowNum) -> new AdminChatGroupRow(
                        rs.getLong("group_id"),
                        rs.getString("group_name"),
                        rs.getLong("created_by_user_id"),
                        rs.getString("created_by_username"),
                        rs.getString("created_by_full_name"),
                        rs.getBoolean("is_encrypted"),
                        rs.getInt("active_member_count"),
                        rs.getInt("active_admin_count"),
                        rs.getInt("departed_member_count"),
                        formatLocalDateTime(rs.getObject("created_at_vn", LocalDateTime.class), rs.getTimestamp("created_at_vn"))
                ),
                filter,
                sort
        );
    }

    public boolean existsGroup(long groupId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM chat_groups WHERE id = ?)",
                Boolean.class,
                groupId
        );
        return Boolean.TRUE.equals(exists);
    }

    /**
     * Reuses Query 4B (current members) and Query 4C (current group admins) from
     * {@code script/03_admin_queries.sql}. Excludes departed members ({@code left_at IS NOT NULL})
     * and soft-deleted accounts ({@code deleted_at IS NULL}).
     */
    public List<AdminGroupMemberRow> findCurrentGroupMembers(long groupId, boolean adminsOnly) {
        String sql = adminsOnly
                ? """
                  SELECT
                      gm.group_id,
                      u.id AS user_id,
                      u.username,
                      u.full_name,
                      u.email,
                      gm.role AS group_role,
                      u.role AS system_role,
                      u.is_locked,
                      gm.joined_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS joined_at_vn
                  FROM group_members gm
                  JOIN users u ON u.id = gm.user_id
                  WHERE gm.group_id = ?
                    AND gm.role = 'ADMIN'
                    AND gm.left_at IS NULL
                    AND u.deleted_at IS NULL
                  ORDER BY u.full_name ASC, u.id ASC
                  """
                : """
                  SELECT
                      gm.group_id,
                      u.id AS user_id,
                      u.username,
                      u.full_name,
                      u.email,
                      gm.role AS group_role,
                      u.role AS system_role,
                      u.is_locked,
                      gm.joined_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS joined_at_vn
                  FROM group_members gm
                  JOIN users u ON u.id = gm.user_id
                  WHERE gm.group_id = ?
                    AND gm.left_at IS NULL
                    AND u.deleted_at IS NULL
                  ORDER BY
                      CASE WHEN gm.role = 'ADMIN' THEN 0 ELSE 1 END ASC,
                      u.full_name ASC,
                      u.id ASC
                  """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new AdminGroupMemberRow(
                        rs.getLong("group_id"),
                        rs.getLong("user_id"),
                        rs.getString("username"),
                        rs.getString("full_name"),
                        rs.getString("email"),
                        rs.getString("group_role"),
                        rs.getString("system_role"),
                        rs.getBoolean("is_locked"),
                        formatLocalDateTime(rs.getObject("joined_at_vn", LocalDateTime.class), rs.getTimestamp("joined_at_vn"))
                ),
                groupId
        );
    }

    private static String formatLocalDateTime(LocalDateTime ldt, Timestamp fallback) {
        LocalDateTime resolved = ldt != null ? ldt : (fallback != null ? fallback.toLocalDateTime() : null);
        return resolved != null ? resolved.format(ISO_LOCAL_DATE_TIME) : "";
    }
}
