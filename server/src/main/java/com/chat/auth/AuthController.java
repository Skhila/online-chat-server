package com.chat.auth;

import com.chat.auth.dto.ChangePasswordRequest;
import com.chat.auth.dto.LoginRequest;
import com.chat.auth.dto.LoginResponse;
import com.chat.auth.dto.RegisterRequest;
import com.chat.auth.dto.RegisterResponse;
import com.chat.auth.dto.ResetPasswordRequest;
import com.chat.auth.dto.ResetRequest;
import com.chat.session.CreatedSession;
import com.chat.session.AuthPrincipal;
import com.chat.session.SessionCookies;
import com.chat.session.SessionService;
import com.chat.user.AppUser;
import com.chat.user.UserView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final RegistrationService registration;
    private final LoginService loginService;
    private final SessionCookies cookies;
    private final SessionService sessions;
    private final PasswordService passwords;
    private final PasswordResetService resets;

    public AuthController(RegistrationService registration, LoginService loginService, SessionCookies cookies,
            SessionService sessions, PasswordService passwords, PasswordResetService resets) {
        this.resets = resets;
        this.passwords = passwords;
        this.sessions = sessions;
        this.registration = registration;
        this.loginService = loginService;
        this.cookies = cookies;
    }

    /** Issues the XSRF-TOKEN cookie (via CsrfCookieFilter); no body. */
    @GetMapping("/csrf")
    ResponseEntity<Void> csrf() {
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/register")
    ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest req) {
        AppUser u = registration.register(req);
        return ResponseEntity.status(HttpStatus.CREATED).body(new RegisterResponse(u.getId(), u.getUsername()));
    }

    /** Revokes only the current session when authenticated; always clears the cookie and returns 204. */
    @PostMapping("/logout")
    ResponseEntity<Void> logout(Authentication auth, HttpServletRequest http) {
        if (auth != null && auth.getPrincipal() instanceof AuthPrincipal p) {
            sessions.revoke(p.sessionId());
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookies.clear(http.isSecure()).toString())
                .build();
    }

    @PostMapping("/login")
    ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        LoginService.LoginResult r = loginService.login(req.email(), req.password(), req.keepSignedIn(),
                http.getHeader(HttpHeaders.USER_AGENT), http.getRemoteAddr());
        String cookie = cookies.issue(r.session().token(), r.session().persistent(), http.isSecure()).toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie)
                .body(new LoginResponse(UserView.of(r.user()), r.session().sessionId()));
    }

    /** Does not touch sessions (R1.8 AC3). */
    @PostMapping("/password/change")
    ResponseEntity<Void> changePassword(@AuthenticationPrincipal AuthPrincipal me,
            @Valid @RequestBody ChangePasswordRequest req) {
        passwords.change(me.userId(), req.currentPassword(), req.newPassword());
        return ResponseEntity.noContent().build();
    }

    /** Always 202 with an empty body, whatever the input or whether the account exists (no enumeration). */
    @PostMapping("/password/reset-request")
    ResponseEntity<Void> resetRequest(@RequestBody(required = false) ResetRequest req) {
        resets.requestReset(req == null ? null : req.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/password/reset")
    ResponseEntity<Void> reset(@Valid @RequestBody ResetPasswordRequest req, HttpServletRequest http) {
        CreatedSession s = resets.resetPassword(req.token(), req.newPassword(),
                http.getHeader(HttpHeaders.USER_AGENT), http.getRemoteAddr());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookies.issue(s.token(), s.persistent(), http.isSecure()).toString())
                .build();
    }
}
