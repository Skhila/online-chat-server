package com.chat.auth;

import com.chat.common.ApiException;
import com.chat.common.ErrorCode;
import java.time.Duration;

public class TooManyAttemptsException extends ApiException {
    private final Duration retryAfter;

    public TooManyAttemptsException(Duration retryAfter) {
        super(ErrorCode.TOO_MANY_ATTEMPTS, "Too many failed attempts. Try again later.");
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
