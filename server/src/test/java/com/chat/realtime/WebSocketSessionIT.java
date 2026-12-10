package com.chat.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.chat.support.Containers;
import com.chat.support.HttpAuthClient;
import com.chat.support.MailpitClient;
import com.chat.support.TestBeans;
import com.chat.support.WebIntegrationTestBase;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

class WebSocketSessionIT extends WebIntegrationTestBase {

    private static final Duration PRESENCE_BUDGET = Duration.ofSeconds(2);
    private static final String EMAIL = "alice@example.com";
    private static final String PASSWORD = "correct-horse";

    @Autowired WsSessionRegistry registry;

    private final WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
    private final List<StompSession> opened = new ArrayList<>();

    /** A connected socket plus what happened to it, in arrival order. */
    record Tab(StompSession session, CompletableFuture<Void> closed, List<String> events) {}

    {
        stomp.setMessageConverter(new MappingJackson2MessageConverter());
    }

    @AfterEach
    void disconnect() {
        opened.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
        stomp.stop();
    }

    private Tab connect(String sid, String origin) throws Exception {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        if (sid != null) {
            headers.add("Cookie", "sid=" + sid);
        }
        headers.add("Origin", origin);
        CompletableFuture<Void> closed = new CompletableFuture<>();
        List<String> events = new CopyOnWriteArrayList<>();
        StompSession s = stomp.connectAsync("ws://localhost:" + PORT + "/ws", headers, new StompSessionHandlerAdapter() {
            @Override
            public void handleTransportError(StompSession session, Throwable exception) {
                events.add("closed");
                closed.complete(null);
            }

            @Override
            public void handleException(StompSession session, StompCommand command, StompHeaders h,
                    byte[] payload, Throwable exception) {
                events.add("error:" + exception);
            }
        }).get(5, TimeUnit.SECONDS);
        opened.add(s);
        return new Tab(s, closed, events);
    }

    private HttpAuthClient signedIn() {
        HttpAuthClient c = new HttpAuthClient(PORT);
        c.login(EMAIL, PASSWORD);
        return c;
    }

    private HttpAuthClient registered() {
        HttpAuthClient c = new HttpAuthClient(PORT);
        c.register(EMAIL, "alice", PASSWORD);
        return c;
    }

    private static void assertClosedWithinBudget(Tab t) {
        await().atMost(PRESENCE_BUDGET).until(() -> t.closed().isDone());
    }

    @Test
    void handshakeAuthenticatesWithSessionCookie() throws Exception {
        registered();
        HttpAuthClient a = signedIn();

        Tab tab = connect(a.sid(), BASE_URL);

        assertThat(tab.session().isConnected()).isTrue();
        assertThat(registry.openCount(a.sessionId())).isEqualTo(1);
    }

    @Test
    void handshakeWithoutCookieIsRejected() {
        assertThatThrownBy(() -> connect(null, BASE_URL)).isInstanceOf(ExecutionException.class);
    }

    @Test
    void handshakeWithUnknownCookieIsRejected() {
        assertThatThrownBy(() -> connect("A".repeat(43), BASE_URL)).isInstanceOf(ExecutionException.class);
    }

    @Test
    void handshakeFromForeignOriginIsRejected() {
        registered();
        HttpAuthClient a = signedIn();

        assertThatThrownBy(() -> connect(a.sid(), "http://evil.example")).isInstanceOf(ExecutionException.class);
        assertThat(registry.openCount(a.sessionId())).isZero();
    }

    @Test
    void logoutClosesOnlyThatSessionsSockets() throws Exception {
        registered();
        HttpAuthClient a = signedIn();
        HttpAuthClient b = signedIn();
        Tab tabA = connect(a.sid(), BASE_URL);
        Tab tabB = connect(b.sid(), BASE_URL);

        a.logout();

        assertClosedWithinBudget(tabA);
        await().during(PRESENCE_BUDGET).atMost(PRESENCE_BUDGET.plusSeconds(1))
                .until(() -> !tabB.closed().isDone() && tabB.session().isConnected());
        assertThat(registry.openCount(a.sessionId())).isZero();
        assertThat(registry.openCount(b.sessionId())).isEqualTo(1);
    }

