package com.chatsystem.user;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Immutable session identity for the currently signed-in user or administrator.
 * Prevents hardcoded personal names across reused User Swing panels and supports
 * local demo switching between seeded friends (e.g. {@code nguyenvanan} and {@code tranthibich}).
 */
public record UserSessionProfile(
        String username,
        String fullName,
        String email,
        String address,
        String dateOfBirth,
        String gender,
        boolean adminRole
) {
    public static final UserSessionProfile DEMO_USER = new UserSessionProfile(
            ChatData.CURRENT_USERNAME,
            ChatData.CURRENT_FULL_NAME,
            ChatData.CURRENT_EMAIL,
            ChatData.CURRENT_ADDRESS,
            ChatData.CURRENT_DOB,
            "Nam",
            false
    );

    public static final UserSessionProfile DEMO_USER_B = new UserSessionProfile(
            "tranthibich",
            "Trần Thị Bích Ngọc",
            "bichngoc.tran@chatsystem.vn",
            "45 Lê Lợi, Quận Hải Châu, Đà Nẵng",
            "22/07/2003",
            "Nữ",
            false
    );

    public static final UserSessionProfile DEMO_USER_C = new UserSessionProfile(
            "lehoangnam",
            "Lê Hoàng Nam",
            "hoangnam.le@chatsystem.vn",
            "88 Cầu Giấy, Quận Cầu Giấy, Hà Nội",
            "05/11/2001",
            "Nam",
            false
    );

    public static final UserSessionProfile DEMO_ADMIN = new UserSessionProfile(
            "admin",
            "Quản Trị Hệ Thống",
            "admin@chatsystem.vn",
            "227 Nguyễn Văn Cừ, Quận 5, TP.HCM",
            "01/01/1995",
            "Nam",
            true
    );

    public static UserSessionProfile forUsername(String rawUsername) {
        String clean = rawUsername == null ? "" : rawUsername.strip().replace("@", "").toLowerCase(Locale.ROOT);
        return switch (clean) {
            case "", "nguyenvanan" -> DEMO_USER;
            case "tranthibich" -> DEMO_USER_B;
            case "lehoangnam" -> DEMO_USER_C;
            case "admin" -> DEMO_ADMIN;
            default -> {
                String resolvedName = ChatData.fullNameForUsername(clean);
                yield new UserSessionProfile(
                        clean,
                        resolvedName,
                        clean + "@chatsystem.vn",
                        "TP. Hồ Chí Minh",
                        "01/01/2002",
                        "Khác",
                        false
                );
            }
        };
    }

    public static UserSessionProfile fromAuthenticatedPayload(DirectMessageTcpClient.AuthenticatedAccountPayload payload) {
        if (payload == null) {
            throw new IllegalArgumentException("Authenticated payload is required");
        }
        String formattedDob = "";
        if (payload.dateOfBirth() != null && !payload.dateOfBirth().isBlank()) {
            try {
                formattedDob = LocalDate.parse(payload.dateOfBirth().strip())
                        .format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
            } catch (Exception ignored) {
                formattedDob = payload.dateOfBirth().strip();
            }
        }
        String genderLabel = switch (payload.gender() == null ? "OTHER" : payload.gender().strip().toUpperCase(Locale.ROOT)) {
            case "MALE" -> "Nam";
            case "FEMALE" -> "Nữ";
            default -> "Khác";
        };
        return new UserSessionProfile(
                payload.username(),
                payload.fullName(),
                payload.email(),
                payload.address() != null ? payload.address() : "",
                formattedDob,
                genderLabel,
                "ADMIN".equalsIgnoreCase(payload.role())
        );
    }

    public String displayLabel() {
        return fullName + " (@" + username + ")";
    }
}
