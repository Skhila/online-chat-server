package com.chat.auth;

import com.chat.auth.dto.RegisterRequest;
import com.chat.auth.dto.RegisterResponse;
import com.chat.user.AppUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final RegistrationService registration;

    public AuthController(RegistrationService registration) {
        this.registration = registration;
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
}
