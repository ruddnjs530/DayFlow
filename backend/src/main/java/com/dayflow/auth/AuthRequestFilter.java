package com.dayflow.auth;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

final class AuthRequestFilter extends OncePerRequestFilter {

    private static final PathPatternRequestMatcher LOGIN =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/login");
    private static final PathPatternRequestMatcher SIGNUP =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/signup");

    private final AuthRequestLimiter limiter;

    AuthRequestFilter(AuthRequestLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            if (LOGIN.matches(request)) {
                limiter.recordLoginRequest(request.getRemoteAddr());
            } else if (SIGNUP.matches(request)) {
                limiter.recordSignupRequest(request.getRemoteAddr());
            }
        } catch (AuthRequestLimiter.LimitExceeded limit) {
            limit.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
            response.sendError(limit.getStatusCode().value());
            return;
        }
        chain.doFilter(request, response);
    }
}
