package com.chat.auth;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import com.chat.common.SecureTokens;
import com.chat.session.CreatedSession;
import com.chat.session.SessionService;
import com.chat.user.AppUser;
import com.chat.user.Emails;
import com.chat.user.UserRepository;
import java.time.Duration;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class LoginService {

    public record LoginResult(AppUser user, CreatedSession session) {}

    private static final String INVALID = "Invalid email or password.";

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final SessionService sessions;
    private final LoginThrottle throttle;
    /** Compared against for unknown emails so both failure paths cost one BCrypt check (R1.5 AC3). */
    private final String dummyHash;

    public LoginService(UserRepository users, PasswordEncoder encoder, SessionService sessions, LoginThrottle throttle) {
        this.users = users;
        this.encoder = encoder;
        this.sessions = sessions;
        this.throttle = throttle;
        this.dummyHash = encoder.encode(SecureTokens.generate());
    }

    public LoginResult login(String email, String password, boolean keepSignedIn, String userAgent, String ip) {
        String normalized = Emails.normalize(email);
        String key = LoginThrottle.key(normalized, ip);
        Optional<Duration> blocked = throttle.blockedFor(key);
        if (blocked.isPresent()) {
            throw new TooManyAttemptsException(blocked.get());
        }
        Optional<AppUser> found = users.findActiveByEmail(normalized);
        String hash = found.map(AppUser::getPasswordHash).orElse(null);
        if (hash == null) {
            encoder.matches(password, dummyHash);
            throttle.recordFailure(key);
            throw invalid();
        }
        if (!encoder.matches(password, hash)) {
            throttle.recordFailure(key);
            throw invalid();
        }
        throttle.reset(key);
        AppUser user = found.get();
        return new LoginResult(user, sessions.create(user.getId(), keepSignedIn, userAgent, ip));
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.INVALID_CREDENTIALS, INVALID);
    }
}
