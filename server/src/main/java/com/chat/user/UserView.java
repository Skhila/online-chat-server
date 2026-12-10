package com.chat.user;

import java.util.UUID;

/**
 * Public identity shown to other users (authors, members). Deleted accounts render as "deleted user" (R1.12 AC1).
 * Carries no email or admin flag.
 */
public record UserView(UUID id, String username, boolean deleted) {

    public static final String DELETED_NAME = "deleted user";

    public static UserView of(AppUser u) {
        if (u.getStatus() == UserStatus.DELETED) {
            return new UserView(u.getId(), DELETED_NAME, true);
        }
        return new UserView(u.getId(), u.getUsername(), false);
    }
}
