package com.chat.auth.dto;

import com.chat.user.Emails;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Email @Size(max = 254) String email,
        @NotNull @Pattern(regexp = "^[a-zA-Z0-9_.-]{3,32}$") String username,
        @NotNull String password) {

    public RegisterRequest {
        email = email == null ? null : email.strip();
    }

    public String normalizedEmail() {
        return Emails.normalize(email);
    }

    @Override
    public String toString() {
        return "RegisterRequest[email=" + email + ", username=" + username + ", password=***]";
    }
}
