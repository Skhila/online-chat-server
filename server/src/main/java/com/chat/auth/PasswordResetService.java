package com.chat.auth;

import com.chat.common.ApiException;
import com.chat.common.ChatProperties;
import com.chat.common.ErrorCode;
import com.chat.common.Ids;
import com.chat.common.SecureTokens;
import com.chat.session.CreatedSession;
import com.chat.session.SessionService;
import com.chat.user.AppUser;
import com.chat.user.Emails;
import com.chat.user.PasswordPolicy;
import com.chat.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordResetService {

    private final UserRepository users;
    private final PasswordResetTokenRepository tokens;
    private final SessionService sessions;
    private final PasswordEncoder encoder;
    private final ChatProperties props;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public PasswordResetService(UserRepository users, PasswordResetTokenRepository tokens, SessionService sessions,
            PasswordEncoder encoder, ChatProperties props, Clock clock, ApplicationEventPublisher events) {
        this.users = users;
        this.tokens = tokens;
        this.sessions = sessions;
        this.encoder = encoder;
        this.props = props;
        this.clock = clock;
        this.events = events;
    }

    /** Silent for unknown/blank addresses; otherwise replaces any unused token and queues the mail (R1.9, R1.10 AC3). */
    @Transactional
    public void requestReset(String email) {
        String normalized = Emails.normalize(email);
        if (normalized == null || normalized.isEmpty()) {
            return;
        }
        users.findActiveByEmail(normalized).ifPresent(user -> {
            tokens.deleteUnusedByUserId(user.getId());
            String token = SecureTokens.generate();
            Instant now = clock.instant();
            tokens.save(new PasswordResetToken(Ids.newId(), user.getId(), SecureTokens.sha256(token), now,
                    now.plus(props.resetTokenTtl())));
            events.publishEvent(new ResetMailRequested(user.getEmail(),
                    props.baseUrl() + "/reset-password?token=" + token));
        });
    }

    @Transactional
    public CreatedSession resetPassword(String token, String newPassword, String userAgent, String ip) {
        PasswordPolicy.check("newPassword", newPassword);
        if (token == null || token.isBlank()) {
            throw invalid();
        }
        byte[] hash = SecureTokens.sha256(token);
        UUID userId = tokens.findUserIdByTokenHash(hash).orElseThrow(PasswordResetService::invalid);
        String newHash = encoder.encode(newPassword);
        // User-row lock first (same order as deletion: user, then tokens and sessions). It serializes with deletion,
        // password change and login's session creation, so a login that checked the old password cannot add a
        // session after revokeAllExcept below has listed the sessions.
        AppUser user = users.findByIdForUpdate(userId)
                .filter(u -> u.getStatus() == com.chat.user.UserStatus.ACTIVE)
                .orElseThrow(PasswordResetService::invalid);
        List<UUID> consumed = tokens.consume(hash, clock.instant());
        if (consumed.isEmpty() || !consumed.get(0).equals(userId)) {
            throw invalid();
        }
        user.setPasswordHash(newHash);
        CreatedSession created = sessions.create(userId, false, userAgent, ip);
        sessions.revokeAllExcept(userId, created.sessionId());
        return created;
    }

    /** Account deletion removes every reset token of the user (R1.12 AC2); inside the deletion transaction. */
    @org.springframework.context.event.EventListener
    void onAccountDeleting(com.chat.user.AccountDeletingEvent e) {
        tokens.deleteAllByUserId(e.userId());
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.INVALID_RESET_TOKEN, null, "Reset link is invalid or has expired");
    }
}
