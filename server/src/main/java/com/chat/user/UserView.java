package com.chat.user;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/**
 * Public view of a user: {id, username, email, isSystemAdmin, deleted}. Deleted accounts render as
 * "deleted user" with no email (R1.12 AC1); every API that shows an author or member must go through this.
 */
public record UserView(UUID id, String username, String email, @JsonProperty("isSystemAdmin") boolean isSystemAdmin,
        boolean deleted) {

    public static final String DELETED_NAME = "deleted user";

    public static UserView of(AppUser u) {
        if (u.getStatus() == UserStatus.DELETED) {
            return new UserView(u.getId(), DELETED_NAME, null, false, true);
        }
        return new UserView(u.getId(), u.getUsername(), u.getEmail(), u.isSystemAdmin(), false);
    }
}
