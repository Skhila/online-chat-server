package com.chat.session;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/sessions")
public class SessionController {

    public record SessionView(UUID id, String browser, String os, String ip, Instant createdAt,
            Instant lastSeenAt, boolean current) {}

    private final SessionService sessions;
    private final SessionCookies cookies;

    public SessionController(SessionService sessions, SessionCookies cookies) {
        this.sessions = sessions;
        this.cookies = cookies;
    }

    @GetMapping
    List<SessionView> list(Authentication auth) {
        AuthPrincipal me = (AuthPrincipal) auth.getPrincipal();
        return sessions.listFor(me.userId()).stream().map(s -> {
            UserAgentSummary ua = UserAgentSummary.parse(s.getUserAgent());
            return new SessionView(s.getId(), ua.browser(), ua.os(),
                    s.getIp() == null ? null : s.getIp().getHostAddress(),
                    s.getCreatedAt(), s.getLastSeenAt(), s.getId().equals(me.sessionId()));
        }).toList();
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> revokeOne(@PathVariable UUID id, Authentication auth, HttpServletRequest http) {
        AuthPrincipal me = (AuthPrincipal) auth.getPrincipal();
        if (!sessions.revokeOwned(me.userId(), id)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Not found");
        }
        var b = ResponseEntity.noContent();
        if (id.equals(me.sessionId())) {
            b.header(HttpHeaders.SET_COOKIE, cookies.clear(http.isSecure()).toString());
        }
        return b.build();
    }

    @DeleteMapping
    ResponseEntity<Void> revokeOthers(@RequestParam(name = "except") String except, Authentication auth) {
        if (!"current".equals(except)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "except", "except must be 'current'");
        }
        AuthPrincipal me = (AuthPrincipal) auth.getPrincipal();
        sessions.revokeAllExcept(me.userId(), me.sessionId());
        return ResponseEntity.noContent().build();
    }
}
