package com.chat.auth;

import com.chat.auth.dto.RegisterRequest;
import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import com.chat.common.Ids;
import com.chat.user.AppUser;
import com.chat.user.PasswordPolicy;
import com.chat.user.UserRepository;
import java.time.Clock;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class RegistrationService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final Clock clock;

    public RegistrationService(UserRepository users, PasswordEncoder encoder, Clock clock) {
        this.users = users;
        this.encoder = encoder;
        this.clock = clock;
    }

    public AppUser register(RegisterRequest req) {
        PasswordPolicy.check("password", req.password());
        AppUser user = new AppUser(
                Ids.newId(), req.normalizedEmail(), req.username(),
                encoder.encode(req.password()), clock.instant());
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            String name = constraintName(e);
            if (name != null && name.contains("ux_user_email")) {
                throw new ApiException(ErrorCode.EMAIL_TAKEN, "email", "Email is already registered");
            }
            if (name != null && name.contains("ux_user_username")) {
                throw new ApiException(ErrorCode.USERNAME_TAKEN, "username", "Username is already taken");
            }
            throw e;
        }
    }

    private static String constraintName(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve && cve.getConstraintName() != null) {
                return cve.getConstraintName();
            }
        }
        return null;
    }
}
