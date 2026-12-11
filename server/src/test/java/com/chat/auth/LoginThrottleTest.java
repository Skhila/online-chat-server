package com.chat.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.chat.common.ChatProperties;
import com.chat.support.MutableClock;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LoginThrottleTest {

    private MutableClock clock;
    private LoginThrottle throttle;

    @BeforeEach
    void setUp() {
        clock = new MutableClock();
        throttle = new LoginThrottle(clock, new ChatProperties(null, null, 10, Duration.ofMinutes(15), null, null, null));
    }

    private void fail(String key, int n) {
        for (int i = 0; i < n; i++) {
            throttle.recordFailure(key);
        }
    }

    @Test
    void ninthFailureDoesNotBlockTenthDoes() {
        String k = LoginThrottle.key("a@example.com", "1.1.1.1");
        fail(k, 9);
        assertThat(throttle.blockedFor(k)).isEmpty();
        fail(k, 1);
        assertThat(throttle.blockedFor(k)).isPresent();
        assertThat(throttle.blockedFor(k).get()).isLessThanOrEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void unblocksWhenOldestFailureLeavesWindow() {
        String k = LoginThrottle.key("a@example.com", "1.1.1.1");
        fail(k, 10);
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertThat(throttle.blockedFor(k)).isEmpty();
    }

    @Test
    void resetClearsKey() {
        String k = LoginThrottle.key("a@example.com", "1.1.1.1");
        fail(k, 10);
        throttle.reset(k);
        assertThat(throttle.blockedFor(k)).isEmpty();
    }

    @Test
    void keysAreIndependent() {
        String a = LoginThrottle.key("a@example.com", "1.1.1.1");
        String b = LoginThrottle.key("a@example.com", "2.2.2.2");
        fail(a, 10);
        assertThat(throttle.blockedFor(a)).isPresent();
        assertThat(throttle.blockedFor(b)).isEmpty();
    }

    @Test
    void retryAfterIsWholeSecondsAtLeastOne() {
        String k = LoginThrottle.key("a@example.com", "1.1.1.1");
        fail(k, 10);
        clock.advance(Duration.ofMinutes(15).minusMillis(1));
        assertThat(throttle.blockedFor(k)).contains(Duration.ofSeconds(1));
    }

    @Test
    void concurrentFailuresAreNotLost() throws Exception {
        String k = LoginThrottle.key("a@example.com", "1.1.1.1");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        var tasks = new java.util.ArrayList<java.util.concurrent.Callable<Void>>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                fail(k, 1);
                return null;
            });
        }
        for (var f : pool.invokeAll(tasks)) {
            f.get();
        }
        pool.shutdown();
        fail(k, 1);
        assertThat(throttle.blockedFor(k)).isEmpty(); // 9 failures
        fail(k, 1);
        assertThat(throttle.blockedFor(k)).isPresent();
    }

    @Test
    void evictStaleDropsExpiredKeys() {
        String k = LoginThrottle.key("a@example.com", "1.1.1.1");
        fail(k, 10);
        clock.advance(Duration.ofMinutes(16));
        throttle.evictStale();
        assertThat(throttle.blockedFor(k)).isEmpty();
    }
}
