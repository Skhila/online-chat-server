package com.chat.user;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import com.chat.session.AuthPrincipal;
import com.chat.session.SessionCookies;
import com.chat.user.dto.DeleteAccountRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MeController {

    private final UserRepository users;
    private final AccountDeletionService deletion;
    private final SessionCookies cookies;

    public MeController(UserRepository users, AccountDeletionService deletion, SessionCookies cookies) {
        this.users = users;
        this.deletion = deletion;
        this.cookies = cookies;
    }

    @GetMapping("/api/me")
    UserView me(@AuthenticationPrincipal AuthPrincipal me) {
        return users.findById(me.userId())
                .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .map(UserView::of)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "Authentication required"));
    }

    /** Deletes the caller's account (R1.11): 204 and the session cookie is cleared. */
    @DeleteMapping("/api/me")
    ResponseEntity<Void> deleteMe(@AuthenticationPrincipal AuthPrincipal me,
            @Valid @RequestBody DeleteAccountRequest req, HttpServletRequest http) {
        deletion.delete(me.userId(), req.password(), req.confirmation());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookies.clear(http.isSecure()).toString())
                .build();
    }
}
