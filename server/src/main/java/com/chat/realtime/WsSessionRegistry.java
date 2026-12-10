package com.chat.realtime;

import com.chat.session.UserSessionRepository;
import java.io.IOException;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompEncoder;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

/**
 * Open WebSocket connections by chat session id ({@code user_session.id}).
 *
 * <p>{@link #decorate} wraps every transport session in a {@link TrackedSession} whose sends and closes are serialized
 * by one lock, and hands that wrapper to the STOMP handler, so every frame the broker writes goes through the same
 * lock. That lets {@link #notifyAndCloseAll} write a final STOMP MESSAGE frame and then the close frame with nothing
 * able to interleave: the client always sees the message before the close (ruling R3), without timers.
 */
@Component
public class WsSessionRegistry {

    public static final CloseStatus REVOKED = new CloseStatus(4401, "session revoked");

    private static final Logger log = LoggerFactory.getLogger(WsSessionRegistry.class);
    /** Upper bound on waiting for an in-flight send before closing anyway (keeps the 2 s presence budget). */
    private static final long LOCK_WAIT_MS = 500;
    private static final StompEncoder ENCODER = new StompEncoder();

    private final ConcurrentHashMap<UUID, Set<WebSocketSession>> bySessionId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TrackedSession> byTransportId = new ConcurrentHashMap<>();
    private final UserSessionRepository userSessions;

    public WsSessionRegistry(UserSessionRepository userSessions) {
        this.userSessions = userSessions;
    }

