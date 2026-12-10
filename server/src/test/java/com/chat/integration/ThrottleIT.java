package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.support.AuthFixtures;
import com.chat.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class ThrottleIT extends IntegrationTestBase {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = AuthFixtures.DEFAULT_PASSWORD;

    private ResultActions attempt(String email, String password, String ip) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("email", email, "password", password, "keepSignedIn", false))));
    }

    private void wrong(String email, String ip, int n) throws Exception {
        for (int i = 0; i < n; i++) {
            attempt(email, "wrong-password", ip).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void eleventhAttemptIs429EvenWithCorrectPassword() throws Exception {
        AuthFixtures.register(mvc, "alice@example.com", "alice", PW);
        wrong("alice@example.com", "10.0.0.1", 10);
        String retry = attempt("alice@example.com", PW, "10.0.0.1")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("TOO_MANY_ATTEMPTS"))
                .andReturn().getResponse().getHeader("Retry-After");
        assertThat(retry).isNotNull();
        assertThat(Integer.parseInt(retry)).isBetween(1, 900);
    }

    @Test
    void successResetsCounter() throws Exception {
        AuthFixtures.register(mvc, "alice@example.com", "alice", PW);
        wrong("alice@example.com", "10.0.0.1", 9);
        attempt("alice@example.com", PW, "10.0.0.1").andExpect(status().isOk());
        wrong("alice@example.com", "10.0.0.1", 9);
        attempt("alice@example.com", PW, "10.0.0.1").andExpect(status().isOk());
    }

    @Test
    void throttleIsPerEmailAndIp() throws Exception {
        AuthFixtures.register(mvc, "alice@example.com", "alice", PW);
        wrong("alice@example.com", "10.0.0.1", 10);
        attempt("alice@example.com", PW, "10.0.0.2").andExpect(status().isOk());
    }

    @Test
    void unknownEmailIsThrottledToo() throws Exception {
        wrong("nobody@example.com", "10.0.0.1", 10);
        attempt("nobody@example.com", PW, "10.0.0.1").andExpect(status().isTooManyRequests());
    }

    @Test
    void emailVariantsShareThrottleKey() throws Exception {
        AuthFixtures.register(mvc, "alice@example.com", "alice", PW);
        wrong(" ALICE@example.com ", "10.0.0.1", 10);
        attempt("alice@example.com", PW, "10.0.0.1").andExpect(status().isTooManyRequests());
    }
}
