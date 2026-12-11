package com.chat.config;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * {@code @Async} work (reset mail) runs on a small bounded pool, and {@code @Scheduled} jobs on their own scheduler,
 * never on the STOMP broker's scheduler. Without these, {@code @Async} falls back to a thread per call (several
 * TaskExecutor beans exist, none named {@code taskExecutor}), so unauthenticated reset requests could spawn threads.
 */
@Configuration
@EnableAsync
@EnableScheduling
public class AsyncSchedulingConfig implements AsyncConfigurer, SchedulingConfigurer {

    public static final String ASYNC_EXECUTOR = "taskExecutor";
    public static final String TASK_SCHEDULER = "taskScheduler";

    private static final Logger log = LoggerFactory.getLogger(AsyncSchedulingConfig.class);

    /** When pool and queue are full the task is dropped and logged: never blocks or fails the caller. */
    static final RejectedExecutionHandler LOG_AND_DROP = (task, pool) ->
            log.warn("Async executor saturated (queue {}); dropping a task", pool.getQueue().size());

    @Bean(ASYNC_EXECUTOR)
    ThreadPoolTaskExecutor taskExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setThreadNamePrefix("async-");
        ex.setCorePoolSize(2);
        ex.setMaxPoolSize(2);
        ex.setQueueCapacity(100);
        ex.setRejectedExecutionHandler(LOG_AND_DROP);
        ex.setWaitForTasksToCompleteOnShutdown(true);
        ex.setAwaitTerminationSeconds(5);
        return ex;
    }

    @Bean(TASK_SCHEDULER)
    ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler s = new ThreadPoolTaskScheduler();
        s.setThreadNamePrefix("scheduling-");
        s.setPoolSize(1);
        return s;
    }

    @Override
    public Executor getAsyncExecutor() {
        return taskExecutor();
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.setTaskScheduler(taskScheduler());
    }
}
