package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.common.SecureTokens;
import com.chat.session.SessionsRevokedEvent;
import com.chat.support.AuthFixtures;
import com.chat.support.IntegrationTestBase;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

@RecordApplicationEvents
class LogoutIT extends IntegrationTestBase {

    private static final String EMAIL = "alice@example.com";

    /** Collects events from every thread (ApplicationEvents only records the test thread). */
    static class Collector {
        final List<SessionsRevokedEvent> seen = new CopyOnWriteArrayList<>();

        @EventListener
        void on(SessionsRevokedEvent e) {
            seen.add(e);
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        Collector collector() {
            return new Collector();
        }
    }

    @Autowired Collector collector;

    @BeforeEach
    void clearCollector() {
        collector.seen.clear();
    }

    private UUID sessionIdOf(Cookie c) {
        return jdbc.queryForObject("SELECT id FROM user_session WHERE token_hash = ?", UUID.class,
                SecureTokens.sha256(c.getValue()));
    }

    private MockHttpServletResponse logout(Cookie sid) throws Exception {
        var req = post("/api/auth/logout").with(csrf());
        if (sid != null) {
            req = req.cookie(sid);
        }
        return mvc.perform(req).andExpect(status().isNoContent()).andReturn().getResponse();
    }

    private void assertCleared(MockHttpServletResponse res) {
        String sid = res.getHeaders(HttpHeaders.SET_COOKIE).stream().filter(h -> h.startsWith("sid=")).findFirst()
                .orElseThrow(() -> new AssertionError("no sid Set-Cookie"));
        assertThat(sid).startsWith("sid=;").containsIgnoringCase("Max-Age=0");
    }

    @Test
    void logoutRevokesOnlyCurrentSession(ApplicationEvents events) throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        Cookie a = AuthFixtures.login(mvc, EMAIL, AuthFixtures.DEFAULT_PASSWORD, false);
        Cookie b = AuthFixtures.login(mvc, EMAIL, AuthFixtures.DEFAULT_PASSWORD, false);
        UUID aId = sessionIdOf(a);
        UUID bId = sessionIdOf(b);

        assertCleared(logout(a));

        assertThat(jdbc.queryForList("SELECT id FROM user_session", UUID.class)).containsExactly(bId);
        mvc.perform(get("/api/me").cookie(b)).andExpect(status().isOk());
        List<SessionsRevokedEvent> evs = events.stream(SessionsRevokedEvent.class).toList();
        assertThat(evs).hasSize(1);
        assertThat(evs.get(0).sessionIds()).containsExactly(aId);
    }

    @Test
    void oldCookieIs401AfterLogout() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, EMAIL, "Alice");
        logout(a);
        mvc.perform(get("/api/me").cookie(a)).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutWithoutSessionIsIdempotent() throws Exception {
        assertCleared(logout(null));
        assertCleared(logout(new Cookie("sid", "A".repeat(43))));
        assertCleared(logout(new Cookie("sid", "garbage")));
    }

    @Test
    void concurrentLogoutsBothSucceedAndEmitOneEvent() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, EMAIL, "Alice");
        List<MockHttpServletResponse> res = runConcurrently(() -> logout(a), () -> logout(a));
        res.forEach(this::assertCleared);
        assertThat(collector.seen).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_session", Integer.class)).isZero();
    }

    private <T> List<T> runConcurrently(Callable<T> x, Callable<T> y) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            Future<T> fx = pool.submit(() -> { go.await(); return x.call(); });
            Future<T> fy = pool.submit(() -> { go.await(); return y.call(); });
            go.countDown();
            return List.of(fx.get(), fy.get());
        } finally {
            pool.shutdownNow();
        }
    }
}
