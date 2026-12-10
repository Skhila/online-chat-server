package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.common.SecureTokens;
import com.chat.support.AuthFixtures;
import com.chat.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@ExtendWith(OutputCaptureExtension.class)
class LoginIT extends IntegrationTestBase {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String UA = "JUnit-Agent";
    private static final String PW = "correct-horse";

    private MockHttpServletRequestBuilder loginRequest(String email, String password, boolean keep) throws Exception {
        return post("/api/auth/login").with(csrf())
                .header(HttpHeaders.USER_AGENT, UA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("email", email, "password", password, "keepSignedIn", keep)));
    }

    private ResultActions login(String email, String password, boolean keep) throws Exception {
        return mvc.perform(loginRequest(email, password, keep));
    }

    private UUID registerAlice() throws Exception {
        return AuthFixtures.register(mvc, "alice@example.com", "Alice", PW);
    }

    private static String sidHeader(MockHttpServletResponse res) {
        return res.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith("sid=")).findFirst()
                .orElseThrow(() -> new AssertionError("no sid Set-Cookie"));
    }

    private static String sidValue(MockHttpServletResponse res) {
        String h = sidHeader(res);
        return h.substring("sid=".length(), h.indexOf(';'));
    }

    @Test
    void loginReturns200CookieAndUser() throws Exception {
        registerAlice();
        MockHttpServletResponse res = login("alice@example.com", PW, false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("Alice"))
                .andExpect(jsonPath("$.sessionId").isNotEmpty())
                .andReturn().getResponse();
        String h = sidHeader(res);
        assertThat(h).matches("sid=[A-Za-z0-9_-]{43}; Path=/; .*HttpOnly; SameSite=Lax");
        assertThat(h).doesNotContain("Secure");
    }

    @Test
    void cookieIsSecureOverHttps() throws Exception {
        registerAlice();
        MockHttpServletResponse res = mvc.perform(loginRequest("alice@example.com", PW, false).secure(true))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(sidHeader(res)).contains("Secure");
    }

    @Test
    void accountUsableImmediatelyAfterRegistration() throws Exception {
        registerAlice();
        Cookie sid = AuthFixtures.login(mvc, "alice@example.com", PW, false);
        mvc.perform(get("/api/me").cookie(sid)).andExpect(status().isOk());
    }

    @Test
    void loginWorksWithAnyEmailCapitalisation() throws Exception {
        registerAlice();
        login("ALICE@Example.com", PW, false).andExpect(status().isOk());
    }

    @Test
    void wrongPasswordAndUnknownEmailAreIndistinguishable() throws Exception {
        registerAlice();
        String wrong = login("alice@example.com", "wrong-password", false)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();
        String unknown = login("nobody@example.com", "wrong-password", false)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();
        assertThat(unknown).isEqualTo(wrong);
    }

    @Test
    void unknownEmailTakesComparableTime() throws Exception {
        registerAlice();
        // warm up both paths (JIT, BCrypt, connection pool)
        login("alice@example.com", "wrong-password", false).andExpect(status().isUnauthorized());
        login("nobody@example.com", "wrong-password", false).andExpect(status().isUnauthorized());
        List<Long> wrong = new ArrayList<>();
        List<Long> unknown = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            long t0 = System.nanoTime();
            login("alice@example.com", "wrong-password", false).andExpect(status().isUnauthorized());
            wrong.add(System.nanoTime() - t0);
            t0 = System.nanoTime();
            login("nobody@example.com", "wrong-password", false).andExpect(status().isUnauthorized());
            unknown.add(System.nanoTime() - t0);
        }
        assertThat(median(unknown)).isGreaterThanOrEqualTo(median(wrong) / 2);
    }

    private static long median(List<Long> xs) {
        return xs.stream().sorted().toList().get(xs.size() / 2);
    }

    @Test
    void signInCreatesExactlyOneSessionRow() throws Exception {
        registerAlice();
        login("alice@example.com", PW, false).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from user_session", Integer.class)).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("select user_agent, host(ip) as ip from user_session");
        assertThat(row.get("user_agent")).isEqualTo(UA);
        assertThat(row.get("ip")).isEqualTo("127.0.0.1");
        OffsetDateTime created = jdbc.queryForObject("select created_at from user_session", OffsetDateTime.class);
        OffsetDateTime seen = jdbc.queryForObject("select last_seen_at from user_session", OffsetDateTime.class);
        OffsetDateTime expires = jdbc.queryForObject("select expires_at from user_session", OffsetDateTime.class);
        assertThat(created.toInstant()).isEqualTo(clock.instant());
        assertThat(seen.toInstant()).isEqualTo(clock.instant());
        assertThat(expires.toInstant()).isEqualTo(created.toInstant().plus(Duration.ofDays(30)));
    }

    @Test
    void cookieIsOpaqueRandomAndOnlyHashStored() throws Exception {
        UUID id = registerAlice();
        String v1 = sidValue(login("alice@example.com", PW, false).andExpect(status().isOk()).andReturn().getResponse());
        assertThat(Base64.getUrlDecoder().decode(v1)).hasSize(32);
        assertThat(v1).doesNotContain(id.toString()).doesNotContainIgnoringCase("alice");
        byte[] stored = jdbc.queryForObject("select token_hash from user_session", byte[].class);
        assertThat(stored).isEqualTo(SecureTokens.sha256(v1));
        String v2 = sidValue(login("alice@example.com", PW, false).andExpect(status().isOk()).andReturn().getResponse());
        assertThat(v2).isNotEqualTo(v1);
    }

    @Test
    void keepSignedInSetsMaxAgeToSessionTtl() throws Exception {
        registerAlice();
        MockHttpServletResponse res = login("alice@example.com", PW, true).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(sidHeader(res)).contains("Max-Age=2592000");
    }

    @Test
    void withoutKeepSignedInCookieIsSessionCookie() throws Exception {
        registerAlice();
        MockHttpServletResponse res = login("alice@example.com", PW, false).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(sidHeader(res)).doesNotContain("Max-Age").doesNotContain("Expires");
    }

    @Test
    void meReturnsCurrentUser() throws Exception {
        UUID id = registerAlice();
        Cookie sid = AuthFixtures.login(mvc, "alice@example.com", PW, false);
        mvc.perform(get("/api/me").cookie(sid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.username").value("Alice"))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.isSystemAdmin").value(false));
    }

    @Test
    void deletingRowRevokesImmediately() throws Exception {
        registerAlice();
        Cookie sid = AuthFixtures.login(mvc, "alice@example.com", PW, false);
        mvc.perform(get("/api/me").cookie(sid)).andExpect(status().isOk());
        jdbc.update("DELETE FROM user_session");
        mvc.perform(get("/api/me").cookie(sid))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHENTICATED"));
    }

    static Stream<String> malformedValues() {
        return Stream.of("", "garbage!!", "%00", "a".repeat(5000));
    }

    @ParameterizedTest
    @MethodSource("malformedValues")
    void malformedCookieIs401(String v) throws Exception {
        registerAlice();
        mvc.perform(get("/api/me").cookie(new Cookie("sid", v)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHENTICATED"));
    }

    @Test
    void overlongPasswordIsInvalidCredentialsNot500() throws Exception {
        registerAlice();
        login("alice@example.com", "a".repeat(100), false)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"));
        login("nobody@example.com", "a".repeat(100), false)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"));
    }

    @Test
    void failedLoginNeverLogsPassword(CapturedOutput out) throws Exception {
        registerAlice();
        String secret = "Sup3r-Secret-Pa55";
        login("alice@example.com", secret, false).andExpect(status().isUnauthorized());
        login("nobody@example.com", secret, true).andExpect(status().isUnauthorized());
        assertThat(out.getAll()).doesNotContain(secret);
    }
}
