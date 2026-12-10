package com.chat.session;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class SessionCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(SessionCleanupJob.class);

    private final UserSessionRepository sessions;
    private final Clock clock;

    public SessionCleanupJob(UserSessionRepository sessions, Clock clock) {
        this.sessions = sessions;
        this.clock = clock;
    }

    @Scheduled(cron = "${chat.cleanup-cron:0 0 3 * * *}")
    @Transactional
    public int purgeExpired() {
        int n = sessions.deleteByExpiresAtLessThanEqual(clock.instant());
        log.info("Purged {} expired sessions", n);
        return n;
    }
}
