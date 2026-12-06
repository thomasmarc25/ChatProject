package com.chatsystem.server.dto;

/**
 * Public account payload returned after successful registration (never includes password hash).
 */
public record RegisteredUserDto(
        long id,
        String username,
        String fullName,
        String email,
        String address,
        String dateOfBirth,
        String gender,
        String role,
        String createdAt
) {
}
