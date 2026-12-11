package com.chat.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.chat.common.ChatProperties;
import com.chat.common.SecureTokens;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** Review fix (Minor 2): the sliding refresh is one bulk UPDATE; a row deleted meanwhile means unauthenticated. */
class SessionServiceTest {

    private final Instant created = Instant.parse("2026-12-01T00:00:00Z");
    private final Instant now = created.plus(Duration.ofMinutes(5));
    private final UserSessionRepository repo = mock(UserSessionRepository.class);
    private final SessionService service = new SessionService(repo,
            new ChatProperties(Duration.ofDays(30), Duration.ofMinutes(60), 10, Duration.ofMinutes(15),
                    "http://localhost:8080", "x@y.z", "0 0 3 * * *"),
            Clock.fixed(now, ZoneOffset.UTC), mock(ApplicationEventPublisher.class));

    private String sessionInRepo() {
        String token = SecureTokens.generate();
        UserSession s = new UserSession(UUID.randomUUID(), UUID.randomUUID(), SecureTokens.sha256(token), "ua", null,
                true, created, created.plus(Duration.ofDays(30)));
        when(repo.findByTokenHashOfActiveUser(any())).thenReturn(Optional.of(s));
        return token;
    }

    @Test
    void slideIsABulkUpdateAndRefreshes() {
        String token = sessionInRepo();
        when(repo.touch(any(), eq(now), eq(now.plus(Duration.ofDays(30))))).thenReturn(1);

        Optional<Authenticated> a = service.authenticate(token);

        assertThat(a).isPresent();
        assertThat(a.get().refreshed()).isTrue();
        verify(repo).touch(any(), eq(now), eq(now.plus(Duration.ofDays(30))));
    }

    @Test
    void sessionDeletedBeforeTheSlideIsUnauthenticated() {
        String token = sessionInRepo();
        when(repo.touch(any(), any(), any())).thenReturn(0);

        assertThat(service.authenticate(token)).isEmpty();
    }
}
