package com.chat.common;

import com.chat.auth.TooManyAttemptsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(TooManyAttemptsException.class)
    ResponseEntity<ApiError> handleThrottled(TooManyAttemptsException e) {
        long seconds = Math.max(1, e.retryAfter().toSeconds());
        return ResponseEntity.status(e.code().status())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                .body(ApiError.of(e.code(), e.getMessage(), e.field()));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiError> handleApi(ApiException e) {
        return respond(e.code(), e.getMessage(), e.field());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> handleInvalid(MethodArgumentNotValidException e) {
        var fe = e.getBindingResult().getFieldError();
        String field = fe != null ? fe.getField() : null;
        String msg = fe != null && fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "Invalid request";
        return respond(ErrorCode.VALIDATION_FAILED, msg, field);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> handleUnreadable(HttpMessageNotReadableException e) {
        return respond(ErrorCode.VALIDATION_FAILED, "Malformed request body", null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiError> handleMethod(HttpRequestMethodNotSupportedException e) {
        return respond(ErrorCode.METHOD_NOT_ALLOWED, "Method not allowed", null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiError> handleNotFound(NoResourceFoundException e) {
        return respond(ErrorCode.NOT_FOUND, "Not found", null);
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> handleTypeMismatch(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException e) {
        return respond(ErrorCode.NOT_FOUND, "Not found", null);
    }

    @ExceptionHandler(org.springframework.web.bind.MissingServletRequestParameterException.class)
    ResponseEntity<ApiError> handleMissingParam(
            org.springframework.web.bind.MissingServletRequestParameterException e) {
        return respond(ErrorCode.VALIDATION_FAILED, "Missing parameter: " + e.getParameterName(),
                e.getParameterName());
    }

    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiError> handleMediaType(org.springframework.web.HttpMediaTypeNotSupportedException e) {
        return respond(ErrorCode.VALIDATION_FAILED, "Unsupported content type", null);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> handleOther(Exception e) {
        log.error("Unhandled exception: {}: {}", e.getClass().getName(), e.getMessage());
        return respond(ErrorCode.INTERNAL, "Internal error", null);
    }

    private ResponseEntity<ApiError> respond(ErrorCode code, String message, String field) {
        return ResponseEntity.status(code.status()).body(ApiError.of(code, message, field));
    }
}
