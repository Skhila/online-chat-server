package com.chat.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

public final class AuthFixtures {
    private static final ObjectMapper JSON = new ObjectMapper();
    public static final String DEFAULT_PASSWORD = "correct-horse";

    private AuthFixtures() {}

    public static UUID register(MockMvc mvc, String email, String username, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/register").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("email", email, "username", username, "password", password))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JSON.readTree(body).get("id").asText());
    }

    /** Signs in and returns the {@code sid} cookie. */
    public static Cookie login(MockMvc mvc, String email, String password, boolean keep) throws Exception {
        Cookie sid = mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("email", email, "password", password, "keepSignedIn", keep))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("sid");
        if (sid == null) {
            throw new AssertionError("login did not set the sid cookie");
        }
        return sid;
    }

    /** Registers with password {@code correct-horse} and signs in (not persistent). */
    public static Cookie registerAndLogin(MockMvc mvc, String email, String username) throws Exception {
        register(mvc, email, username, DEFAULT_PASSWORD);
        return login(mvc, email, DEFAULT_PASSWORD, false);
    }
}
