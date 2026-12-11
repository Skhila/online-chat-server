package com.chat.auth.dto;

import jakarta.validation.constraints.NotNull;

public record LoginRequest(@NotNull String email, @NotNull String password, boolean keepSignedIn) {
    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password=***, keepSignedIn=" + keepSignedIn + "]";
    }
}
