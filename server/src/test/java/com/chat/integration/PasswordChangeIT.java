package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.support.AuthFixtures;
import com.chat.support.IntegrationTestBase;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class PasswordChangeIT extends IntegrationTestBase {

    private static final String EMAIL = "alice@example.com";
    private static final String OLD = AuthFixtures.DEFAULT_PASSWORD;

    private ResultActions change(Cookie sid, String current, String next) throws Exception {
        var req = post("/api/auth/password/change").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}");
        if (sid != null) {
            req.cookie(sid);
        }
        return mvc.perform(req);
    }

    private ResultActions loginAttempt(String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + password + "\",\"keepSignedIn\":false}"));
    }

    private String hash() {
        return jdbc.queryForObject("select password_hash from app_user", String.class);
    }

    @Test
    void changeWithCorrectCurrentPassword() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, EMAIL, "Alice");
        change(a, OLD, "brand-new-pass").andExpect(status().isNoContent());
        loginAttempt("brand-new-pass").andExpect(status().isOk());
        loginAttempt(OLD).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongCurrentPasswordIs400AndHashUnchanged() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, EMAIL, "Alice");
        String before = hash();
        change(a, "not-the-password", "brand-new-pass").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("WRONG_PASSWORD"))
                .andExpect(jsonPath("$.field").value("currentPassword"));
        assertThat(hash()).isEqualTo(before);
    }

    @Test
    void otherSessionsSurviveVoluntaryChange() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", OLD);
        Cookie a = AuthFixtures.login(mvc, EMAIL, OLD, false);
        Cookie b = AuthFixtures.login(mvc, EMAIL, OLD, false);
        change(a, OLD, "brand-new-pass").andExpect(status().isNoContent());
        mvc.perform(get("/api/me").cookie(b)).andExpect(status().isOk());
        mvc.perform(get("/api/me").cookie(a)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from user_session", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void newPasswordMustSatisfyPolicy() throws Exception {
        Cookie a = AuthFixtures.registerAndLogin(mvc, EMAIL, "Alice");
        change(a, OLD, "short").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.field").value("newPassword"));
    }

    @Test
    void unauthenticatedIs401() throws Exception {
        AuthFixtures.registerAndLogin(mvc, EMAIL, "Alice");
        change(null, OLD, "brand-new-pass").andExpect(status().isUnauthorized());
    }

    @Test
    void noForcedPeriodicChange() throws Exception {
        AuthFixtures.registerAndLogin(mvc, EMAIL, "Alice");
        clock.advance(Duration.ofDays(400));
        loginAttempt(OLD).andExpect(status().isOk());
    }
}
