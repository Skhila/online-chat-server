package com.chat.user;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import java.time.Clock;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountDeletionService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public AccountDeletionService(UserRepository users, PasswordEncoder encoder, ApplicationEventPublisher events,
            Clock clock) {
        this.users = users;
        this.encoder = encoder;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Verifies password and exact username, publishes {@link AccountDeletingEvent}, then tombstones (R1.11, R1.12).
     * Holds the user-row lock, so no concurrent change, reset or login can write the row or add a session meanwhile.
     */
    @Transactional
    public void delete(UUID userId, String password, String confirmation) {
        AppUser user = users.findByIdForUpdate(userId)
                .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "Authentication required"));
        if (user.getPasswordHash() == null || password == null || !encoder.matches(password, user.getPasswordHash())) {
            throw new ApiException(ErrorCode.WRONG_PASSWORD, "password", "Password is incorrect");
        }
        if (!user.getUsername().equals(confirmation)) {
            throw new ApiException(ErrorCode.CONFIRMATION_MISMATCH, "confirmation",
                    "Confirmation must match your username exactly");
        }
        events.publishEvent(new AccountDeletingEvent(userId));
        user.tombstone(clock.instant());
    }
}