    /** Transport decorator: registers on connect, unregisters on close (whatever the reason). */
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession raw) throws Exception {
                TrackedSession tracked = register(raw);
                super.afterConnectionEstablished(tracked);
                // Closes the race with a revocation that committed between the handshake and register().
                if (tracked.chatSessionId != null && !userSessions.existsById(tracked.chatSessionId)) {
                    tracked.close(REVOKED);
                }
            }

            @Override
            public void handleMessage(WebSocketSession raw, WebSocketMessage<?> message) throws Exception {
                super.handleMessage(tracked(raw), message);
            }

            @Override
            public void handleTransportError(WebSocketSession raw, Throwable exception) throws Exception {
                super.handleTransportError(tracked(raw), exception);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) throws Exception {
                WebSocketSession tracked = tracked(raw);
                unregister(raw.getId());
                super.afterConnectionClosed(tracked, status);
            }
        };
    }

    public int openCount(UUID sessionId) {
        Set<WebSocketSession> set = bySessionId.get(sessionId);
        return set == null ? 0 : set.size();
    }

    /** Number of {@code /user/queue/session} subscriptions across this chat session's sockets. */
    public int sessionQueueSubscriptions(UUID sessionId) {
        Set<WebSocketSession> set = bySessionId.get(sessionId);
        return set == null ? 0 : set.stream().mapToInt(s -> ((TrackedSession) s).queueSubscriptions.size()).sum();
    }

    /** Closes every socket of these chat sessions with {@link #REVOKED}. */
    public void closeAll(Collection<UUID> sessionIds) {
        notifyAndCloseAll(sessionIds, null, null);
    }

    /**
     * For each socket of each session: writes {@code payloadFor.apply(sessionId)} as a STOMP MESSAGE frame to every
     * subscription the socket holds on {@code destination}, then closes it with {@link #REVOKED}. Synchronous: when
     * this returns, the frames and the close have been handed to the transport.
     */
    public void notifyAndCloseAll(Collection<UUID> sessionIds, String destination,
            Function<UUID, byte[]> payloadFor) {
        for (UUID id : sessionIds) {
            Set<WebSocketSession> set = bySessionId.get(id);
            if (set == null) {
                continue;
            }
            byte[] payload = payloadFor == null ? null : payloadFor.apply(id);
            for (WebSocketSession s : set) {
                ((TrackedSession) s).notifyAndClose(destination, payload);
            }
        }
    }

    /** Inbound-channel interceptor that records which subscriptions target {@code destination}. */
    ChannelInterceptor subscriptionTracker(String destination) {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor acc = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (acc == null || acc.getCommand() == null || acc.getSessionId() == null) {
                    return message;
                }
                TrackedSession t = byTransportId.get(acc.getSessionId());
                if (t == null || acc.getSubscriptionId() == null) {
                    return message;
                }
                if (acc.getCommand() == StompCommand.SUBSCRIBE && destination.equals(acc.getDestination())) {
                    t.queueSubscriptions.add(acc.getSubscriptionId());
                } else if (acc.getCommand() == StompCommand.UNSUBSCRIBE) {
                    t.queueSubscriptions.remove(acc.getSubscriptionId());
                }
                return message;
            }
        };
    }

    private TrackedSession register(WebSocketSession raw) {
        UUID chatSessionId = (UUID) raw.getAttributes().get(SessionIdHandshakeInterceptor.SESSION_ID_ATTRIBUTE);
        TrackedSession t = new TrackedSession(raw, chatSessionId);
        byTransportId.put(raw.getId(), t);
        if (chatSessionId != null) {
            bySessionId.computeIfAbsent(chatSessionId, k -> ConcurrentHashMap.newKeySet()).add(t);
        }
        return t;
    }

    private void unregister(String transportId) {
        TrackedSession t = byTransportId.remove(transportId);
        if (t != null && t.chatSessionId != null) {
            bySessionId.computeIfPresent(t.chatSessionId, (k, set) -> {
                set.remove(t);
                return set.isEmpty() ? null : set;
            });
        }
    }

    private WebSocketSession tracked(WebSocketSession raw) {
        TrackedSession t = byTransportId.get(raw.getId());
        return t != null ? t : raw;
    }

    /** A transport session whose sends and closes are serialized by one lock. */
    static final class TrackedSession extends WebSocketSessionDecorator {
        final UUID chatSessionId;
        final Set<String> queueSubscriptions = ConcurrentHashMap.newKeySet();
        private final ReentrantLock lock = new ReentrantLock();

        TrackedSession(WebSocketSession delegate, UUID chatSessionId) {
            super(delegate);
            this.chatSessionId = chatSessionId;
        }

        @Override
        public void sendMessage(WebSocketMessage<?> message) throws IOException {
            lock.lock();
            try {
                super.sendMessage(message);
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void close() throws IOException {
            close(CloseStatus.NORMAL);
        }

        @Override
        public void close(CloseStatus status) throws IOException {
            lock.lock();
            try {
                super.close(status);
            } finally {
                lock.unlock();
            }
        }

        /** Last frames then close, atomically with respect to other sends; never throws. */
        void notifyAndClose(String destination, byte[] payload) {
            boolean locked = false;
            try {
                locked = lock.tryLock(LOCK_WAIT_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try {
                if (locked && payload != null && isOpen()) {
                    for (String subscriptionId : queueSubscriptions) {
                        getDelegate().sendMessage(frame(destination, subscriptionId, payload));
                    }
                }
            } catch (Exception e) {
                log.debug("Could not notify WebSocket session {} of revocation", getId(), e);
            } finally {
                try {
                    getDelegate().close(REVOKED);
                } catch (Exception e) {
                    log.debug("Could not close WebSocket session {}", getId(), e);
                }
                if (locked) {
                    lock.unlock();
                }
            }
        }

        private static TextMessage frame(String destination, String subscriptionId, byte[] payload) {
            StompHeaderAccessor acc = StompHeaderAccessor.create(StompCommand.MESSAGE);
            acc.setNativeHeader(StompHeaderAccessor.STOMP_DESTINATION_HEADER, destination);
            acc.setNativeHeader(StompHeaderAccessor.STOMP_SUBSCRIPTION_HEADER, subscriptionId);
            acc.setNativeHeader(StompHeaderAccessor.STOMP_MESSAGE_ID_HEADER, UUID.randomUUID().toString());
            acc.setNativeHeader(StompHeaderAccessor.STOMP_CONTENT_TYPE_HEADER, MimeTypeUtils.APPLICATION_JSON_VALUE);
            return new TextMessage(ENCODER.encode(acc.getMessageHeaders(), payload));
        }
    }
}
