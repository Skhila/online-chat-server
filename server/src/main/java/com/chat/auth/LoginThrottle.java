package com.chat.auth;

import com.chat.common.ChatProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** In-memory failed-login throttle per email+IP (single instance, ARCH 2). */
@Component
public class LoginThrottle {

    private final ConcurrentHashMap<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int maxFailures;
    private final Duration window;

    public LoginThrottle(Clock clock, ChatProperties props) {
        this.clock = clock;
        this.maxFailures = props.loginMaxFailures();
        this.window = props.loginWindow();
    }

    public static String key(String normalizedEmail, String ip) {
        return normalizedEmail + "\n" + ip;
    }

    public Optional<Duration> blockedFor(String key) {
        Instant now = clock.instant();
        Instant[] oldest = new Instant[1];
        failures.computeIfPresent(key, (k, q) -> {
            prune(q, now);
            if (q.isEmpty()) {
                return null;
            }
            if (q.size() >= maxFailures) {
                oldest[0] = q.peekFirst();
            }
            return q;
        });
        if (oldest[0] == null) {
            return Optional.empty();
        }
        Duration remaining = Duration.between(now, oldest[0].plus(window));
        long seconds = (remaining.toNanos() + 999_999_999L) / 1_000_000_000L;
        return Optional.of(Duration.ofSeconds(Math.max(1, seconds)));
    }

    public void recordFailure(String key) {
        Instant now = clock.instant();
        failures.compute(key, (k, q) -> {
            if (q == null) {
                q = new ArrayDeque<>();
            }
            prune(q, now);
            q.addLast(now);
            while (q.size() > maxFailures) {
                q.removeFirst();
            }
            return q;
        });
    }

    public void reset(String key) {
        failures.remove(key);
    }

    public void evictStale() {
        Instant now = clock.instant();
        for (String key : failures.keySet()) {
            failures.computeIfPresent(key, (k, q) -> {
                prune(q, now);
                return q.isEmpty() ? null : q;
            });
        }
    }

    public void clearAll() {
        failures.clear();
    }

    private void prune(Deque<Instant> q, Instant now) {
        Instant cutoff = now.minus(window);
        while (!q.isEmpty() && !q.peekFirst().isAfter(cutoff)) {
            q.removeFirst();
        }
    }
}
