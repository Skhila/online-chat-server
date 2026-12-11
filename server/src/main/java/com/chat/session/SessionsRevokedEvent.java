package com.chat.session;

import java.util.List;
import java.util.UUID;

/** Published inside the revoking transaction; listeners must use AFTER_COMMIT. */
public record SessionsRevokedEvent(UUID userId, List<UUID> sessionIds) {}
