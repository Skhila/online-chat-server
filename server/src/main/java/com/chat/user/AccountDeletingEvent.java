package com.chat.user;

import java.util.UUID;

/**
 * Published synchronously inside the account-deletion transaction. Listeners are plain {@code @EventListener}s;
 * a listener that throws rolls the whole deletion back (R11.7 AC1). Later milestones attach the room, message,
 * DM and attachment effects of R1.11 AC2-AC6 here.
 */
public record AccountDeletingEvent(UUID userId) {}
