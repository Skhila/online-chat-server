package com.chat.user;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import com.chat.session.AuthPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MeController {

    private final UserRepository users;

    public MeController(UserRepository users) {
        this.users = users;
    }

    @GetMapping("/api/me")
    UserView me(@AuthenticationPrincipal AuthPrincipal me) {
        return users.findById(me.userId())
                .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .map(UserView::of)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "Authentication required"));
    }
}
