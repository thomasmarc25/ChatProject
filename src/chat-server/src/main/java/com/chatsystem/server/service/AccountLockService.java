package com.chatsystem.server.service;

import com.chatsystem.server.repository.UserAccountRepository;
import com.chatsystem.server.repository.UserAccountRepository.AuthUserRecord;
import com.chatsystem.server.repository.UserAccountRepository.UserLockRecord;
import com.chatsystem.server.security.AuthSessionManager;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Shared server-side account lock/unlock operation persisting {@code users.is_locked} in PostgreSQL
 * and immediately revoking active authenticated sessions when an account is locked.
 * <p>
 * Used by Admin User Management ({@code ADMIN_SET_USER_LOCK}) and designed for direct reuse
 * when an administrator locks a reported account from the Spam Reports workflow.
 */
@Service
public class AccountLockService {

    public record AccountLockResultDto(
            long userId,
            String username,
            String fullName,
            String email,
            boolean locked,
            String accountStatus,
            String updatedAt,
            String message
    ) {
    }

    private final UserAccountRepository userAccountRepository;
    private final AuthSessionManager authSessionManager;

    public AccountLockService(
            UserAccountRepository userAccountRepository,
            AuthSessionManager authSessionManager
    ) {
        this.userAccountRepository = userAccountRepository;
        this.authSessionManager = authSessionManager;
    }

    @Transactional
    public AccountLockResultDto lockAccount(long actingAdminId, long targetUserId) {
        return setAccountLocked(actingAdminId, targetUserId, true);
    }

    @Transactional
    public AccountLockResultDto unlockAccount(long actingAdminId, long targetUserId) {
        return setAccountLocked(actingAdminId, targetUserId, false);
    }

    @Transactional
    public AccountLockResultDto setAccountLocked(long actingAdminId, long targetUserId, boolean locked) {
        if (targetUserId <= 0) {
            throw new ProfileException("VALIDATION_ERROR", "Mã tài khoản cần thay đổi trạng thái khóa không hợp lệ.");
        }
        if (actingAdminId > 0 && actingAdminId == targetUserId) {
            throw new ProfileException(
                    "FORBIDDEN",
                    "Không thể thay đổi trạng thái khóa của chính tài khoản quản trị viên đang đăng nhập."
            );
        }

        AuthUserRecord target = userAccountRepository.findActiveById(targetUserId)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy tài khoản đang hoạt động (ID #" + targetUserId + ")."
                ));

        if (!"USER".equalsIgnoreCase(target.role())) {
            throw new ProfileException(
                    "FORBIDDEN",
                    "Không được phép khóa hoặc mở khóa tài khoản quản trị viên (ADMIN)."
            );
        }

        UserLockRecord updated = userAccountRepository.updateLockStatus(targetUserId, locked)
                .orElseThrow(() -> new ProfileException(
                        "NOT_FOUND",
                        "Không tìm thấy tài khoản đang hoạt động (ID #" + targetUserId + ")."
                ));

        if (updated.locked() && authSessionManager != null) {
            authSessionManager.invalidateAllForUser(targetUserId);
        }

        String status = updated.locked() ? "LOCKED" : "ACTIVE";
        String summary = updated.locked()
                ? "Đã khóa tài khoản @" + updated.username()
                        + " (ID #" + updated.id() + "). Người dùng không thể đăng nhập cho đến khi được mở khóa."
                : "Đã mở khóa tài khoản @" + updated.username()
                        + " (ID #" + updated.id() + "). Tài khoản đã khôi phục trạng thái Hoạt động.";

        return new AccountLockResultDto(
                updated.id(),
                updated.username(),
                updated.fullName(),
                updated.email(),
                updated.locked(),
                status,
                updated.updatedAt(),
                summary
        );
    }
}
