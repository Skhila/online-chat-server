package com.chat.support;

import com.chat.auth.LoginThrottle;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.test.web.support.WebTestUtils;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.WebApplicationContext;

/**
 * Real-server variant of {@link IntegrationTestBase}, for WebSocket tests. The port is picked up front (rather than
 * {@code server.port=0}) because {@code chat.base-url} is the only allowed WebSocket Origin and must resolve when the
 * STOMP endpoint is registered, which is before {@code local.server.port} is known.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@Import(TestBeans.class)
public abstract class WebIntegrationTestBase {

    protected static final int PORT = freePort();
    protected static final String BASE_URL = "http://localhost:" + PORT;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        Containers.register(registry);
        registry.add("server.port", () -> PORT);
        registry.add("chat.base-url", () -> BASE_URL);
    }

    @Autowired protected MutableClock clock;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired private LoginThrottle loginThrottle;
    @Autowired private WebApplicationContext wac;
    @Autowired private CsrfTokenRepository csrfTokenRepository;

    @BeforeEach
    void resetState() {
        jdbc.execute("TRUNCATE app_user, user_session, password_reset_token CASCADE");
        clock.reset();
        loginThrottle.clearAll();
        // Same reset as IntegrationTestBase: never let a leaked test repository reach the shared CsrfFilter.
        WebTestUtils.setCsrfTokenRepository(
                new MockHttpServletRequest(wac.getServletContext()), csrfTokenRepository);
    }

    private static int freePort() {
        try (ServerSocket s = new ServerSocket(0)) {
            s.setReuseAddress(true);
            return s.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
