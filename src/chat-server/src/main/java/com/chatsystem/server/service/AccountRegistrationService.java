package com.chatsystem.server.service;

import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.security.PasswordHasher;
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
 * Validates and persists new user registrations into PostgreSQL {@code users}.
 * Enforces schema requirements, hashes passwords with PBKDF2-HMAC-SHA256,
 * always assigns role {@code USER}, and reports duplicate username/email in Vietnamese.
 */
@Service
public class AccountRegistrationService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{3,50}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final DateTimeFormatter VN_DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter ISO_DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final LocalDate MIN_DOB = LocalDate.of(1900, 1, 1);

    public static final class RegistrationException extends RuntimeException {
        private final String errorCode;

        public RegistrationException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String errorCode() {
            return errorCode;
        }
    }

    private final UserAccountRepository repository;
    private final PasswordHasher passwordHasher;

    public AccountRegistrationService(UserAccountRepository repository, PasswordHasher passwordHasher) {
        this.repository = repository;
        this.passwordHasher = passwordHasher;
    }

    @Transactional
    public RegisteredUserDto register(
            String rawUsername,
            String rawFullName,
            String rawEmail,
            String rawPassword,
            String rawConfirmPassword,
            String rawAddress,
            String rawDateOfBirth,
            String rawGender
    ) {
        String username = rawUsername == null ? "" : rawUsername.strip();
        String fullName = rawFullName == null ? "" : rawFullName.strip();
        String email = rawEmail == null ? "" : rawEmail.strip();
        String address = (rawAddress == null || rawAddress.isBlank()) ? null : rawAddress.strip();

        validateUsername(username);
        validateFullName(fullName);
        validateEmail(email);
        validatePassword(rawPassword, rawConfirmPassword);
        if (address != null && address.length() > 255) {
            throw new RegistrationException("VALIDATION_ERROR", "Địa chỉ không được vượt quá 255 ký tự.");
        }
        LocalDate dateOfBirth = parseOptionalDateOfBirth(rawDateOfBirth);
        String gender = normalizeGender(rawGender);

        if (repository.existsByUsernameIgnoreCase(username)) {
            throw new RegistrationException(
                    "DUPLICATE_USERNAME",
                    "Tên đăng nhập '" + username + "' đã tồn tại. Vui lòng chọn tên đăng nhập khác."
            );
        }
        if (repository.existsByEmailIgnoreCase(email)) {
            throw new RegistrationException(
                    "DUPLICATE_EMAIL",
                    "Địa chỉ email '" + email + "' đã được đăng ký. Vui lòng sử dụng email khác."
            );
        }

        String passwordHash = passwordHasher.hash(rawPassword);

        try {
            return repository.insertUser(username, passwordHash, fullName, email, address, dateOfBirth, gender);
        } catch (DataIntegrityViolationException ex) {
            throw translateIntegrityViolation(ex, username, email);
        }
    }

    private static void validateUsername(String username) {
        if (username.isEmpty()) {
            throw new RegistrationException("VALIDATION_ERROR", "Vui lòng nhập tên đăng nhập.");
        }
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new RegistrationException(
                    "VALIDATION_ERROR",
                    "Tên đăng nhập phải từ 3 đến 50 ký tự và chỉ gồm chữ không dấu, số, '.', '_' hoặc '-'."
            );
        }
    }

    private static void validateFullName(String fullName) {
        if (fullName.isEmpty()) {
            throw new RegistrationException("VALIDATION_ERROR", "Vui lòng nhập họ và tên.");
        }
        if (fullName.length() > 120) {
            throw new RegistrationException("VALIDATION_ERROR", "Họ và tên không được vượt quá 120 ký tự.");
        }
    }

    private static void validateEmail(String email) {
        if (email.isEmpty()) {
            throw new RegistrationException("VALIDATION_ERROR", "Vui lòng nhập địa chỉ email.");
        }
        if (email.length() > 254 || !EMAIL_PATTERN.matcher(email).matches()) {
            throw new RegistrationException("VALIDATION_ERROR", "Địa chỉ email không hợp lệ.");
        }
    }

    private static void validatePassword(String rawPassword, String rawConfirmPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new RegistrationException("VALIDATION_ERROR", "Vui lòng nhập mật khẩu.");
        }
        if (rawPassword.length() < 6) {
            throw new RegistrationException("VALIDATION_ERROR", "Mật khẩu phải có ít nhất 6 ký tự.");
        }
        if (rawPassword.length() > 128) {
            throw new RegistrationException("VALIDATION_ERROR", "Mật khẩu không được vượt quá 128 ký tự.");
        }
        if (rawConfirmPassword != null && !rawPassword.equals(rawConfirmPassword)) {
            throw new RegistrationException("VALIDATION_ERROR", "Xác nhận mật khẩu không khớp với mật khẩu.");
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
            throw new RegistrationException(
                    "VALIDATION_ERROR",
                    "Ngày sinh không hợp lệ. Vui lòng nhập theo định dạng dd/MM/yyyy hoặc yyyy-MM-dd."
            );
        }
        LocalDate today = LocalDate.now(VN_ZONE);
        if (parsed.isBefore(MIN_DOB) || parsed.isAfter(today)) {
            throw new RegistrationException(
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
            default -> throw new RegistrationException(
                    "VALIDATION_ERROR",
                    "Giới tính không hợp lệ (chỉ chấp nhận Nam, Nữ hoặc Khác)."
            );
        };
    }

    private static RegistrationException translateIntegrityViolation(
            DataIntegrityViolationException ex,
            String username,
            String email
    ) {
        String detail = collectCauseMessages(ex).toLowerCase(Locale.ROOT);
        if (detail.contains("uq_users_username_lower") || detail.contains("(lower(username))")) {
            return new RegistrationException(
                    "DUPLICATE_USERNAME",
                    "Tên đăng nhập '" + username + "' đã tồn tại. Vui lòng chọn tên đăng nhập khác."
            );
        }
        if (detail.contains("uq_users_email_lower") || detail.contains("(lower(email))")) {
            return new RegistrationException(
                    "DUPLICATE_EMAIL",
                    "Địa chỉ email '" + email + "' đã được đăng ký. Vui lòng sử dụng email khác."
            );
        }
        return new RegistrationException(
                "VALIDATION_ERROR",
                "Dữ liệu đăng ký không thỏa mãn ràng buộc cơ sở dữ liệu."
        );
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
