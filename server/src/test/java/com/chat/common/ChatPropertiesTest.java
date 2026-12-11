package com.chat.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Review fix (Minor 7): APP_BASE_URL is normalized once, so the WebSocket Origin and reset links are exact. */
class ChatPropertiesTest {

    private static ChatProperties withBaseUrl(String baseUrl) {
        return new ChatProperties(Duration.ofDays(30), Duration.ofMinutes(60), 10, Duration.ofMinutes(15), baseUrl,
                "no-reply@chat.local", "0 0 3 * * *");
    }

    @ParameterizedTest
    @CsvSource({
            "http://localhost:8080, http://localhost:8080",
            "http://localhost:8080/, http://localhost:8080",
            "https://chat.example.com//, https://chat.example.com",
            "'  https://chat.example.com/  ', https://chat.example.com",
    })
    void stripsTrailingSlashesAndWhitespace(String raw, String expected) {
        assertThat(withBaseUrl(raw).baseUrl()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "localhost:8080", "ftp://chat.example.com", "http://", "chat.example.com",
            "http://chat.example.com/app", "http://chat.example.com?x=1", "http://chat.example.com#frag",
            "http://user@chat.example.com"})
    void rejectsAnythingButAnHttpOrigin(String raw) {
        assertThatThrownBy(() -> withBaseUrl(raw)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("chat.base-url");
    }
}
