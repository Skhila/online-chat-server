package com.chat.auth.dto;

import jakarta.validation.constraints.NotNull;

public record ResetPasswordRequest(@NotNull String token, @NotNull String newPassword) {
    @Override
    public String toString() {
        return "ResetPasswordRequest[token=***, newPassword=***]";
    }
}
