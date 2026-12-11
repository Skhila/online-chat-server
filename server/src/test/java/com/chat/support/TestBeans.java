package com.chat.support;

import com.chat.auth.ResetMailRequested;
import com.chat.user.AccountDeletingEvent;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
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

    /** Test-only async listener: records the thread each reset-mail event is handled on (same path as the mailer). */
    public static class AsyncThreadRecorder {
        public static final List<String> threads = new CopyOnWriteArrayList<>();

        @Async
        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        void on(ResetMailRequested e) {
            threads.add(Thread.currentThread().getName());
        }
    }

    @Bean
    AsyncThreadRecorder asyncThreadRecorder() {
        return new AsyncThreadRecorder();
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
