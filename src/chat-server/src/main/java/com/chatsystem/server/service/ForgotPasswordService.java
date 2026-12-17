package com.chatsystem.server.service;

import com.chatsystem.server.mail.PasswordResetMailSender;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.security.PasswordHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * Generates a cryptographically random temporary password on the server, hashes it with
 * PBKDF2-HMAC-SHA256, updates {@code users.password_hash} within a transaction, and
 * delivers it to the account's registered email via runtime-configured SMTP.
 *
 * <p>If email delivery fails or SMTP is not configured, the transaction rolls back so
 * the user's previous password hash remains intact and the account is never locked out.
 * Passwords are never logged or returned in TCP responses.</p>
 */
@Service
public class ForgotPasswordService {

    private static final Logger log = LoggerFactory.getLogger(ForgotPasswordService.class);
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijkmnopqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final String SYMBOLS = "@#$%&*!?";
    private static final String ALL_CHARS = UPPER + LOWER + DIGITS + SYMBOLS;
    private static final int GENERATED_LENGTH = 12;

    public static final class ForgotPasswordException extends RuntimeException {
        private final String errorCode;

        public ForgotPasswordException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String errorCode() {
            return errorCode;
        }
    }

    private final UserAccountRepository userAccountRepository;
    private final PasswordHasher passwordHasher;
    private final PasswordResetMailSender mailSender;
    private final SecureRandom secureRandom = new SecureRandom();

    public ForgotPasswordService(
            UserAccountRepository userAccountRepository,
            PasswordHasher passwordHasher,
            PasswordResetMailSender mailSender
    ) {
        this.userAccountRepository = userAccountRepository;
        this.passwordHasher = passwordHasher;
        this.mailSender = mailSender;
    }

    @Transactional(rollbackFor = Exception.class)
    public void resetPasswordByEmail(String rawEmail) {
        String email = rawEmail == null ? "" : rawEmail.strip();
        if (email.isEmpty()) {
            throw new ForgotPasswordException("VALIDATION_ERROR", "Vui lòng nhập địa chỉ email đã đăng ký.");
        }
        if (email.length() > 254 || !EMAIL_PATTERN.matcher(email).matches()) {
            throw new ForgotPasswordException("VALIDATION_ERROR", "Địa chỉ email không hợp lệ.");
        }

        AuthUserRecord user = userAccountRepository.findActiveByEmailIgnoreCase(email)
                .orElseThrow(() -> new ForgotPasswordException(
                        "NOT_FOUND",
                        "Không tìm thấy tài khoản nào khớp với email đã nhập."
                ));

        if (user.locked()) {
            throw new ForgotPasswordException(
                    "ACCOUNT_LOCKED",
                    "Tài khoản @" + user.username() + " hiện đang bị khóa. Vui lòng liên hệ quản trị viên."
            );
        }

        resetPasswordForValidatedUser(user);
    }

    /**
     * Reusable server-side helper for Admin 1.5 ({@code ADMIN_RESET_PASSWORD}):
     * generates a random temporary password, persists its PBKDF2 hash inside the caller's
     * transaction, and sends it to the user's registered email via SMTP.
     * Throws {@link ForgotPasswordException} on SMTP configuration/delivery failure so the
     * enclosing {@code @Transactional} boundary rolls back {@code users.password_hash}.
     */
    @Transactional(rollbackFor = Exception.class)
    public void resetPasswordForAdminTarget(AuthUserRecord user) {
        if (user == null) {
            throw new ForgotPasswordException("NOT_FOUND", "Không tìm thấy tài khoản người dùng.");
        }
        if (user.email() == null || user.email().isBlank() || !EMAIL_PATTERN.matcher(user.email().strip()).matches()) {
            throw new ForgotPasswordException(
                    "VALIDATION_ERROR",
                    "Tài khoản @" + user.username() + " chưa có địa chỉ email hợp lệ để gửi mật khẩu mới."
            );
        }
        resetPasswordForValidatedUser(user);
    }

    private void resetPasswordForValidatedUser(AuthUserRecord user) {
        if (!mailSender.isConfigured()) {
            log.warn("Password reset aborted for userId={} because SMTP host is not configured", user.id());
            throw new ForgotPasswordException(
                    "MAIL_NOT_CONFIGURED",
                    "Máy chủ gửi email (SMTP) chưa được cấu hình. Mật khẩu hiện tại vẫn được giữ nguyên."
            );
        }

        String temporaryPassword = generateRandomPassword();
        String newHash = passwordHasher.hash(temporaryPassword);

        boolean updated = userAccountRepository.updatePasswordHash(user.id(), newHash);
        if (!updated) {
            throw new ForgotPasswordException(
                    "NOT_FOUND",
                    "Không thể cập nhật mật khẩu vì tài khoản không còn hoạt động."
            );
        }

        try {
            mailSender.sendTemporaryPassword(user.email(), user.fullName(), user.username(), temporaryPassword);
            log.info("Password reset email delivered for userId={}", user.id());
        } catch (Exception ex) {
            // Re-throwing ForgotPasswordException triggers Spring @Transactional rollback
            // so the user's previous password_hash stays intact and they are never locked out.
            log.warn("Password reset email delivery failed for userId={} ({})", user.id(), ex.getClass().getSimpleName());
            throw new ForgotPasswordException(
                    "MAIL_DELIVERY_FAILED",
                    "Không thể gửi email khôi phục qua máy chủ SMTP. Mật khẩu hiện tại vẫn được giữ nguyên; vui lòng kiểm tra cấu hình SMTP hoặc thử lại sau."
            );
        }
    }

    String generateRandomPassword() {
        char[] chars = new char[GENERATED_LENGTH];
        chars[0] = UPPER.charAt(secureRandom.nextInt(UPPER.length()));
        chars[1] = LOWER.charAt(secureRandom.nextInt(LOWER.length()));
        chars[2] = DIGITS.charAt(secureRandom.nextInt(DIGITS.length()));
        chars[3] = SYMBOLS.charAt(secureRandom.nextInt(SYMBOLS.length()));
        for (int i = 4; i < GENERATED_LENGTH; i++) {
            chars[i] = ALL_CHARS.charAt(secureRandom.nextInt(ALL_CHARS.length()));
        }
        // Fisher-Yates shuffle
        for (int i = chars.length - 1; i > 0; i--) {
            int j = secureRandom.nextInt(i + 1);
            char tmp = chars[i];
            chars[i] = chars[j];
            chars[j] = tmp;
        }
        return new String(chars);
    }
}
