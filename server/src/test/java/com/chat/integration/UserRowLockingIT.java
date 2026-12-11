package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.chat.auth.LoginService;
import com.chat.auth.PasswordResetService;
import com.chat.auth.PasswordService;
import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import com.chat.common.SecureTokens;
import com.chat.support.AuthFixtures;
import com.chat.support.IntegrationTestBase;
import com.chat.user.AccountDeletionService;
import com.chat.user.UserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Review fix (Important 2): concurrent writers of one user row are serialized. Each test holds a deletion or reset
 * open (written, not yet committed) on one thread, starts the competing operation on another, waits until that one is
 * blocked on the row lock (or finished), then commits and checks the outcome.
 */
class UserRowLockingIT extends IntegrationTestBase {

    private static final String EMAIL = "alice@example.com";
    private static final String PW = AuthFixtures.DEFAULT_PASSWORD;

    @Autowired PlatformTransactionManager txManager;
    @Autowired UserRepository users;
    @Autowired AccountDeletionService deletion;
    @Autowired PasswordService passwords;
    @Autowired PasswordResetService resets;
    @Autowired LoginService logins;

    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @AfterEach
    void stop() {
        pool.shutdownNow();
    }

    private int waitingLocks() {
        return jdbc.queryForObject("select count(*) from pg_locks where not granted", Integer.class);
    }

    private String status(UUID id) {
        return jdbc.queryForObject("select status::text from app_user where id = ?", String.class, id);
    }

    private int sessionCount() {
        return jdbc.queryForObject("select count(*) from user_session", Integer.class);
    }

    /**
     * Runs {@code first} in a transaction on its own thread and keeps it open; runs {@code second} on another thread
     * once {@code first} has written; commits {@code first} when {@code second} is blocked or done. Returns what
     * {@code second} threw (null if nothing).
     */
    private Throwable race(Consumer<Void> first, Callable<?> second) throws Exception {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> tx.executeWithoutResult(s -> {
            first.accept(null);
            users.flush();
            written.countDown();
            try {
                commit.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        try {
            assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Throwable> competitor = pool.submit(() -> {
                try {
                    second.call();
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            await().atMost(Duration.ofSeconds(10)).until(() -> competitor.isDone() || waitingLocks() > 0);
            commit.countDown();
            holder.get(10, TimeUnit.SECONDS);
            return competitor.get(10, TimeUnit.SECONDS);
        } finally {
            commit.countDown();
        }
    }

    @Test
    void passwordChangeRacingDeletionCannotResurrectTheAccount() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);

        Throwable t = race(v -> deletion.delete(id, PW, "Alice"),
                () -> { passwords.change(id, PW, "another-pass-2"); return null; });

        assertThat(t).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.WRONG_PASSWORD));
        var row = jdbc.queryForMap("select status::text as st, email, password_hash, deleted_at from app_user where id = ?", id);
        assertThat(row.get("st")).isEqualTo("DELETED");
        assertThat(row.get("email")).isNull();
        assertThat(row.get("password_hash")).isNull();
        assertThat(row.get("deleted_at")).isNotNull();
    }

    @Test
    void loginRacingDeletionCreatesNoSession() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);

        Throwable t = race(v -> deletion.delete(id, PW, "Alice"),
                () -> logins.login(EMAIL, PW, false, "ua", "127.0.0.1"));

        assertThat(t).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_CREDENTIALS));
        assertThat(status(id)).isEqualTo("DELETED");
        assertThat(sessionCount()).isZero();
    }

    @Test
    void loginRacingResetDoesNotSurviveTheReset() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        String token = SecureTokens.generate();
        jdbc.update("insert into password_reset_token (id, user_id, token_hash, created_at, expires_at) values (?, ?, ?, ?, ?)",
                UUID.randomUUID(), id, SecureTokens.sha256(token), Timestamp.from(clock.instant()),
                Timestamp.from(clock.instant().plus(Duration.ofHours(1))));

        Throwable t = race(v -> resets.resetPassword(token, "new-password-1", "ua", "127.0.0.1"),
                () -> logins.login(EMAIL, PW, false, "ua", "127.0.0.1"));

        // The login checked the old password before the reset committed; it must not leave a session behind.
        assertThat(t).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_CREDENTIALS));
        assertThat(sessionCount()).isEqualTo(1);
    }
}