    @Test
    void remoteRevocationClosesSocketWithinPresenceBudget() throws Exception {
        registered();
        HttpAuthClient a = signedIn();
        HttpAuthClient b = signedIn();
        Tab tabA = connect(a.sid(), BASE_URL);
        Tab tabA2 = connect(a.sid(), BASE_URL);

        assertThat(b.delete("/api/me/sessions/" + a.sessionId()).statusCode()).isEqualTo(204);

        assertClosedWithinBudget(tabA);
        assertClosedWithinBudget(tabA2);
        await().atMost(PRESENCE_BUDGET).until(() -> registry.openCount(a.sessionId()) == 0);
    }

    @Test
    void passwordResetClosesOtherSessionsSockets() throws Exception {
        MailpitClient mailpit = new MailpitClient(Containers.mailpitApi());
        mailpit.clear();
        registered();
        Tab tabA = connect(signedIn().sid(), BASE_URL);
        Tab tabB = connect(signedIn().sid(), BASE_URL);

        HttpAuthClient anonymous = new HttpAuthClient(PORT);
        assertThat(anonymous.post("/api/auth/password/reset-request", HttpAuthClient.json(Map.of("email", EMAIL)))
                .statusCode()).isEqualTo(202);
        await().atMost(Duration.ofSeconds(5)).until(() -> mailpit.count() == 1);
        String token = MailpitClient.extractToken(mailpit.latestTextTo(EMAIL));
        assertThat(anonymous.post("/api/auth/password/reset",
                HttpAuthClient.json(Map.of("token", token, "newPassword", "new-password-1"))).statusCode()).isEqualTo(204);

        assertClosedWithinBudget(tabA);
        assertClosedWithinBudget(tabB);
    }

    @Test
    void rolledBackRevocationClosesNoSocket() throws Exception {
        registered();
        HttpAuthClient a = signedIn();
        Tab tabA = connect(a.sid(), BASE_URL);
        TestBeans.FailingDeletionListener.fail = true;
        try {
            int status = a.delete("/api/me", HttpAuthClient.json(Map.of("password", PASSWORD, "confirmation", "alice")))
                    .statusCode();
            assertThat(status).isGreaterThanOrEqualTo(500);
        } finally {
            TestBeans.FailingDeletionListener.fail = false;
        }

        await().during(PRESENCE_BUDGET).atMost(PRESENCE_BUDGET.plusSeconds(1)).until(() -> !tabA.closed().isDone());
        assertThat(registry.openCount(a.sessionId())).isEqualTo(1);
    }

    @Test
    void revokedTabIsToldWhy() throws Exception {
        registered();
        HttpAuthClient a = signedIn();
        HttpAuthClient b = signedIn();
        Tab tabA = connect(a.sid(), BASE_URL);
        Tab tabB = connect(b.sid(), BASE_URL);
        List<Map<String, Object>> receivedByA = subscribeToSessionQueue(tabA);
        List<Map<String, Object>> receivedByB = subscribeToSessionQueue(tabB);
        await().atMost(Duration.ofSeconds(2)).until(() ->
                registry.sessionQueueSubscriptions(a.sessionId()) == 1
                        && registry.sessionQueueSubscriptions(b.sessionId()) == 1);

        assertThat(b.delete("/api/me/sessions/" + a.sessionId()).statusCode()).isEqualTo(204);

        assertClosedWithinBudget(tabA);
        Map<String, Object> expected = Map.of("type", "session.revoked", "sessionId", a.sessionId().toString());
        // Deterministic order: the frame is written on A's socket before the close frame (ruling R3).
        assertThat(tabA.events()).containsExactly("message", "closed");
        assertThat(receivedByA).containsExactly(expected);
        // B's tab (same user, still signed in) learns about it through the broker.
        await().atMost(PRESENCE_BUDGET).until(() -> receivedByB.contains(expected));
        assertThat(tabB.closed()).isNotDone();
    }

    private List<Map<String, Object>> subscribeToSessionQueue(Tab tab) {
        List<Map<String, Object>> received = new CopyOnWriteArrayList<>();
        tab.session().subscribe("/user/queue/session", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((Map<String, Object>) payload);
                tab.events().add("message");
            }
        });
        return received;
    }
}
