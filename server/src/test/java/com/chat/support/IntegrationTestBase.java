package com.chat.support;

import com.chat.auth.LoginThrottle;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.test.web.support.WebTestUtils;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestBeans.class)
public abstract class IntegrationTestBase {

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        Containers.register(registry);
    }

    @Autowired protected MockMvc mvc;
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
        // csrf() test post-processor swaps the shared CsrfFilter repository and leaks into later tests; restore it.
        WebTestUtils.setCsrfTokenRepository(
                new MockHttpServletRequest(wac.getServletContext()), csrfTokenRepository);
    }
}
