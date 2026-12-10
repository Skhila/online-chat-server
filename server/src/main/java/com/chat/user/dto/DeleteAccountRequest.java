package com.chat.user.dto;

import jakarta.validation.constraints.NotNull;

public record DeleteAccountRequest(@NotNull String password, @NotNull String confirmation) {
    @Override
    public String toString() {
        return "DeleteAccountRequest[password=***, confirmation=***]";
    }
}
