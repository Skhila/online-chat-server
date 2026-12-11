package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.support.AuthFixtures;
import com.chat.support.Containers;
import com.chat.support.IntegrationTestBase;
import com.chat.support.MailpitClient;
import com.chat.support.TestBeans;
import com.chat.user.AccountDeletingEvent;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;

@RecordApplicationEvents
class AccountDeletionIT extends IntegrationTestBase {

    private static final String EMAIL = "alice@example.com";
    private static final String PW = AuthFixtures.DEFAULT_PASSWORD;

    @Autowired ApplicationEvents ev;

    @AfterEach
    void flagOff() {
        TestBeans.FailingDeletionListener.fail = false;
    }

    private ResultActions deleteMe(Cookie sid, String password, String confirmation) throws Exception {
        return mvc.perform(delete("/api/me").with(csrf()).cookie(sid).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"" + password + "\",\"confirmation\":\"" + confirmation + "\"}"));
    }

    private String statusOf(UUID id) {
        return jdbc.queryForObject("select status::text from app_user where id = ?", String.class, id);
    }

    private int sessions(UUID id) {
        return jdbc.queryForObject("select count(*) from user_session where user_id = ?", Integer.class, id);
    }

    @Test
    void requiresCorrectPasswordAndExactUsernameConfirmation() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie sid = AuthFixtures.login(mvc, EMAIL, PW, false);
        deleteMe(sid, "nope-nope-1", "Alice").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("WRONG_PASSWORD")).andExpect(jsonPath("$.field").value("password"));
        deleteMe(sid, PW, "alice").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("CONFIRMATION_MISMATCH"))
                .andExpect(jsonPath("$.field").value("confirmation"));
        assertThat(statusOf(id)).isEqualTo("ACTIVE");
    }

    @Test
    void deletionEndsAllAccessAndSessions() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie a = AuthFixtures.login(mvc, EMAIL, PW, false);
        Cookie b = AuthFixtures.login(mvc, EMAIL, PW, false);
        var res = deleteMe(a, PW, "Alice").andExpect(status().isNoContent()).andReturn().getResponse();
        String setCookie = res.getHeader("Set-Cookie");
        assertThat(setCookie).startsWith("sid=;").contains("Max-Age=0");
        assertThat(sessions(id)).isZero();
        mvc.perform(get("/api/me").cookie(b)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PW + "\",\"keepSignedIn\":false}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"));
    }

    @Test
    void tombstoneRetainsNoCredentials() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie sid = AuthFixtures.login(mvc, EMAIL, PW, false);
        // a reset token exists before deletion, so the zero count afterwards is meaningful (inserted directly: a
        // reset request would also queue an async mail that could land in a later test's mailbox)
        jdbc.update("insert into password_reset_token (id, user_id, token_hash, created_at, expires_at) "
                        + "values (?, ?, ?, now(), now() + interval '1 hour')",
                UUID.randomUUID(), id, com.chat.common.SecureTokens.sha256(com.chat.common.SecureTokens.generate()));
        assertThat(jdbc.queryForObject("select count(*) from password_reset_token where user_id = ?", Integer.class, id))
                .isEqualTo(1);
        deleteMe(sid, PW, "Alice").andExpect(status().isNoContent());
        var row = jdbc.queryForMap(
                "select status::text as st, email, password_hash, deleted_at from app_user where id = ?", id);
        assertThat(row.get("st")).isEqualTo("DELETED");
        assertThat(row.get("email")).isNull();
        assertThat(row.get("password_hash")).isNull();
        assertThat(((java.sql.Timestamp) row.get("deleted_at")).toInstant()).isEqualTo(clock.instant());
        assertThat(jdbc.queryForObject("select count(*) from password_reset_token", Integer.class)).isZero();
    }

    @Test
    void usernameAndEmailAreReleased() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie sid = AuthFixtures.login(mvc, EMAIL, PW, false);
        deleteMe(sid, PW, "Alice").andExpect(status().isNoContent());
        UUID second = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        assertThat(second).isNotEqualTo(id);
        assertThat(statusOf(id)).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("select username from app_user where id = ?", String.class, id))
                .isEqualTo("Alice");
    }

    @Test
    void resetTokenUnusableAfterDeletion() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie sid = AuthFixtures.login(mvc, EMAIL, PW, false);
        MailpitClient mailpit = new MailpitClient(Containers.mailpitApi());
        mailpit.clear();
        mvc.perform(post("/api/auth/password/reset-request").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\"}")).andExpect(status().isAccepted());
        await().atMost(Duration.ofSeconds(5)).until(() -> mailpit.count() == 1);
        String token = MailpitClient.extractToken(mailpit.latestTextTo(EMAIL));
        assertThat(jdbc.queryForObject("select count(*) from password_reset_token where token_hash = ?", Integer.class,
                com.chat.common.SecureTokens.sha256(token))).isEqualTo(1);
        deleteMe(sid, PW, "Alice").andExpect(status().isNoContent());
        // the deletion listener removed the token row itself (R1.12 AC2), not just made it fail the ACTIVE check
        assertThat(jdbc.queryForObject("select count(*) from password_reset_token where token_hash = ?", Integer.class,
                com.chat.common.SecureTokens.sha256(token))).isZero();
        reset(token).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_RESET_TOKEN"));
    }

    private ResultActions reset(String token) throws Exception {
        return mvc.perform(post("/api/auth/password/reset").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"new-password-1\"}"));
    }

    @Test
    void resetRejectsSurvivingTokenOfDeletedUser() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        MailpitClient mailpit = new MailpitClient(Containers.mailpitApi());
        mailpit.clear();
        mvc.perform(post("/api/auth/password/reset-request").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\"}")).andExpect(status().isAccepted());
        await().atMost(Duration.ofSeconds(5)).until(() -> mailpit.count() == 1);
        String token = MailpitClient.extractToken(mailpit.latestTextTo(EMAIL));
        // tombstone directly, bypassing the listener, so the token survives
        jdbc.update("update app_user set status = 'DELETED', email = null, password_hash = null, deleted_at = now() where id = ?", id);
        reset(token).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_RESET_TOKEN"));
        assertThat(statusOf(id)).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("select password_hash from app_user where id = ?", String.class, id)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from password_reset_token where used_at is null", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void sessionOfNonActiveUserIsRejectedByTheFilter() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie sid = AuthFixtures.login(mvc, EMAIL, PW, false);
        // keep hash and session row but flip status: only the filter's ACTIVE check can reject
        jdbc.update("update app_user set status = 'DELETED' where id = ?", id);
        assertThat(sessions(id)).isEqualTo(1);
        mvc.perform(get("/api/me/sessions").cookie(sid))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("UNAUTHENTICATED"));
        mvc.perform(post("/api/auth/password/change").with(csrf()).cookie(sid).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PW + "\",\"newPassword\":\"another-pass-2\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("UNAUTHENTICATED"));
        assertThat(jdbc.queryForObject("select password_hash from app_user where id = ?", String.class, id))
                .startsWith("$2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "PUT"})
    void meRejectsUsernameChange(String method) throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie sid = AuthFixtures.login(mvc, EMAIL, PW, false);
        var req = method.equals("PATCH") ? patch("/api/me") : put("/api/me");
        mvc.perform(req.with(csrf()).cookie(sid).contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"Bob\"}"))
                .andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.error").value("METHOD_NOT_ALLOWED"));
        assertThat(jdbc.queryForObject("select username from app_user where id = ?", String.class, id))
                .isEqualTo("Alice");
    }

    @Test
    void publishesAccountDeletingEvent() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie sid = AuthFixtures.login(mvc, EMAIL, PW, false);
        deleteMe(sid, PW, "Alice").andExpect(status().isNoContent());
        List<AccountDeletingEvent> events = ev.stream(AccountDeletingEvent.class).toList();
        assertThat(events).containsExactly(new AccountDeletingEvent(id));
    }

    @Test
    void failingListenerRollsBackEverything() throws Exception {
        UUID id = AuthFixtures.register(mvc, EMAIL, "Alice", PW);
        Cookie a = AuthFixtures.login(mvc, EMAIL, PW, false);
        Cookie b = AuthFixtures.login(mvc, EMAIL, PW, false);
        TestBeans.FailingDeletionListener.fail = true;
        deleteMe(a, PW, "Alice").andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("INTERNAL"));
        TestBeans.FailingDeletionListener.fail = false;
        assertThat(statusOf(id)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select email from app_user where id = ?", String.class, id)).isEqualTo(EMAIL);
        assertThat(jdbc.queryForObject("select password_hash from app_user where id = ?", String.class, id)).isNotNull();
        assertThat(sessions(id)).isEqualTo(2);
        mvc.perform(get("/api/me").cookie(a)).andExpect(status().isOk());
        mvc.perform(get("/api/me").cookie(b)).andExpect(status().isOk());
    }
}
