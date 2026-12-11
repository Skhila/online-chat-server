package com.chat.realtime;

import com.chat.session.SessionsRevokedEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * After a revocation commits (never on rollback): tells each revoked socket why, then closes it with 4401; and lets
 * the user's remaining tabs know through the broker. Only enqueues work: the revoking HTTP request never waits on a
 * socket.
 *
 * <p>The revoked sockets get their {@code session.revoked} frame written directly on the socket, under the same lock
 * as the close, so it deterministically precedes the close (ruling R3); the broker's user-destination delivery is
 * asynchronous and would race with the close. A socket that never subscribed to {@code /user/queue/session} is just
 * closed. The broker copy is addressed to each of the user's other STOMP sessions individually, so a revoked socket
 * never receives it twice.
 */
@Component
public class SessionRevocationListener {

    private static final Logger log = LoggerFactory.getLogger(SessionRevocationListener.class);

    private final WsSessionRegistry registry;
    private final SimpMessagingTemplate messaging;
    private final SimpUserRegistry users;
    private final ObjectMapper json;

    public SessionRevocationListener(WsSessionRegistry registry, SimpMessagingTemplate messaging,
            SimpUserRegistry users, ObjectMapper json) {
        this.registry = registry;
        this.messaging = messaging;
        this.users = users;
        this.json = json;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSessionsRevoked(SessionsRevokedEvent e) {
        try {
            Set<String> revokedSockets = registry.transportIdsOf(e.sessionIds());
            registry.notifyAndCloseAll(e.sessionIds(), "/user" + WebSocketConfig.SESSION_QUEUE, this::payloadBytes);
            notifyOtherTabs(e, revokedSockets);
        } catch (RuntimeException ex) {
            // The revocation is committed; a socket failure must not turn the HTTP response into an error.
            log.warn("Failed to close sockets of revoked sessions", ex);
        }
    }

    private void notifyOtherTabs(SessionsRevokedEvent e, Set<String> revokedSockets) {
        String user = e.userId().toString();
        SimpUser simpUser = users.getUser(user);
        if (simpUser == null) {
            return;
        }
        for (SimpSession s : simpUser.getSessions()) {
            if (revokedSockets.contains(s.getId())) {
                continue;
            }
            for (UUID id : e.sessionIds()) {
                SimpMessageHeaderAccessor h = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
                h.setSessionId(s.getId());
                h.setLeaveMutable(true);
                messaging.convertAndSendToUser(user, WebSocketConfig.SESSION_QUEUE, payload(id), h.getMessageHeaders());
            }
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
