package com.dayflow.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class RegistrationPolicy {

    private final boolean restricted;
    private final Map<String, byte[]> invites;

    RegistrationPolicy(Environment environment, Validator validator, @Value("${DAYFLOW_SIGNUP_INVITES:}") String configuration) {
        this.restricted = environment.acceptsProfiles(Profiles.of("prod"));
        this.invites = restricted ? parseInvites(configuration, validator) : Map.of();
    }

    void requireAllowed(String email, String code) {
        if (!restricted) {
            return;
        }
        byte[] expected = invites.get(email);
        if (expected == null || code == null || !MessageDigest.isEqual(expected, digest(code))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static Map<String, byte[]> parseInvites(String configuration, Validator validator) {
        if (configuration.isBlank()) {
            return Map.of();
        }
        Map<String, byte[]> result = new HashMap<>();
        for (String entry : configuration.split(",", -1)) {
            int separator = entry.lastIndexOf('=');
            if (separator < 1) {
                return Map.of();
            }
            String email = AuthService.normalizeEmail(entry.substring(0, separator));
            String hash = entry.substring(separator + 1).strip();
            if (!validator.validate(new InvitedEmail(email)).isEmpty() || !hash.matches("[0-9a-fA-F]{64}")
                    || result.putIfAbsent(email, HexFormat.of().parseHex(hash)) != null) {
                return Map.of();
            }
        }
        return Map.copyOf(result);
    }

    private static byte[] digest(String code) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable.", ex);
        }
    }

    private record InvitedEmail(@NotBlank @Email @Size(max = 254) String value) {}
}
