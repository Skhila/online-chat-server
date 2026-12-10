package com.chat.session;

import java.security.Principal;
import java.util.UUID;

/**
 * The authenticated caller. Implements {@link Principal} so that {@code Authentication.getName()}
 * (and the STOMP user name) is {@code userId.toString()}.
 */
public record AuthPrincipal(UUID userId, UUID sessionId) implements Principal {
    @Override
    public String getName() {
        return userId.toString();
    }
}
