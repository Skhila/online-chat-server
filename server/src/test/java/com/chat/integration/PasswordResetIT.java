package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.common.SecureTokens;
import com.chat.session.SessionCleanupJob;
import com.chat.session.SessionsRevokedEvent;
import com.chat.support.AuthFixtures;
import com.chat.support.Containers;
import com.chat.support.IntegrationTestBase;
import com.chat.support.MailpitClient;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;

@RecordApplicationEvents
class PasswordResetIT extends IntegrationTestBase {

    @Autowired ApplicationEvents ev;

    private static final String EMAIL = "alice@example.com";
    private static final String NEW_PASSWORD = "new-password-1";

    private final MailpitClient mailpit = new MailpitClient(Containers.mailpitApi());

    @BeforeEach
    void clearMail() {
        mailpit.clear();
    }

    private ResultActions requestReset(String email) throws Exception {
        return mvc.perform(post("/api/auth/password/reset-request").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\"}"));
    }

    private ResultActions reset(String token, String password) throws Exception {
        return mvc.perform(post("/api/auth/password/reset").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + password + "\"}"));
    }

    private String requestAndFetchToken(int expectedCount) throws Exception {
        requestReset(EMAIL).andExpect(status().isAccepted());
        await().atMost(Duration.ofSeconds(5)).until(() -> mailpit.count() == expectedCount);
        return MailpitClient.extractToken(mailpit.latestTextTo(EMAIL));
    }

    private ResultActions loginAttempt(String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + password + "\",\"keepSignedIn\":false}"));
    }

    private int sessionCount() {
        return jdbc.queryForObject("select count(*) from user_session", Integer.class);
    }

    @Test
    void registeredEmailReceivesSingleUseLink() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        requestReset(EMAIL).andExpect(status().isAccepted());
        await().atMost(Duration.ofSeconds(5)).until(() -> mailpit.count() == 1);
        assertThat(mailpit.latestTextTo(EMAIL))
                .contains("http://localhost:8080/reset-password?token=")
                .contains("60 minutes");
    }

    @Test
    void unregisteredEmailSameResponseNoMail() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        String known = requestReset(EMAIL).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        await().atMost(Duration.ofSeconds(5)).until(() -> mailpit.count() == 1);
        mailpit.clear();
        String unknown = requestReset("nobody@example.com").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        assertThat(unknown).isEqualTo(known).isEmpty();
        requestReset("not-an-email").andExpect(status().isAccepted());
        mvc.perform(post("/api/auth/password/reset-request").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isAccepted());
        Thread.sleep(1000);
        assertThat(mailpit.count()).isZero();
    }

    @Test
    void resetUpdatesPasswordAndSignsIn() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        String token = requestAndFetchToken(1);
        Cookie sid = reset(token, NEW_PASSWORD).andExpect(status().isNoContent()).andReturn().getResponse().getCookie("sid");
        assertThat(sid).isNotNull();
        mvc.perform(get("/api/me").cookie(sid)).andExpect(status().isOk());
        loginAttempt(NEW_PASSWORD).andExpect(status().isOk());
        loginAttempt(AuthFixtures.DEFAULT_PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void tokenIsSingleUse() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        String token = requestAndFetchToken(1);
        reset(token, NEW_PASSWORD).andExpect(status().isNoContent());
        reset(token, "another-pass-2").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_RESET_TOKEN"));
    }

    @Test
    void tokenExpiresAfterTtl() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        String t1 = requestAndFetchToken(1);
        clock.advance(Duration.ofMinutes(59).plusSeconds(59));
        reset(t1, NEW_PASSWORD).andExpect(status().isNoContent());
        clock.reset();
        mailpit.clear();
        String t2 = requestAndFetchToken(1);
        clock.advance(Duration.ofMinutes(60));
        reset(t2, "another-pass-2").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_RESET_TOKEN"));
    }

    @Test
    void newRequestInvalidatesPreviousToken() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        String first = requestAndFetchToken(1);
        String second = requestAndFetchToken(2);
        assertThat(second).isNotEqualTo(first);
        reset(first, NEW_PASSWORD).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_RESET_TOKEN"));
        reset(second, NEW_PASSWORD).andExpect(status().isNoContent());
    }

    @Test
    void shortNewPasswordIsRejectedAndTokenStaysUsable() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        String token = requestAndFetchToken(1);
        reset(token, "short").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.field").value("newPassword"));
        reset(token, NEW_PASSWORD).andExpect(status().isNoContent());
    }

    @Test
    void resetRevokesAllOtherSessions() throws Exception {
        UUID userId = AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        Cookie a = AuthFixtures.login(mvc, EMAIL, AuthFixtures.DEFAULT_PASSWORD, false);
        Cookie b = AuthFixtures.login(mvc, EMAIL, AuthFixtures.DEFAULT_PASSWORD, true);
        Set<UUID> before = new HashSet<>(jdbc.queryForList("select id from user_session", UUID.class));
        assertThat(before).hasSize(2);
        String token = requestAndFetchToken(1);
        Cookie fresh = reset(token, NEW_PASSWORD).andExpect(status().isNoContent()).andReturn().getResponse().getCookie("sid");
        mvc.perform(get("/api/me").cookie(a)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").cookie(b)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").cookie(fresh)).andExpect(status().isOk());
        assertThat(sessionCount()).isEqualTo(1);
        Set<UUID> revoked = new HashSet<>();
        ev.stream(SessionsRevokedEvent.class).filter(e -> e.userId().equals(userId))
                .forEach(e -> revoked.addAll(e.sessionIds()));
        assertThat(revoked).isEqualTo(before);
    }

    @Test
    void tokenStoredOnlyAsHash() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        String token = requestAndFetchToken(1);
        Map<String, Object> row = jdbc.queryForMap("select * from password_reset_token");
        assertThat((byte[]) row.get("token_hash")).isEqualTo(SecureTokens.sha256(token));
        row.values().forEach(v -> assertThat(String.valueOf(v)).isNotEqualTo(token));
    }

    @Test
    void concurrentDoubleSubmitConsumesTokenOnce() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        String token = requestAndFetchToken(1);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<Integer> c = () -> {
                    go.await();
                    return reset(token, NEW_PASSWORD).andReturn().getResponse().getStatus();
                };
                futures.add(pool.submit(c));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statuses.add(f.get());
            }
            Collections.sort(statuses);
            assertThat(statuses).containsExactly(204, 400);
            assertThat(sessionCount()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cleanupPurgesExpiredTokens(@Autowired SessionCleanupJob job) throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        requestAndFetchToken(1);
        assertThat(jdbc.queryForObject("select count(*) from password_reset_token", Integer.class)).isEqualTo(1);
        clock.advance(Duration.ofMinutes(61));
        job.purgeExpired();
        assertThat(jdbc.queryForObject("select count(*) from password_reset_token", Integer.class)).isZero();
    }
}
