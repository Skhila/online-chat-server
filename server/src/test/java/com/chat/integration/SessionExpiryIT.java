package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.session.SessionCleanupJob;
import com.chat.support.AuthFixtures;
import com.chat.support.IntegrationTestBase;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.scheduling.support.CronExpression;
import java.time.ZoneId;
import java.time.ZonedDateTime;

class SessionExpiryIT extends IntegrationTestBase {

    private static final String EMAIL = "alice@example.com";

    private Cookie loginAlice(boolean keep) throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        return AuthFixtures.login(mvc, EMAIL, AuthFixtures.DEFAULT_PASSWORD, keep);
    }

    private MockHttpServletResponse me(Cookie sid, int expected) throws Exception {
        return mvc.perform(get("/api/me").cookie(sid)).andExpect(status().is(expected)).andReturn().getResponse();
    }

    private Instant lastSeen() {
        return jdbc.queryForObject("SELECT last_seen_at FROM user_session", java.sql.Timestamp.class).toInstant();
    }

    @Test
    void persistentSessionSlidesOnUse() throws Exception {
        Cookie sid = loginAlice(true);
        clock.advance(Duration.ofDays(29));
        MockHttpServletResponse res = me(sid, 200);
        List<String> sets = res.getHeaders(HttpHeaders.SET_COOKIE).stream().filter(h -> h.startsWith("sid=")).toList();
        assertThat(sets).hasSize(1);
        assertThat(sets.get(0)).contains("Max-Age=2592000");
        clock.advance(Duration.ofDays(29));
        me(sid, 200);
        clock.advance(Duration.ofDays(31));
        me(sid, 401);
    }

    @Test
    void browserSessionRefreshDoesNotAddMaxAge() throws Exception {
        Cookie sid = loginAlice(false);
        clock.advance(Duration.ofMinutes(2));
        MockHttpServletResponse res = me(sid, 200);
        assertThat(res.getHeaders(HttpHeaders.SET_COOKIE)).noneMatch(h -> h.startsWith("sid="));
    }

    @Test
    void lastSeenRefreshedAtMostOncePerMinute() throws Exception {
        Cookie sid = loginAlice(false);
        Instant initial = lastSeen();
        clock.advance(Duration.ofSeconds(10));
        me(sid, 200);
        assertThat(lastSeen()).isEqualTo(initial);
        clock.advance(Duration.ofSeconds(51));
        me(sid, 200);
        assertThat(lastSeen()).isEqualTo(clock.instant());
    }

    @Test
    void expiredCookieIs401AndRowRemoved() throws Exception {
        Cookie sid = loginAlice(true);
        clock.advance(Duration.ofDays(30).plusSeconds(1));
        me(sid, 401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_session", Integer.class)).isZero();
    }

    @Test
    void concurrentRequestsWithSameExpiredCookieBoth401() throws Exception {
        Cookie sid = loginAlice(true);
        clock.advance(Duration.ofDays(30).plusSeconds(1));
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<Integer> call = () -> {
                go.await();
                return mvc.perform(get("/api/me").cookie(sid)).andReturn().getResponse().getStatus();
            };
            var f1 = pool.submit(call);
            var f2 = pool.submit(call);
            go.countDown();
            assertThat(f1.get()).isEqualTo(401);
            assertThat(f2.get()).isEqualTo(401);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_session", Integer.class)).isZero();
    }

    @Test
    void idleNeverLogsOut()throws Exception {
        Cookie sid = loginAlice(false);
        clock.advance(Duration.ofSeconds(61));
        me(sid, 200);
        clock.advance(Duration.ofDays(1));
        me(sid, 200);
        clock.advance(Duration.ofDays(29));
        me(sid, 200);
    }

    @Test
    void cleanupJobDeletesOnlyExpiredRows(@Autowired SessionCleanupJob job) throws Exception {
        Cookie a = loginAlice(false);
        Cookie b = AuthFixtures.login(mvc, EMAIL, AuthFixtures.DEFAULT_PASSWORD, false);
        jdbc.update("UPDATE user_session SET expires_at = ? WHERE token_hash = ?",
                java.sql.Timestamp.from(clock.instant().minusSeconds(1)), com.chat.common.SecureTokens.sha256(a.getValue()));
        assertThat(job.purgeExpired()).isEqualTo(1);
        me(b, 200);
        me(a, 401);
    }

    @Test
    void cleanupRunsAtLeastDaily(@Value("${chat.cleanup-cron}") String cron) {
        CronExpression expr = CronExpression.parse(cron);
        ZonedDateTime t = clock.instant().atZone(ZoneId.of("UTC"));
        ZonedDateTime next = expr.next(t);
        assertThat(Duration.between(t, next)).isLessThanOrEqualTo(Duration.ofHours(24));
    }
}
