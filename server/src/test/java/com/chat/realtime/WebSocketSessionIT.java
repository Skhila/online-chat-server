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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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

@Timeout(value = 60, unit = TimeUnit.SECONDS)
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

            /** Only ERROR frames reach the session handler. */
            @Override
            public void handleFrame(StompHeaders h, Object payload) {
                events.add("stomp-error:" + h.getFirst("message"));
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

    /** Closed within PRESENCE_BUDGET measured from {@code startNanos} (taken before the revoking HTTP call). */
    private static void assertClosedWithinBudget(Tab t, long startNanos) {
        Duration remaining = PRESENCE_BUDGET.minus(Duration.ofNanos(System.nanoTime() - startNanos));
        assertThat(remaining).as("budget already spent before waiting").isPositive();
        await().atMost(remaining).until(() -> t.closed().isDone());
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

        long start = System.nanoTime();
        a.logout();

        assertClosedWithinBudget(tabA, start);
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

        long start = System.nanoTime();
        assertThat(b.delete("/api/me/sessions/" + a.sessionId()).statusCode()).isEqualTo(204);

        assertClosedWithinBudget(tabA, start);
        assertClosedWithinBudget(tabA2, start);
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
        long start = System.nanoTime();
        assertThat(anonymous.post("/api/auth/password/reset",
                HttpAuthClient.json(Map.of("token", token, "newPassword", "new-password-1"))).statusCode()).isEqualTo(204);

        assertClosedWithinBudget(tabA, start);
        assertClosedWithinBudget(tabB, start);
    }

    /**
     * Review fix: a socket whose send is stalled (another thread holds its send lock, as an in-flight write to a
     * client that stopped reading would) must neither hold up the revoking HTTP request nor delay the other sockets.
     */
    @Test
    void stalledSocketBlocksNeitherTheRequestNorOtherSockets() throws Exception {
        MailpitClient mailpit = new MailpitClient(Containers.mailpitApi());
        mailpit.clear();
        registered();
        HttpAuthClient a = signedIn();
        HttpAuthClient b = signedIn();
        Tab stalledTab = connect(a.sid(), BASE_URL);
        Tab healthyTab = connect(b.sid(), BASE_URL);
        List<Map<String, Object>> receivedByHealthy = subscribeToSessionQueue(healthyTab);
        await().atMost(Duration.ofSeconds(2)).until(() -> registry.sessionQueueSubscriptions(b.sessionId()) == 1);

        WsSessionRegistry.TrackedSession stalled =
                (WsSessionRegistry.TrackedSession) registry.socketsOf(a.sessionId()).iterator().next();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread staller = new Thread(() -> {
            stalled.sendLock.lock();
            try {
                held.countDown();
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                stalled.sendLock.unlock();
            }
        }, "test-stalled-send");
        staller.start();
        try {
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();

            HttpAuthClient anonymous = new HttpAuthClient(PORT);
            anonymous.post("/api/auth/password/reset-request", HttpAuthClient.json(Map.of("email", EMAIL)));
            await().atMost(Duration.ofSeconds(5)).until(() -> mailpit.count() == 1);
            String token = MailpitClient.extractToken(mailpit.latestTextTo(EMAIL));

            // One revocation event for both sessions (reset revokes every other session).
            long start = System.nanoTime();
            int status = anonymous.post("/api/auth/password/reset",
                    HttpAuthClient.json(Map.of("token", token, "newPassword", "new-password-1"))).statusCode();
            Duration requestTime = Duration.ofNanos(System.nanoTime() - start);

            assertThat(status).isEqualTo(204);
            // The request thread only enqueues: it never waits for the stalled socket's lock (1 s).
            assertThat(requestTime).isLessThan(Duration.ofMillis(800));
            assertClosedWithinBudget(healthyTab, start);
            // Processed in parallel: the healthy socket closes while the stalled one is still waiting for its lock.
            assertThat(stalledTab.closed()).isNotDone();
            assertThat(healthyTab.events()).containsExactly("message", "closed");
            assertThat(receivedByHealthy)
                    .containsExactly(Map.of("type", "session.revoked", "sessionId", b.sessionId().toString()));
            // The stalled socket is force-closed (without the lock) within the budget too.
            assertClosedWithinBudget(stalledTab, start);
        } finally {
            release.countDown();
            staller.join(5000);
        }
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

        long start = System.nanoTime();
        assertThat(b.delete("/api/me/sessions/" + a.sessionId()).statusCode()).isEqualTo(204);

        assertClosedWithinBudget(tabA, start);
        Map<String, Object> expected = Map.of("type", "session.revoked", "sessionId", a.sessionId().toString());
        // Deterministic order: the frame is written on A's socket before the close frame (ruling R3).
        assertThat(tabA.events()).containsExactly("message", "closed");
        assertThat(receivedByA).containsExactly(expected);
        // B's tab (same user, still signed in) learns about it through the broker.
        await().atMost(PRESENCE_BUDGET).until(() -> receivedByB.contains(expected));
        assertThat(tabB.closed()).isNotDone();
    }

    /** R1.11 AC1: deleting the account closes every socket of every session of the user. */
    @Test
    void accountDeletionClosesAllTheUsersSockets() throws Exception {
        registered();
        HttpAuthClient a = signedIn();
        HttpAuthClient b = signedIn();
        Tab tabA = connect(a.sid(), BASE_URL);
        Tab tabB = connect(b.sid(), BASE_URL);

        long start = System.nanoTime();
        assertThat(a.delete("/api/me", HttpAuthClient.json(Map.of("password", PASSWORD, "confirmation", "alice")))
                .statusCode()).isEqualTo(204);

        assertClosedWithinBudget(tabA, start);
        assertClosedWithinBudget(tabB, start);
        await().atMost(PRESENCE_BUDGET).until(() ->
                registry.openCount(a.sessionId()) == 0 && registry.openCount(b.sessionId()) == 0);
    }

    /** R2.5 AC4: "sign out all other sessions" closes the other sessions' sockets, not the current one's. */
    @Test
    void signOutAllOthersClosesOnlyTheOtherSessionsSockets() throws Exception {
        registered();
        HttpAuthClient current = signedIn();
        HttpAuthClient other1 = signedIn();
        HttpAuthClient other2 = signedIn();
        Tab tabCurrent = connect(current.sid(), BASE_URL);
        Tab tabOther1 = connect(other1.sid(), BASE_URL);
        Tab tabOther2 = connect(other2.sid(), BASE_URL);

        long start = System.nanoTime();
        assertThat(current.delete("/api/me/sessions?except=current").statusCode()).isEqualTo(204);

        assertClosedWithinBudget(tabOther1, start);
        assertClosedWithinBudget(tabOther2, start);
        await().during(PRESENCE_BUDGET).atMost(PRESENCE_BUDGET.plusSeconds(1))
                .until(() -> !tabCurrent.closed().isDone() && tabCurrent.session().isConnected());
        assertThat(registry.openCount(current.sessionId())).isEqualTo(1);
    }

    /**
     * Review fix (Minor 1): a client can neither subscribe to another socket's broker queue (ids are guessable) nor
     * SEND to broker or user destinations; the legitimate {@code /user/queue/session} subscription still works.
     */
    @Test
    void clientsCannotUseBrokerDestinationsDirectly() throws Exception {
        registered();
        HttpAuthClient a1 = signedIn();
        HttpAuthClient a2 = signedIn();
        HttpAuthClient bob = new HttpAuthClient(PORT);
        java.util.UUID bobId = bob.register("bob@example.com", "bob", PASSWORD);
        bob.login("bob@example.com", PASSWORD);
        java.util.UUID aliceId = jdbc.queryForObject(
                "select id from app_user where username = 'alice'", java.util.UUID.class);
        assertThat(bobId).isNotEqualTo(aliceId);

        Tab alice = connect(a1.sid(), BASE_URL);
        List<Map<String, Object>> aliceReceived = subscribeToSessionQueue(alice);
        await().atMost(Duration.ofSeconds(2)).until(() -> registry.sessionQueueSubscriptions(a1.sessionId()) == 1);
        String aliceQueue = "/queue/session-user" + registry.transportIdsOf(List.of(a1.sessionId())).iterator().next();
        Map<String, Object> fake = Map.of("type", "session.revoked", "sessionId", a1.sessionId().toString());

        // SUBSCRIBE straight to a broker destination: alice's resolved queue, and any topic.
        for (String destination : List.of(aliceQueue, "/topic/anything")) {
            Tab eve = connect(bob.sid(), BASE_URL);
            List<Map<String, Object>> eveReceived = subscribeTo(eve, destination);
            await().atMost(Duration.ofSeconds(2)).until(() -> eve.events().stream().anyMatch(e -> e.startsWith("stomp-error:")));
            assertThat(eveReceived).isEmpty();
        }
        // SEND to the broker queue, or through a user destination: nothing reaches alice.
        for (String destination : List.of(aliceQueue, "/user/" + aliceId + "/queue/session", "/topic/anything")) {
            Tab eve = connect(bob.sid(), BASE_URL);
            eve.session().send(destination, fake);
            await().atMost(Duration.ofSeconds(2)).until(() -> eve.events().stream().anyMatch(e -> e.startsWith("stomp-error:")));
        }
        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(1)).until(aliceReceived::isEmpty);

        // The legitimate path still delivers: alice's other session is revoked, her open tab is told through the broker.
        assertThat(a1.delete("/api/me/sessions/" + a2.sessionId()).statusCode()).isEqualTo(204);
        Map<String, Object> expected = Map.of("type", "session.revoked", "sessionId", a2.sessionId().toString());
        await().atMost(PRESENCE_BUDGET).until(() -> aliceReceived.contains(expected));
        assertThat(aliceReceived).containsExactly(expected);
    }

    private List<Map<String, Object>> subscribeTo(Tab tab, String destination) {
        List<Map<String, Object>> received = new CopyOnWriteArrayList<>();
        tab.session().subscribe(destination, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((Map<String, Object>) payload);
            }
        });
        return received;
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
