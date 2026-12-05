package com.chatsystem.server.service;

import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.LoginHistoryRepository;
import com.chatsystem.server.repository.LoginHistoryRepository.LoginHistoryRecord;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.security.AuthSessionManager.AuthenticatedSession;
import com.chatsystem.server.security.PasswordHasher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Verifies username/password credentials against PostgreSQL {@code users}, enforces
 * {@code deleted_at IS NULL} and {@code is_locked = FALSE}, records each successful
 * login in {@code login_history} using PostgreSQL server timestamps, and manages
 * server-side authenticated sessions.
 */
@Service
public class AuthService {

    public static final class AuthException extends RuntimeException {
        private final String errorCode;

        public AuthException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String errorCode() {
            return errorCode;
        }
    }

    public record LoginResult(String sessionToken, RegisteredUserDto user, long loginHistoryId) {
    }

    private final UserAccountRepository userAccountRepository;
    private final LoginHistoryRepository loginHistoryRepository;
    private final PasswordHasher passwordHasher;
    private final AuthSessionManager sessionManager;

    public AuthService(
            UserAccountRepository userAccountRepository,
            LoginHistoryRepository loginHistoryRepository,
            PasswordHasher passwordHasher,
            AuthSessionManager sessionManager
    ) {
        this.userAccountRepository = userAccountRepository;
        this.loginHistoryRepository = loginHistoryRepository;
        this.passwordHasher = passwordHasher;
        this.sessionManager = sessionManager;
    }

    @Transactional
    public LoginResult login(String rawUsername, String rawPassword) {
        return login(rawUsername, rawPassword, null);
    }

    @Transactional
    public LoginResult login(String rawUsername, String rawPassword, String remoteIp) {
        String username = rawUsername == null ? "" : rawUsername.strip().replace("@", "");
        if (username.isEmpty()) {
            throw new AuthException("VALIDATION_ERROR", "Vui lòng nhập tên đăng nhập.");
        }
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new AuthException("VALIDATION_ERROR", "Vui lòng nhập mật khẩu.");
        }

        AuthUserRecord user = userAccountRepository.findActiveByUsernameIgnoreCase(username)
                .orElseThrow(() -> new AuthException(
                        "INVALID_CREDENTIALS",
                        "Tên đăng nhập hoặc mật khẩu không chính xác."
                ));

        if (!passwordHasher.matches(rawPassword, user.passwordHash())) {
            throw new AuthException(
                    "INVALID_CREDENTIALS",
                    "Tên đăng nhập hoặc mật khẩu không chính xác."
            );
        }

        if (user.locked()) {
            throw new AuthException(
                    "ACCOUNT_LOCKED",
                    "Tài khoản @" + user.username() + " hiện đang bị khóa. Vui lòng liên hệ quản trị viên."
            );
        }

        LoginHistoryRecord history = loginHistoryRepository.recordLogin(user.id(), remoteIp);
        AuthenticatedSession session = sessionManager.createSession(
                user.id(),
                user.username(),
                user.role(),
                history.id()
        );
        return new LoginResult(session.token(), user.toPublicDto(), history.id());
    }

    @Transactional(readOnly = true)
    public RegisteredUserDto requireAuthenticatedUser(String sessionToken) {
        if (sessionToken == null || sessionToken.isBlank()) {
            throw new AuthException(
                    "UNAUTHENTICATED",
                    "Phiên đăng nhập chưa được xác thực. Vui lòng đăng nhập bằng tên đăng nhập và mật khẩu."
            );
        }

        AuthenticatedSession session = sessionManager.findSession(sessionToken)
                .orElseThrow(() -> new AuthException(
                        "UNAUTHENTICATED",
                        "Phiên đăng nhập không hợp lệ hoặc đã hết hạn. Vui lòng đăng nhập lại."
                ));

        AuthUserRecord liveUser = userAccountRepository.findActiveById(session.userId())
                .orElseThrow(() -> {
                    sessionManager.invalidate(session.token());
                    return new AuthException(
                            "UNAUTHENTICATED",
                            "Tài khoản không còn tồn tại hoặc đã bị vô hiệu hóa."
                    );
                });

        if (liveUser.locked()) {
            sessionManager.invalidateAllForUser(liveUser.id());
            throw new AuthException(
                    "ACCOUNT_LOCKED",
                    "Tài khoản @" + liveUser.username() + " đã bị khóa. Phiên đăng nhập đã bị chấm dứt."
            );
        }

        return liveUser.toPublicDto();
    }

    @Transactional(readOnly = true)
    public RegisteredUserDto requireAdminUser(String sessionToken) {
        RegisteredUserDto actingUser = requireAuthenticatedUser(sessionToken);
        if (!"ADMIN".equalsIgnoreCase(actingUser.role())) {
            throw new AuthException(
                    "FORBIDDEN",
                    "Bạn không có quyền quản trị viên để thực hiện thao tác này."
            );
        }
        return actingUser;
    }

    @Transactional
    public boolean logout(String sessionToken) {
        Optional<AuthenticatedSession> removed = sessionManager.invalidateAndReturn(sessionToken);
        removed.map(AuthenticatedSession::loginHistoryId)
                .ifPresent(loginHistoryRepository::recordLogout);
        return removed.isPresent();
    }
}
