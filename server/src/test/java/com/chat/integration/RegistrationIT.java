package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.support.AuthFixtures;
import com.chat.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

@ExtendWith(OutputCaptureExtension.class)
class RegistrationIT extends IntegrationTestBase {

    private static final ObjectMapper JSON = new ObjectMapper();

    private ResultActions register(String email, String username, String password) throws Exception {
        Map<String, Object> m = new HashMap<>();
        m.put("email", email);
        m.put("username", username);
        m.put("password", password);
        return mvc.perform(post("/api/auth/register").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(m)));
    }

    @Test
    void registersAndNeverReturnsPassword() throws Exception {
        String body = register("alice@example.com", "Alice", "correct-horse")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("Alice"))
                .andReturn().getResponse().getContentAsString();
        java.util.UUID.fromString(JSON.readTree(body).get("id").asText());
        assertThat(body).doesNotContain("correct-horse").doesNotContain("$2");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "not-an-email", "a@"})
    void rejectsMissingOrMalformedEmail(String email) throws Exception {
        register(email, "alice", "correct-horse")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.field").value("email"));
    }

    @Test
    void emailIsUniqueIgnoringCase() throws Exception {
        register("a@example.com", "user1", "correct-horse").andExpect(status().isCreated());
        register("A@example.com", "user2", "correct-horse")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("EMAIL_TAKEN"))
                .andExpect(jsonPath("$.field").value("email"));
    }

    @Test
    void trimsAndLowercasesEmail() throws Exception {
        register(" Bob@Example.COM ", "bob", "correct-horse").andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("select email::text from app_user", String.class))
                .isEqualTo("bob@example.com");
    }

    @Test
    void usernameIsUniqueIgnoringCase() throws Exception {
        register("a@example.com", "alice", "correct-horse").andExpect(status().isCreated());
        register("b@example.com", "Alice", "correct-horse")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("USERNAME_TAKEN"))
                .andExpect(jsonPath("$.field").value("username"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "al ice", "al!ce", "\u0410\u043b\u0438\u0441\u0430", "\uD83D\uDE00abc"})
    void rejectsBadUsernames(String u) throws Exception {
        register("a@example.com", u, "correct-horse")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("username"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "a.b-c_9", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void acceptsValidUsernames(String u) throws Exception {
        register("a@example.com", u, "correct-horse").andExpect(status().isCreated());
    }

    @Test
    void preservesUsernameCapitalisation() throws Exception {
        register("a@example.com", "AlIcE", "correct-horse")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("AlIcE"));
        assertThat(jdbc.queryForObject("select username from app_user", String.class)).isEqualTo("AlIcE");
    }

    @Test
    void storesBcryptWithDistinctSalts() throws Exception {
        AuthFixtures.register(mvc, "a@example.com", "user1", "correct-horse");
        AuthFixtures.register(mvc, "b@example.com", "user2", "correct-horse");
        List<String> hashes = jdbc.queryForList("select password_hash from app_user", String.class);
        assertThat(hashes).hasSize(2).allSatisfy(h -> assertThat(h).startsWith("$2").doesNotContain("correct-horse"));
        assertThat(hashes.get(0)).isNotEqualTo(hashes.get(1));
    }

    @Test
    void rejectsPasswordOver72Utf8Bytes() throws Exception {
        register("a@example.com", "user1", "\u00e9".repeat(37))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("password"));
        register("b@example.com", "user2", "a".repeat(72)).andExpect(status().isCreated());
        register("c@example.com", "user3", "short7!")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("password"));
    }

    @Test
    void concurrentDuplicateUsernameYieldsOne201One409() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService ex = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> fs = new ArrayList<>();
            for (String email : List.of("r1@example.com", "r2@example.com")) {
                fs.add(ex.submit(() -> {
                    go.await();
                    return register(email, "race", "correct-horse").andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : fs) statuses.add(f.get());
            assertThat(statuses.stream().sorted().toList()).containsExactly(201, 409);
        } finally {
            ex.shutdownNow();
        }
    }

    @Test
    void registrationNeverLogsPassword(CapturedOutput out) throws Exception {
        String pw = "Sup3r-Secret-Pa55";
        register("a@example.com", "user1", pw).andExpect(status().isCreated());
        register("b@example.com", "user1", pw).andExpect(status().isConflict());
        assertThat(out.getAll()).doesNotContain(pw);
    }
}

