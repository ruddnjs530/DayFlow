package com.dayflow.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegistrationPolicyTest {

    private static final ValidatorFactory validation = Validation.buildDefaultValidatorFactory();

    @AfterAll
    static void closeValidation() {
        validation.close();
    }

    @Test
    void productionAcceptsOnlyTheInvitedEmailAndItsOwnCode() throws Exception {
        var config = " A@example.test =" + hash("code-a") + ",b@example.test=" + hash("code-b");
        var policy = new RegistrationPolicy(production(), validation.getValidator(), config);

        policy.requireAllowed("a@example.test", "code-a");
        policy.requireAllowed("b@example.test", "code-b");
        assertForbidden(policy, "a@example.test", null);
        assertForbidden(policy, "a@example.test", "code-b");
        assertForbidden(policy, "other@example.test", "code-a");
    }

    @Test
    void productionFailsClosedAndLocalSetupNeedsNoInvitation() throws Exception {
        String invite = "a@example.test=" + hash("code-a");
        var validator = validation.getValidator();
        assertForbidden(new RegistrationPolicy(production(), validator, ""), "a@example.test", "code-a");
        assertForbidden(new RegistrationPolicy(production(), validator, invite + ",bad"), "a@example.test", "code-a");
        assertForbidden(new RegistrationPolicy(production(), validator, invite + "," + invite), "a@example.test", "code-a");
        assertForbidden(new RegistrationPolicy(production(), validator, invite + ",bad@@example.test=" + hash("code-b")),
                "a@example.test", "code-a");
        new RegistrationPolicy(new MockEnvironment(), validator, "").requireAllowed("other@example.test", null);
    }

    private static MockEnvironment production() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        return environment;
    }

    private static String hash(String input) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(input.getBytes(StandardCharsets.UTF_8)));
    }

    private static void assertForbidden(RegistrationPolicy policy, String email, String code) {
        assertThatThrownBy(() -> policy.requireAllowed(email, code))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
