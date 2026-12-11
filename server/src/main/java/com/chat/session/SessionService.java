package com.chat.session;

import com.chat.common.ChatProperties;
import com.chat.common.Ids;
import com.chat.common.SecureTokens;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SessionService {

    /** 32 bytes base64url without padding is exactly 43 characters. */
    private static final Pattern TOKEN_FORMAT = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*$");

    private static final Duration LAST_SEEN_GRANULARITY = Duration.ofSeconds(60);

    private final UserSessionRepository sessions;
    private final ChatProperties props;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public SessionService(UserSessionRepository sessions, ChatProperties props, Clock clock,
            ApplicationEventPublisher events) {
        this.events = events;
        this.sessions = sessions;
        this.props = props;
        this.clock = clock;
    }

    @Transactional
    public CreatedSession create(UUID userId, boolean persistent, String userAgent, String ip) {
        String token = SecureTokens.generate();
        Instant now = clock.instant();
        UserSession s = new UserSession(Ids.newId(), userId, SecureTokens.sha256(token), userAgent,
                parseIp(ip), persistent, now, now.plus(props.sessionTtl()));
        sessions.save(s);
        return new CreatedSession(s.getId(), token, persistent);
    }

    /**
     * Looks up a session by the SHA-256 of its token. Any malformed token, or a session whose user is not ACTIVE,
     * yields empty.
     */
    @Transactional
    public Optional<Authenticated> authenticate(String token) {
        if (token == null || !TOKEN_FORMAT.matcher(token).matches()) {
            return Optional.empty();
        }
        Optional<UserSession> found = sessions.findByTokenHashOfActiveUser(SecureTokens.sha256(token));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        UserSession s = found.get();
        Instant now = clock.instant();
        if (!s.getExpiresAt().isAfter(now)) {
            sessions.deleteByIdIfPresent(s.getId());
            return Optional.empty();
        }
        boolean refreshed = false;
        if (!now.isBefore(s.getLastSeenAt().plus(LAST_SEEN_GRANULARITY))) {
            // Bulk UPDATE, not a dirty managed entity: a concurrent delete yields 0 rows (= unauthenticated), not a 500.
            if (sessions.touch(s.getId(), now, now.plus(props.sessionTtl())) == 0) {
                return Optional.empty();
            }
            refreshed = true;
        }
        return Optional.of(new Authenticated(new AuthPrincipal(s.getUserId(), s.getId()), s.isPersistent(), refreshed));
    }

    /**
     * Deletes one session and publishes {@link SessionsRevokedEvent} (for AFTER_COMMIT listeners) only if this
     * call actually removed the row; safe against concurrent deletion.
     */
    @Transactional
    public void revoke(UUID sessionId) {
        Optional<UserSession> found = sessions.findById(sessionId);
        if (found.isEmpty()) {
            return;
        }
        UUID userId = found.get().getUserId();
        if (sessions.deleteByIdIfPresent(sessionId) > 0) {
            events.publishEvent(new SessionsRevokedEvent(userId, List.of(sessionId)));
        }
    }

    @Transactional(readOnly = true)
    public List<UserSession> listFor(UUID userId) {
        return sessions.findByUserIdOrderByLastSeenAtDesc(userId);
    }

    /** Revokes a session only if it belongs to {@code userId}; false when absent or not the user's. */
    @Transactional
    public boolean revokeOwned(UUID userId, UUID sessionId) {
        if (sessions.deleteByIdAndUserIdIfPresent(sessionId, userId) > 0) {
            events.publishEvent(new SessionsRevokedEvent(userId, List.of(sessionId)));
            return true;
        }
        return false;
    }

    /**
     * Deletes all of the user's sessions except {@code keepSessionId} (nullable) with one bulk statement and
     * publishes a single {@link SessionsRevokedEvent} (none when nothing was deleted).
     */
    @Transactional
    public List<UUID> revokeAllExcept(UUID userId, UUID keepSessionId) {
        List<UUID> ids = keepSessionId == null
                ? sessions.findIdsByUserId(userId)
                : sessions.findIdsByUserIdExcept(userId, keepSessionId);
        if (ids.isEmpty() || sessions.deleteAllByIdsIfPresent(ids) == 0) {
            return List.of();
        }
        events.publishEvent(new SessionsRevokedEvent(userId, ids));
        return ids;
    }

    /** Account deletion ends every session (R1.11 AC1); runs inside the deletion transaction. */
    @org.springframework.context.event.EventListener
    void onAccountDeleting(com.chat.user.AccountDeletingEvent e) {
        revokeAllExcept(e.userId(), null);
    }

    /** Parses an IP literal without ever triggering a DNS lookup; anything else is stored as null. */
    static InetAddress parseIp(String ip) {
        if (ip == null || !(IPV4.matcher(ip).matches() || IPV6.matcher(ip).matches())) {
            return null;
        }
        try {
            return InetAddress.getByName(ip);
        } catch (Exception e) {
            return null;
        }
    }
}
