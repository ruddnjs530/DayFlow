package com.dayflow.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
class AuthController {

    private final AuthService authService;
    private final AuthenticationManager authenticationManager;
    private final SessionAuthenticationStrategy loginSessionStrategy;
    private final SecurityContextRepository contexts;
    private final AuthRequestLimiter limiter;
    private final RegistrationPolicy registration;

    AuthController(AuthService authService, AuthenticationManager authenticationManager,
                   SessionAuthenticationStrategy loginSessionStrategy, SecurityContextRepository contexts,
                   AuthRequestLimiter limiter, RegistrationPolicy registration) {
        this.authService = authService;
        this.authenticationManager = authenticationManager;
        this.loginSessionStrategy = loginSessionStrategy;
        this.contexts = contexts;
        this.limiter = limiter;
        this.registration = registration;
    }

    @GetMapping("/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    AuthService.SignupResult signup(@Valid @RequestBody SignupRequest body) {
        if (!body.password().equals(body.passwordConfirmation())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        registration.requireAllowed(body.email(), body.inviteCode());
        return authService.signup(body.email(), body.password(), body.displayName());
    }

    @PostMapping("/login")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void login(@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        var attempt = limiter.beginLogin(body.email());
        Authentication authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(body.email(), body.password()));
        limiter.succeeded(attempt);
        loginSessionStrategy.onAuthentication(authentication, request, response);

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
    }

    record CsrfResponse(String headerName, String token) {

        @Override
        public String toString() {
            return "CsrfResponse";
        }
    }

    record SignupRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Size(max = 128) String passwordConfirmation,
            @Size(max = 128) String inviteCode,
            @NotBlank @Size(max = 100) String displayName) {

        SignupRequest {
            email = AuthService.normalizeEmail(email);
            displayName = displayName == null ? null : displayName.strip();
        }

        @Override
        public String toString() {
            return "SignupRequest";
        }
    }

    record LoginRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 128) String password) {

        LoginRequest {
            email = AuthService.normalizeEmail(email);
        }

        @Override
        public String toString() {
            return "LoginRequest";
        }
    }
}
