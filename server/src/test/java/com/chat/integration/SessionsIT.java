package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.common.SecureTokens;
import com.chat.session.SessionsRevokedEvent;
import com.chat.support.AuthFixtures;
import com.chat.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

@RecordApplicationEvents
class SessionsIT extends IntegrationTestBase {

    private static final String ALICE = "alice@example.com";
    private static final String CHROME_WIN =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36";
    private static final String FIREFOX_LINUX = "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0";

    @Autowired ApplicationEvents events;

    private Cookie loginWithUa(String email, String ua) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).header("User-Agent", ua)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + AuthFixtures.DEFAULT_PASSWORD
                                + "\",\"keepSignedIn\":false}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("sid");
    }

    private UUID idOf(Cookie c) {
        return jdbc.queryForObject("SELECT id FROM user_session WHERE token_hash = ?", UUID.class,
                SecureTokens.sha256(c.getValue()));
    }

    private void expectStatus(Cookie c, int expected) throws Exception {
        mvc.perform(get("/api/me").cookie(c)).andExpect(status().is(expected));
    }

    @Test
    void listsOwnSessionsWithDetailsAndMarksCurrent() throws Exception {
        AuthFixtures.register(mvc, ALICE, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        Cookie first = loginWithUa(ALICE, CHROME_WIN);
        Cookie second = loginWithUa(ALICE, FIREFOX_LINUX);

        String body = mvc.perform(get("/api/me/sessions").cookie(second))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andReturn().getResponse().getContentAsString();
        JsonNode arr = new ObjectMapper().readTree(body);
        int current = 0;
        for (JsonNode n : arr) {
            assertThat(n.get("ip").asText()).isEqualTo("127.0.0.1");
            assertThat(n.get("createdAt").asText()).isNotBlank();
            assertThat(n.get("lastSeenAt").asText()).isNotBlank();
            if (n.get("id").asText().equals(idOf(first).toString())) {
                assertThat(n.get("browser").asText()).isEqualTo("Chrome");
                assertThat(n.get("os").asText()).isEqualTo("Windows");
                assertThat(n.get("current").asBoolean()).isFalse();
            } else {
                assertThat(n.get("id").asText()).isEqualTo(idOf(second).toString());
                assertThat(n.get("browser").asText()).isEqualTo("Firefox");
                assertThat(n.get("os").asText()).isEqualTo("Linux");
                assertThat(n.get("current").asBoolean()).isTrue();
            }
            if (n.get("current").asBoolean()) current++;
        }
        assertThat(current).isEqualTo(1);
    }

    @Test
    void listContainsOnlyRequestersSessions() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, ALICE, "Alice");
        AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        Cookie b = AuthFixtures.registerAndLogin(mvc, "bob@example.com", "Bob");
        mvc.perform(get("/api/me/sessions").cookie(b))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(idOf(b).toString()));
        expectStatus(a, 200);
    }

    @Test
    void revokingSelectedSessionLogsItOut() throws Exception {
        AuthFixtures.register(mvc, ALICE, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        Cookie a = AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        Cookie b = AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        Cookie c = AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        UUID aId = idOf(a);
        events.clear();

        mvc.perform(delete("/api/me/sessions/" + aId).with(csrf()).cookie(b)).andExpect(status().isNoContent());
        expectStatus(a, 401);
        expectStatus(b, 200);
        expectStatus(c, 200);
        List<SessionsRevokedEvent> evs = events.stream(SessionsRevokedEvent.class).toList();
        assertThat(evs).hasSize(1);
        assertThat(evs.get(0).sessionIds()).containsExactly(aId);
    }

    @Test
    void revokingOwnCurrentSessionClearsCookie() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, ALICE, "Alice");
        var res = mvc.perform(delete("/api/me/sessions/" + idOf(a)).with(csrf()).cookie(a))
                .andExpect(status().isNoContent()).andReturn().getResponse();
        Cookie cleared = res.getCookie("sid");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getValue()).isEmpty();
        assertThat(cleared.getMaxAge()).isZero();
        expectStatus(a, 401);
    }

    @Test
    void cannotRevokeAnotherUsersSession() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, ALICE, "Alice");
        Cookie b = AuthFixtures.registerAndLogin(mvc, "bob@example.com", "Bob");
        mvc.perform(delete("/api/me/sessions/" + idOf(a)).with(csrf()).cookie(b))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
        expectStatus(a, 200);
    }

    @Test
    void nonUuidIdIs404Envelope() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, ALICE, "Alice");
        mvc.perform(delete("/api/me/sessions/not-a-uuid").with(csrf()).cookie(a))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void unknownSessionIdIs404() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, ALICE, "Alice");
        mvc.perform(delete("/api/me/sessions/" + UUID.randomUUID()).with(csrf()).cookie(a))
                .andExpect(status().isNotFound());
    }

    @Test
    void signOutAllOthersKeepsOnlyCurrent() throws Exception {
        AuthFixtures.register(mvc, ALICE, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        Cookie a = AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        Cookie b = AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        Cookie c = AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        Set<UUID> expected = Set.of(idOf(a), idOf(b));
        events.clear();

        mvc.perform(delete("/api/me/sessions").param("except", "current").with(csrf()).cookie(c))
                .andExpect(status().isNoContent());
        expectStatus(a, 401);
        expectStatus(b, 401);
        expectStatus(c, 200);
        List<SessionsRevokedEvent> evs = events.stream(SessionsRevokedEvent.class).toList();
        assertThat(evs).hasSize(1);
        assertThat(evs.get(0).sessionIds()).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void signOutAllOthersWithNothingToRevokePublishesNoEvent() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, ALICE, "Alice");
        events.clear();
        mvc.perform(delete("/api/me/sessions").param("except", "current").with(csrf()).cookie(a))
                .andExpect(status().isNoContent());
        assertThat(events.stream(SessionsRevokedEvent.class).count()).isZero();
    }

    @Test
    void bulkRevokeWithoutExceptIs400() throws Exception {
        AuthFixtures.register(mvc, ALICE, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        Cookie a = AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        Cookie b = AuthFixtures.login(mvc, ALICE, AuthFixtures.DEFAULT_PASSWORD, false);
        mvc.perform(delete("/api/me/sessions").with(csrf()).cookie(b))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.field").value("except"));
        mvc.perform(delete("/api/me/sessions").param("except", "all").with(csrf()).cookie(b))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("except"));
        expectStatus(a, 200);
        expectStatus(b, 200);
    }

    @Test
    void unsupportedMediaTypeIs400Envelope() throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }
}
