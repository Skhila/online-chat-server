package com.chat.support;

import com.chat.user.AccountDeletingEvent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.testcontainers.containers.PostgreSQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class TestBeans {

    /** Test-only listener; throws while {@code fail} is set (default off). Runs after the real listeners. */
    public static class FailingDeletionListener {
        public static volatile boolean fail = false;

        @EventListener
        @Order(Ordered.LOWEST_PRECEDENCE)
        void on(AccountDeletingEvent e) {
            if (fail) {
                throw new IllegalStateException("test-induced deletion failure");
            }
        }
    }

    @Bean
    FailingDeletionListener failingDeletionListener() {
        return new FailingDeletionListener();
    }

    @Bean
    @Primary
    MutableClock mutableClock() {
        return new MutableClock();
    }

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgres() {
        return Containers.POSTGRES;
    }
}
