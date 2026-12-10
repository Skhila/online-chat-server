package com.chat.common;

public record ApiError(String error, String message, String field) {
    public static ApiError of(ErrorCode code, String message, String field) {
        return new ApiError(code.name(), message, field);
    }
}
