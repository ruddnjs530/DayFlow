package com.dayflow.integration.google;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;

import com.dayflow.auth.DayFlowUserDetails;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static java.nio.charset.StandardCharsets.US_ASCII;

@RestController
@RequestMapping("/api/integrations/google")
class GoogleOAuthController {

    private static final String OAUTH = GoogleOAuthController.class.getName() + ".oauth";
    private final GoogleCalendarSync sync;
    private final GoogleCalendarClient google;

    GoogleOAuthController(GoogleCalendarSync sync, GoogleCalendarClient google) {
        this.sync = sync;
        this.google = google;
    }

    @GetMapping("/status")
    GoogleCalendarSync.Status status(@AuthenticationPrincipal DayFlowUserDetails user) {
        return sync.status(user.id());
    }

    @GetMapping("/authorize")
    ResponseEntity<Void> authorize(@AuthenticationPrincipal DayFlowUserDetails user, HttpSession session) {
        sync.requireConnectable(user.id());
        String state = random();
        String verifier = random();
        synchronized (this) {
            session.setAttribute(OAUTH, new Authorization(user.id(), state, verifier, Instant.now().plusSeconds(600)));
        }
        return redirect(google.authorize(state, challenge(verifier)));
    }

    @GetMapping("/callback")
    ResponseEntity<Void> callback(@AuthenticationPrincipal DayFlowUserDetails user, HttpSession session,
                                  @RequestParam String state, @RequestParam(required = false) String code,
                                  @RequestParam(required = false) String error) {
        var authorization = consume(user.id(), session, state);
        if (error != null) {
            return result("denied");
        }
        if (code == null || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            var status = sync.connect(user.id(), code, authorization.verifier());
            return result(status.lastSyncFailed() ? "sync-failed" : "connected");
        } catch (GoogleCalendarClient.Failure ex) {
            return result("error");
        }
    }

    @PostMapping("/sync")
    GoogleCalendarSync.Status sync(@AuthenticationPrincipal DayFlowUserDetails user) {
        return sync.sync(user.id());
    }

    @PatchMapping("/calendars/{id}/visibility")
    GoogleCalendarSync.Status visibility(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id,
                                         @Valid @RequestBody Visibility preference) {
        return sync.setVisible(user.id(), id, preference.visible());
    }

    @DeleteMapping
    GoogleCalendarSync.DisconnectResult disconnect(@AuthenticationPrincipal DayFlowUserDetails user, HttpSession session) {
        synchronized (this) {
            session.removeAttribute(OAUTH);
        }
        return sync.disconnect(user.id());
    }

    private synchronized Authorization consume(long userId, HttpSession session, String supplied) {
        if (!(session.getAttribute(OAUTH) instanceof Authorization authorization) || userId != authorization.userId()
                || !Instant.now().isBefore(authorization.expiresAt())
                || !MessageDigest.isEqual(authorization.state().getBytes(US_ASCII), supplied.getBytes(US_ASCII))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        session.removeAttribute(OAUTH);
        return authorization;
    }

    private static String random() {
        byte[] bytes = new byte[32];
        GoogleCredentials.RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable.", ex);
        }
    }

    private static ResponseEntity<Void> result(String result) {
        return redirect(URI.create("/?google=" + result));
    }

    private static ResponseEntity<Void> redirect(URI location) {
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(location)
                .header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer").build();
    }

    private record Authorization(long userId, String state, String verifier, Instant expiresAt) {
        @Override public String toString() { return "Google authorization"; }
    }

    private record Visibility(@NotNull Boolean visible) {}
}
