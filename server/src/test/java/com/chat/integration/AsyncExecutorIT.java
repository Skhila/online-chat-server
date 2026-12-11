package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chat.support.AuthFixtures;
import com.chat.support.Containers;
import com.chat.support.IntegrationTestBase;
import com.chat.support.MailpitClient;
import com.chat.support.TestBeans;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.test.util.ReflectionTestUtils;

/** Review fix (Important 1): @Async work runs on a bounded pool and @Scheduled on a dedicated scheduler. */
class AsyncExecutorIT extends IntegrationTestBase {

    private static final String EMAIL = "alice@example.com";

    @Autowired ApplicationContext ctx;

    private final MailpitClient mailpit = new MailpitClient(Containers.mailpitApi());

    @BeforeEach
    void clear() {
        mailpit.clear();
        TestBeans.AsyncThreadRecorder.threads.clear();
    }

    private ThreadPoolTaskExecutor asyncExecutor() {
        return ctx.getBean("taskExecutor", ThreadPoolTaskExecutor.class);
    }

    private void requestReset() throws Exception {
        mvc.perform(post("/api/auth/password/reset-request").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\"}")).andExpect(status().isAccepted());
    }

    @Test
    void asyncExecutorIsBounded() {
        ThreadPoolExecutor pool = asyncExecutor().getThreadPoolExecutor();
        assertThat(pool.getMaximumPoolSize()).isLessThanOrEqualTo(4);
        assertThat(pool.getQueue().remainingCapacity() + pool.getQueue().size()).isLessThanOrEqualTo(1000);
    }

    @Test
    void resetMailIsSentFromTheBoundedPool() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        requestReset();
        await().atMost(Duration.ofSeconds(5)).until(() -> mailpit.count() == 1);
        await().atMost(Duration.ofSeconds(5)).until(() -> !TestBeans.AsyncThreadRecorder.threads.isEmpty());
        assertThat(TestBeans.AsyncThreadRecorder.threads).allMatch(n -> n.startsWith(asyncExecutor().getThreadNamePrefix()));
    }

    @Test
    void saturatedPoolDropsTheMailWithoutFailingTheRequest() throws Exception {
        AuthFixtures.register(mvc, EMAIL, "Alice", AuthFixtures.DEFAULT_PASSWORD);
        ThreadPoolTaskExecutor ex = asyncExecutor();
        ThreadPoolExecutor pool = ex.getThreadPoolExecutor();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(pool.getMaximumPoolSize());
        try {
            for (int i = 0; i < pool.getMaximumPoolSize(); i++) {
                ex.execute(() -> {
                    started.countDown();
                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            while (pool.getQueue().remainingCapacity() > 0) {
                ex.execute(() -> {});
            }

            requestReset();

            assertThat(jdbc.queryForObject("select count(*) from password_reset_token", Integer.class)).isEqualTo(1);
        } finally {
            release.countDown();
        }
        await().atMost(Duration.ofSeconds(5)).until(() -> pool.getQueue().isEmpty() && pool.getActiveCount() == 0);
        // The rejected mail was dropped, not run later.
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(2)).until(() -> mailpit.count() == 0);
        assertThat(TestBeans.AsyncThreadRecorder.threads).isEmpty();
    }

    @Test
    void scheduledJobsUseTheDedicatedScheduler(@Autowired ScheduledAnnotationBeanPostProcessor processor) {
        ScheduledTaskRegistrar registrar = (ScheduledTaskRegistrar) ReflectionTestUtils.getField(processor, "registrar");
        assertThat(registrar).isNotNull();
        assertThat(registrar.getScheduler()).isSameAs(ctx.getBean("taskScheduler"));
        assertThat(registrar.getScheduler()).isNotSameAs(ctx.getBean("messageBrokerTaskScheduler"));
    }
}
