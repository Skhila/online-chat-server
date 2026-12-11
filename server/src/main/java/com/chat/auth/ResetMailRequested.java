package com.chat.auth;

/** Published inside the reset-request transaction; the URL embeds the token, so it must never be logged. */
public record ResetMailRequested(String to, String resetUrl) {
    @Override
    public String toString() {
        return "ResetMailRequested[to=***, resetUrl=***]";
    }
}
