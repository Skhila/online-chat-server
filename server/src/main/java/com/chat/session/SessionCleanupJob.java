package com.chat.session;

import com.chat.auth.LoginThrottle;
import com.chat.auth.PasswordResetTokenRepository;
import java.time.Clock;
import java.util.concurrent.TimeUnit;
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
    private final LoginThrottle loginThrottle;
    private final PasswordResetTokenRepository resetTokens;

    public SessionCleanupJob(UserSessionRepository sessions, Clock clock, LoginThrottle loginThrottle,
            PasswordResetTokenRepository resetTokens) {
        this.resetTokens = resetTokens;
        this.sessions = sessions;
        this.clock = clock;
        this.loginThrottle = loginThrottle;
    }

    @Scheduled(cron = "${chat.cleanup-cron:0 0 3 * * *}")
    @Transactional
    public int purgeExpired() {
        int n = sessions.deleteByExpiresAtLessThanEqual(clock.instant());
        int t = resetTokens.deleteExpired(clock.instant());
        log.info("Purged {} expired sessions and {} expired reset tokens", n, t);
        return n;
    }

    @Scheduled(fixedDelay = 15, timeUnit = TimeUnit.MINUTES)
    public void evictStaleThrottles() {
        loginThrottle.evictStale();
    }
}
