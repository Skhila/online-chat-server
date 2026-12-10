package com.chat.user;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import java.nio.charset.StandardCharsets;

public final class PasswordPolicy {
    private PasswordPolicy() {}

    public static void check(String field, String raw) {
        if (raw == null || raw.length() < 8) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, field, "Password must be at least 8 characters");
        }
        if (raw.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, field, "Password must be at most 72 bytes");
        }
    }
}
