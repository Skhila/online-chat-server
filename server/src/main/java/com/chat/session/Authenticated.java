package com.chat.session;

/** Result of a successful session lookup. {@code refreshed} means the expiry was slid forward. */
public record Authenticated(AuthPrincipal principal, boolean persistent, boolean refreshed) {}
