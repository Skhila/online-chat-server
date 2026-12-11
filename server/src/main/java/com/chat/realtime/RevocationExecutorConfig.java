package com.chat.realtime;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Threads that notify and close revoked sockets, so the revoking HTTP request never waits on a socket. */
@Configuration
class RevocationExecutorConfig {

    static final String BEAN = "wsRevocationExecutor";

    @Bean(BEAN)
    ThreadPoolTaskExecutor wsRevocationExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setThreadNamePrefix("ws-revoke-");
        // Each task is bounded (WsSessionRegistry.LOCK_WAIT + close timeout), so threads free up quickly.
        ex.setCorePoolSize(16);
        ex.setMaxPoolSize(16);
        ex.setAllowCoreThreadTimeOut(true);
        ex.setQueueCapacity(10_000);
        ex.setWaitForTasksToCompleteOnShutdown(true);
        ex.setAwaitTerminationSeconds(5);
        return ex;
    }
}
