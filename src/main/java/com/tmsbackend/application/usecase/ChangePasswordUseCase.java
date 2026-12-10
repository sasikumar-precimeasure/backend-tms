package com.tmsbackend.application.usecase;

import com.tmsbackend.application.audit.Auditable;
import com.tmsbackend.domain.model.AuditEventType;
import com.tmsbackend.domain.model.User;
import com.tmsbackend.domain.port.PasswordHasherPort;
import com.tmsbackend.domain.port.RefreshTokenRepositoryPort;
import com.tmsbackend.domain.port.UserRepositoryPort;
import org.springframework.stereotype.Component;

// Password changes made while logged in, as opposed to the emailed-token
// flow in ResetPasswordUseCase:
//   - changeOwnPassword: any logged-in user, proving the current password.
//     This is also the only way the built-in admin account can change its
//     password, since ForgotPasswordUseCase refuses it on purpose.
//   - resetUserPassword: an administrator setting another user's password
//     (the web layer gates it on the caller's Users-menu write permission).
// Both revoke every refresh token for the affected user, so existing
// sessions end once their short-lived access token expires - the same rule
// ResetPasswordUseCase applies.
@Component
public class ChangePasswordUseCase {
    // Matches the frontend's existing rule for new users (UserFormPage).
    static final int MIN_LENGTH = 6;

    public static class WrongCurrentPasswordException extends RuntimeException {
        public WrongCurrentPasswordException() {
            super("Current password is incorrect");
        }
    }

    public static class WeakPasswordException extends RuntimeException {
        public WeakPasswordException() {
            super("New password must be at least " + MIN_LENGTH + " characters");
        }
    }

    private final UserRepositoryPort userRepository;
    private final PasswordHasherPort passwordHasher;
    private final RefreshTokenRepositoryPort refreshTokenRepository;

    public ChangePasswordUseCase(
            UserRepositoryPort userRepository,
            PasswordHasherPort passwordHasher,
            RefreshTokenRepositoryPort refreshTokenRepository) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.refreshTokenRepository = refreshTokenRepository;
    }

    @Auditable(
            type = AuditEventType.PASSWORD_CHANGED,
            description = "'Changed own password'")
    public void changeOwnPassword(Long actingUserId, String currentPassword, String newPassword, String confirmPassword) {
        User user = userRepository.findById(actingUserId).orElseThrow(ManageUsersUseCase.UserNotFoundException::new);
        if (!passwordHasher.matches(currentPassword, user.passwordHash())) {
            throw new WrongCurrentPasswordException();
        }
        validateNew(newPassword, confirmPassword);
        save(user, newPassword);
    }

    @Auditable(
            type = AuditEventType.PASSWORD_RESET_BY_ADMIN,
            description = "'Reset password for user ' + #result.userName()")
    public User resetUserPassword(Long actingAdminId, Long userId, String newPassword, String confirmPassword) {
        User user = userRepository.findById(userId).orElseThrow(ManageUsersUseCase.UserNotFoundException::new);
        validateNew(newPassword, confirmPassword);
        return save(user, newPassword);
    }

    private void validateNew(String newPassword, String confirmPassword) {
        if (!newPassword.equals(confirmPassword)) {
            throw new ResetPasswordUseCase.PasswordMismatchException();
        }
        if (newPassword.trim().length() < MIN_LENGTH) {
            throw new WeakPasswordException();
        }
    }

    private User save(User user, String newPassword) {
        User updated = new User(
                user.id(), user.userName(), user.fullName(), user.email(), user.mobile(),
                passwordHasher.hash(newPassword), user.status(), user.createdDate(), user.lastLoginAt(),
                user.roleId(), user.role(), user.permissions(), user.imgUrl(), user.timezone(), user.dateFormat());
        User saved = userRepository.save(updated);
        refreshTokenRepository.revokeAllForUser(user.id());
        return saved;
    }
}
