package com.chat.user;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Self-profile of the signed-in user: {id, username, email, isSystemAdmin}. Never show this to other users. */
public record MeView(UUID id, String username, String email, @JsonProperty("isSystemAdmin") boolean isSystemAdmin) {
    public static MeView of(AppUser u) {
        return new MeView(u.getId(), u.getUsername(), u.getEmail(), u.isSystemAdmin());
    }
}
