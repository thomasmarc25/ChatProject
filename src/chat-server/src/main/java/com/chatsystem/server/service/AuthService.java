package com.chatsystem.server.service;

import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.AppOpenEventRepository.AppOpenRecord;
import com.chatsystem.server.repository.LoginHistoryRepository;
import com.chatsystem.server.repository.LoginHistoryRepository.LoginHistoryRecord;
import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.security.AuthSessionManager.AuthenticatedSession;
import com.chatsystem.server.security.PasswordHasher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;
import java.util.Set;

/**
 * Verifies username/password credentials against PostgreSQL {@code users}, enforces
 * {@code deleted_at IS NULL} and {@code is_locked = FALSE}, records each successful
 * login in {@code login_history} using PostgreSQL server timestamps, records at most
 * one {@code app_open_events} row per {@code (launch_id, user_id)}, and manages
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

    public record LoginResult(
            String sessionToken,
            RegisteredUserDto user,
            long loginHistoryId,
            Long appOpenEventId,
            boolean appOpenCreated
    ) {
    }

    private final UserAccountRepository userAccountRepository;
    private final LoginHistoryRepository loginHistoryRepository;
    private final AppOpenEventService appOpenEventService;
    private final PasswordHasher passwordHasher;
    private final AuthSessionManager sessionManager;

    public AuthService(
            UserAccountRepository userAccountRepository,
            LoginHistoryRepository loginHistoryRepository,
            AppOpenEventService appOpenEventService,
            PasswordHasher passwordHasher,
            AuthSessionManager sessionManager
    ) {
        this.userAccountRepository = userAccountRepository;
        this.loginHistoryRepository = loginHistoryRepository;
        this.appOpenEventService = appOpenEventService;
        this.passwordHasher = passwordHasher;
        this.sessionManager = sessionManager;
    }

    @Transactional
    public LoginResult login(String rawUsername, String rawPassword) {
        return login(rawUsername, rawPassword, null, null);
    }

    @Transactional
    public LoginResult login(String rawUsername, String rawPassword, String remoteIp) {
        return login(rawUsername, rawPassword, remoteIp, null);
    }

    @Transactional
    public LoginResult login(String rawUsername, String rawPassword, String remoteIp, String rawLaunchId) {
        String username = rawUsername == null ? "" : rawUsername.strip().replace("@", "");
        if (username.isEmpty()) {
            throw new AuthException("VALIDATION_ERROR", "Vui lòng nhập tên đăng nhập.");
        }
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new AuthException("VALIDATION_ERROR", "Vui lòng nhập mật khẩu.");
        }
        if (rawLaunchId != null && !rawLaunchId.isBlank()) {
            // Validate launchId format before authenticating/writing so malformed requests fail cleanly
            AppOpenEventService.parseLaunchId(rawLaunchId);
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
        Long appOpenId = null;
        boolean appOpenCreated = false;
        if (rawLaunchId != null && !rawLaunchId.isBlank()) {
            AppOpenRecord appOpen = appOpenEventService.recordAppOpen(user.id(), rawLaunchId);
            appOpenId = appOpen.id();
            appOpenCreated = appOpen.created();
        }

        AuthenticatedSession session = sessionManager.createSession(
                user.id(),
                user.username(),
                user.role(),
                history.id()
        );
        return new LoginResult(session.token(), user.toPublicDto(), history.id(), appOpenId, appOpenCreated);
    }

    @Transactional
    public AppOpenRecord recordAppOpenForSession(String sessionToken, String rawLaunchId) {
        RegisteredUserDto actingUser = requireAuthenticatedUser(sessionToken);
        return appOpenEventService.recordAppOpen(actingUser.id(), rawLaunchId);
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
    public void changePassword(
            String sessionToken,
            String currentPassword,
            String newPassword,
            String confirmNewPassword
    ) {
        RegisteredUserDto actingUser = requireAuthenticatedUser(sessionToken);

        if (currentPassword == null || currentPassword.isEmpty()) {
            throw new AuthException("VALIDATION_ERROR", "Vui lòng nhập mật khẩu hiện tại.");
        }
        if (newPassword == null || newPassword.isBlank()) {
            throw new AuthException("VALIDATION_ERROR", "Vui lòng nhập mật khẩu mới.");
        }
        if (newPassword.length() < 6) {
            throw new AuthException("VALIDATION_ERROR", "Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        if (newPassword.length() > 128) {
            throw new AuthException("VALIDATION_ERROR", "Mật khẩu mới không được vượt quá 128 ký tự.");
        }
        if (confirmNewPassword == null || !newPassword.equals(confirmNewPassword)) {
            throw new AuthException("VALIDATION_ERROR", "Xác nhận mật khẩu mới không khớp.");
        }
        if (newPassword.equals(currentPassword)) {
            throw new AuthException("VALIDATION_ERROR", "Mật khẩu mới phải khác mật khẩu hiện tại.");
        }

        AuthUserRecord liveUser = userAccountRepository.findActiveById(actingUser.id())
                .orElseThrow(() -> new AuthException(
                        "UNAUTHENTICATED",
                        "Tài khoản không còn tồn tại hoặc đã bị vô hiệu hóa."
                ));

        if (!passwordHasher.matches(currentPassword, liveUser.passwordHash())) {
            throw new AuthException(
                    "INVALID_CURRENT_PASSWORD",
                    "Mật khẩu hiện tại không chính xác."
            );
        }

        String newHash = passwordHasher.hash(newPassword);
        boolean updated = userAccountRepository.updatePasswordHash(actingUser.id(), newHash);
        if (!updated) {
            throw new AuthException(
                    "UNAUTHENTICATED",
                    "Không thể cập nhật mật khẩu vì tài khoản không còn hoạt động."
            );
        }
    }

    public void awaitPresence(String sessionToken) {
        sessionManager.awaitPresence(sessionToken);
    }

    public boolean startPresence(String sessionToken) {
        return sessionManager.startPresence(sessionToken);
    }

    @Transactional
    public void expireUnattached(String sessionToken) {
        sessionManager.expireUnattached(sessionToken).map(AuthenticatedSession::loginHistoryId)
                .ifPresent(loginHistoryRepository::recordLogout);
    }

    public boolean isSessionActive(String token) {
        return sessionManager.isActive(token);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeUserSessions(long userId) {
        Set<Long> loginHistoryIds = Set.copyOf(loginHistoryRepository.recordLogoutForUser(userId));
        // A new login after the commit has a different history ID and keeps its session.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sessionManager.invalidateByLoginHistoryIds(loginHistoryIds);
            }
        });
    }

    @Transactional
    public boolean logout(String sessionToken) {
        Optional<AuthenticatedSession> removed = sessionManager.invalidateAndReturn(sessionToken);
        removed.map(AuthenticatedSession::loginHistoryId)
                .ifPresent(loginHistoryRepository::recordLogout);
        return removed.isPresent();
    }
}
