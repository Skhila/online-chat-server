package com.chat.user;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Public view of the signed-in user: {id, username, email, isSystemAdmin}. */
public record UserView(UUID id, String username, String email, @JsonProperty("isSystemAdmin") boolean isSystemAdmin) {
    public static UserView of(AppUser u) {
        return new UserView(u.getId(), u.getUsername(), u.getEmail(), u.isSystemAdmin());
    }
}
