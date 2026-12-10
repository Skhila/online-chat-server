package com.chat.realtime;

import com.chat.session.SessionsRevokedEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * After a revocation commits (never on rollback): tells each revoked socket why, then closes it with 4401, then lets
 * the user's remaining tabs know through the broker.
 *
 * <p>The revoked sockets get their {@code session.revoked} frame written directly on the socket, under the same lock
 * as the close, so it deterministically precedes the close (ruling R3); the broker's user-destination delivery is
 * asynchronous and would race with the close. A socket that never subscribed to {@code /user/queue/session} is closed
 * immediately. The broker send afterwards reaches only the still-open tabs of the user.
 */
@Component
public class SessionRevocationListener {

    private static final Logger log = LoggerFactory.getLogger(SessionRevocationListener.class);

    private final WsSessionRegistry registry;
    private final SimpMessagingTemplate messaging;
    private final ObjectMapper json;

    public SessionRevocationListener(WsSessionRegistry registry, SimpMessagingTemplate messaging, ObjectMapper json) {
        this.registry = registry;
        this.messaging = messaging;
        this.json = json;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSessionsRevoked(SessionsRevokedEvent e) {
        try {
            registry.notifyAndCloseAll(e.sessionIds(), "/user" + WebSocketConfig.SESSION_QUEUE, this::payloadBytes);
            for (UUID id : e.sessionIds()) {
                messaging.convertAndSendToUser(e.userId().toString(), WebSocketConfig.SESSION_QUEUE, payload(id));
            }
        } catch (RuntimeException ex) {
            // The revocation is committed; a socket failure must not turn the HTTP response into an error.
            log.warn("Failed to close sockets of revoked sessions", ex);
        }
    }

    private static Map<String, Object> payload(UUID sessionId) {
        return Map.of("type", "session.revoked", "sessionId", sessionId.toString());
    }

    private byte[] payloadBytes(UUID sessionId) {
        try {
            return json.writeValueAsBytes(payload(sessionId));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
