package com.dayflow.common.error;

import java.time.Instant;

import org.springframework.http.HttpStatus;

public record ApiError(String code, String message, Instant timestamp) {

    static ApiError from(HttpStatus status) {
        return new ApiError(status.name(), status.getReasonPhrase(), Instant.now());
    }
}
