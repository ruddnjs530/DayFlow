package com.dayflow.common.error;

import java.util.Objects;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ApiErrorController implements ErrorController {

    @RequestMapping("${server.error.path:/error}")
    public ResponseEntity<ApiError> handleError(HttpServletRequest request) {
        Object originalStatus = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        HttpStatus resolvedStatus = originalStatus instanceof Integer code ? HttpStatus.resolve(code) : null;
        HttpStatus status = Objects.requireNonNullElse(resolvedStatus, HttpStatus.INTERNAL_SERVER_ERROR);
        return ResponseEntity.status(status).body(ApiError.from(status));
    }
}
