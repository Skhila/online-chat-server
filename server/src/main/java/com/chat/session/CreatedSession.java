package com.chat.session;

import java.util.UUID;

/** A freshly created session. {@code token} is the plaintext cookie value; it is never stored or logged. */
public record CreatedSession(UUID sessionId, String token, boolean persistent) {
    @Override
    public String toString() {
        return "CreatedSession[sessionId=" + sessionId + ", token=***, persistent=" + persistent + "]";
    }
}
