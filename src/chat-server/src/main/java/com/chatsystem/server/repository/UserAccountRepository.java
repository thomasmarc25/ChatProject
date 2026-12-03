package com.chatsystem.server.repository;

import com.chatsystem.server.dto.RegisteredUserDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * PostgreSQL data-access layer for user account registration against the authoritative
 * {@code users} table in {@code script/01_schema.sql}.
 */
@Repository
public class UserAccountRepository {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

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

    private static String formatTimestamp(OffsetDateTime odt, Timestamp fallback) {
        OffsetDateTime resolved = odt != null
                ? odt.atZoneSameInstant(VN_ZONE).toOffsetDateTime()
                : fallback.toInstant().atZone(VN_ZONE).toOffsetDateTime();
        return resolved.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
