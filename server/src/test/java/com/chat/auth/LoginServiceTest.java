package com.chat.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import com.chat.session.SessionService;
import com.chat.user.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class LoginServiceTest {

    @Test
    void unknownEmailStillRunsBcrypt() {
        UserRepository users = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        SessionService sessions = mock(SessionService.class);
        when(encoder.encode(anyString())).thenReturn("$2a$10$dummydummydummydummydu");
        when(users.findActiveByEmail("nobody@example.com")).thenReturn(Optional.empty());

        LoginThrottle throttle = new LoginThrottle(java.time.Clock.systemUTC(),
                new com.chat.common.ChatProperties(null, null, 10, java.time.Duration.ofMinutes(15), null, null, null));
        LoginService service = new LoginService(users, encoder, sessions, throttle,
                mock(org.springframework.transaction.PlatformTransactionManager.class));

        assertThatThrownBy(() -> service.login("Nobody@Example.com", "pw", false, "ua", "127.0.0.1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_CREDENTIALS);
                    assertThat(e.getMessage()).isEqualTo("Invalid email or password.");
                });
        verify(encoder).matches(eq("pw"), anyString());
        verifyNoInteractions(sessions);
    }
}
