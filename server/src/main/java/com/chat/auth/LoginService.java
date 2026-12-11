package com.chat.auth;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import com.chat.common.SecureTokens;
import com.chat.session.CreatedSession;
import com.chat.session.SessionService;
import com.chat.user.AppUser;
import com.chat.user.Emails;
import com.chat.user.UserRepository;
import com.chat.user.UserStatus;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class LoginService {

    public record LoginResult(AppUser user, CreatedSession session) {}

    private static final String INVALID = "Invalid email or password.";

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final SessionService sessions;
    private final LoginThrottle throttle;
    private final TransactionTemplate tx;
    /** Compared against for unknown emails so both failure paths cost one BCrypt check (R1.5 AC3). */
    private final String dummyHash;

    public LoginService(UserRepository users, PasswordEncoder encoder, SessionService sessions, LoginThrottle throttle,
            PlatformTransactionManager txManager) {
        this.tx = new TransactionTemplate(txManager);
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
        UUID userId = found.get().getId();
        // BCrypt ran without a lock; the session is created under the user-row lock, after re-checking that the
        // account is still ACTIVE with the very hash we verified. So a login racing a deletion or a reset either
        // commits before it (and its session is revoked by it) or fails here.
        return tx.execute(status -> {
            AppUser user = users.findByIdForUpdate(userId)
                    .filter(u -> u.getStatus() == UserStatus.ACTIVE && hash.equals(u.getPasswordHash()))
                    .orElseThrow(LoginService::invalid);
            return new LoginResult(user, sessions.create(userId, keepSignedIn, userAgent, ip));
        });
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.INVALID_CREDENTIALS, INVALID);
    }
}
