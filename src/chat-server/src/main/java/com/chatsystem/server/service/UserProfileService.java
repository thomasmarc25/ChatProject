package com.chatsystem.server.service;

import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Loads and updates the authenticated user's own profile fields in PostgreSQL {@code users}.
 * Permits editing only {@code full_name}, {@code email}, {@code address}, {@code date_of_birth},
 * and {@code gender}; cannot alter {@code role}, {@code is_locked}, or another user's record.
 */
@Service
public class UserProfileService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final DateTimeFormatter VN_DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter ISO_DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final LocalDate MIN_DOB = LocalDate.of(1900, 1, 1);

    public static final class ProfileException extends RuntimeException {
        private final String errorCode;

        public ProfileException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String errorCode() {
            return errorCode;
        }
    }

    private final UserAccountRepository repository;

    public UserProfileService(UserAccountRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public RegisteredUserDto getProfile(long actingUserId) {
        return repository.findActiveById(actingUserId)
                .map(AuthUserRecord::toPublicDto)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy hồ sơ tài khoản đang hoạt động."
                ));
    }

    @Transactional
    public RegisteredUserDto updateProfile(
            long actingUserId,
            String rawFullName,
            String rawEmail,
            String rawAddress,
            String rawDateOfBirth,
            String rawGender
    ) {
        String fullName = rawFullName == null ? "" : rawFullName.strip();
        String email = rawEmail == null ? "" : rawEmail.strip();
        String address = (rawAddress == null || rawAddress.isBlank()) ? null : rawAddress.strip();

        if (fullName.isEmpty()) {
            throw new ProfileException("VALIDATION_ERROR", "Vui lòng nhập họ và tên.");
        }
        if (fullName.length() > 120) {
            throw new ProfileException("VALIDATION_ERROR", "Họ và tên không được vượt quá 120 ký tự.");
        }
        if (email.isEmpty()) {
            throw new ProfileException("VALIDATION_ERROR", "Vui lòng nhập địa chỉ email.");
        }
        if (email.length() > 254 || !EMAIL_PATTERN.matcher(email).matches()) {
            throw new ProfileException("VALIDATION_ERROR", "Địa chỉ email không hợp lệ.");
        }
        if (address != null && address.length() > 255) {
            throw new ProfileException("VALIDATION_ERROR", "Địa chỉ không được vượt quá 255 ký tự.");
        }

        LocalDate dateOfBirth = parseOptionalDateOfBirth(rawDateOfBirth);
        String gender = normalizeGender(rawGender);

        if (repository.existsByEmailIgnoreCaseExcludingUser(email, actingUserId)) {
            throw new ProfileException(
                    "DUPLICATE_EMAIL",
                    "Địa chỉ email '" + email + "' đã được sử dụng bởi tài khoản khác. Vui lòng chọn email khác."
            );
        }

        try {
            return repository.updateUserProfile(actingUserId, fullName, email, address, dateOfBirth, gender)
                    .orElseThrow(() -> new ProfileException(
                            "NOT_FOUND",
                            "Không thể cập nhật vì tài khoản không tồn tại hoặc đã bị vô hiệu hóa."
                    ));
        } catch (DataIntegrityViolationException ex) {
            String detail = collectCauseMessages(ex).toLowerCase(Locale.ROOT);
            if (detail.contains("uq_users_email_lower") || detail.contains("(lower(email))")) {
                throw new ProfileException(
                        "DUPLICATE_EMAIL",
                        "Địa chỉ email '" + email + "' đã được sử dụng bởi tài khoản khác. Vui lòng chọn email khác."
                );
            }
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Dữ liệu hồ sơ không thỏa mãn ràng buộc cơ sở dữ liệu."
            );
        }
    }

    private static LocalDate parseOptionalDateOfBirth(String rawDateOfBirth) {
        if (rawDateOfBirth == null || rawDateOfBirth.isBlank()) {
            return null;
        }
        String text = rawDateOfBirth.strip();
        LocalDate parsed;
        try {
            parsed = text.contains("/")
                    ? LocalDate.parse(text, VN_DATE_FORMAT)
                    : LocalDate.parse(text, ISO_DATE_FORMAT);
        } catch (DateTimeParseException ex) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Ngày sinh không hợp lệ. Vui lòng nhập theo định dạng dd/MM/yyyy hoặc yyyy-MM-dd."
            );
        }
        LocalDate today = LocalDate.now(VN_ZONE);
        if (parsed.isBefore(MIN_DOB) || parsed.isAfter(today)) {
            throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Ngày sinh phải từ năm 1900 trở về sau và không vượt quá ngày hiện tại."
            );
        }
        return parsed;
    }

    private static String normalizeGender(String rawGender) {
        if (rawGender == null || rawGender.isBlank()) {
            return "OTHER";
        }
        String normalized = rawGender.strip().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "male", "nam" -> "MALE";
            case "female", "nữ", "nu" -> "FEMALE";
            case "other", "khác", "khac", "không muốn chia sẻ", "khong muon chia se" -> "OTHER";
            default -> throw new ProfileException(
                    "VALIDATION_ERROR",
                    "Giới tính không hợp lệ (chỉ chấp nhận Nam, Nữ hoặc Khác)."
            );
        };
    }

    private static String collectCauseMessages(Throwable ex) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = ex;
        while (cur != null) {
            if (cur.getMessage() != null) {
                sb.append(cur.getMessage()).append(' ');
            }
            cur = cur.getCause();
        }
        return sb.toString();
    }
}
