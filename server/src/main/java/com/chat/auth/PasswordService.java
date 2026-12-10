package com.chat.auth;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import com.chat.user.AppUser;
import com.chat.user.PasswordPolicy;
import com.chat.user.UserRepository;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordService {

    private final UserRepository users;
    private final PasswordEncoder encoder;

    public PasswordService(UserRepository users, PasswordEncoder encoder) {
        this.users = users;
        this.encoder = encoder;
    }

    /** Voluntary change (R1.8): never touches sessions. */
    @Transactional
    public void change(UUID userId, String currentPassword, String newPassword) {
        AppUser user = users.findById(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.WRONG_PASSWORD, "currentPassword", "Current password is incorrect"));
        if (user.getStatus() != com.chat.user.UserStatus.ACTIVE || user.getPasswordHash() == null || !encoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ApiException(ErrorCode.WRONG_PASSWORD, "currentPassword", "Current password is incorrect");
        }
        PasswordPolicy.check("newPassword", newPassword);
        user.setPasswordHash(encoder.encode(newPassword));
    }
}
