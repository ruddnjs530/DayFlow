package com.dayflow.auth;

import java.io.IOException;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:dayflow_auth;MODE=MySQL",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "logging.level.org.springframework.web.servlet.mvc.method.annotation=DEBUG"
})
@ExtendWith(OutputCaptureExtension.class)
class AuthHttpTest {

    private static final String PASSWORD = "테스트-password";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void signupCreatesAccountAndDefaultPreferencesWithoutExposingPassword(CapturedOutput output) throws Exception {
        Browser browser = new Browser();
        String email = email();
        var response = signup(browser, " " + email.toUpperCase(Locale.ROOT) + " ");

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = body(response);
        assertThat(body.size()).isEqualTo(3);
        assertThat(body.path("id").asLong()).isPositive();
        assertThat(body.path("email").asText()).isEqualTo(email);
        assertThat(body.path("displayName").asText()).isEqualTo("Kim");

        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(hash).isNotEqualTo(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, hash)).isTrue();
        String secondEmail = email();
        assertThat(signup(new Browser(), secondEmail).statusCode()).isEqualTo(201);
        String secondHash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, secondEmail);
        assertThat(secondHash).isNotEqualTo(hash);
        assertThat(passwordEncoder.matches(PASSWORD, secondHash)).isTrue();
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(401);

        assertThat(login(browser, email, PASSWORD).statusCode()).isEqualTo(204);
        JsonNode profile = body(browser.get("/api/me"));
        assertThat(profile.size()).isEqualTo(4);
        assertThat(profile.path("id").asLong()).isEqualTo(body.path("id").asLong());
        assertThat(profile.at("/preferences/timezone").asText()).isEqualTo("Asia/Seoul");
        assertThat(profile.at("/preferences/journalReminderTime").isNull()).isTrue();

        String csrf = browser.csrf();
        assertThat(output.getAll()).contains("Writing [CsrfResponse]").doesNotContain(PASSWORD, hash, secondHash, csrf);
    }

    @Test
    void duplicateEmailReturnsConflictAfterNormalization() throws Exception {
        Browser browser = new Browser();
        String email = email();
        assertThat(signup(browser, email).statusCode()).isEqualTo(201);

        var duplicate = signup(browser, email.toUpperCase(Locale.ROOT));
        assertError(duplicate, 409, "CONFLICT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email))
                .isEqualTo(1);
    }

    @Test
    void wrongPasswordAndUnknownEmailProduceSameUnauthorizedError() throws Exception {
        Browser browser = new Browser();
        String email = email();
        assertThat(signup(browser, email).statusCode()).isEqualTo(201);

        var wrongPassword = login(browser, email, "wrong-password");
        var missingAccount = login(browser, email(), PASSWORD);
        assertError(wrongPassword, 401, "UNAUTHORIZED");
        assertError(missingAccount, 401, "UNAUTHORIZED");
        assertThat(body(wrongPassword).path("message")).isEqualTo(body(missingAccount).path("message"));
        assertError(browser.get("/api/me"), 401, "UNAUTHORIZED");
    }

    @Test
    void anonymousRequestsCannotReadOrUpdatePreferences() throws Exception {
        Browser browser = new Browser();
        assertError(browser.get("/api/me"), 401, "UNAUTHORIZED");
        assertError(browser.send("PATCH", "/api/me/preferences", "{}", browser.csrf()), 401, "UNAUTHORIZED");
    }

    @Test
    void loginRotatesSessionAndCsrfAndLogoutInvalidatesSession() throws Exception {
        Browser browser = new Browser();
        String email = email();
        assertThat(signup(browser, email).statusCode()).isEqualTo(201);
        String beforeLoginCsrf = browser.csrf();
        String beforeLoginSession = browser.sessionId();

        var login = browser.send("POST", "/api/auth/login", credentials(email, PASSWORD), beforeLoginCsrf);
        assertThat(login.statusCode()).isEqualTo(204);
        String authenticatedSession = browser.sessionId();
        assertThat(authenticatedSession).isNotEqualTo(beforeLoginSession);
        assertError(new Browser(beforeLoginSession).get("/api/me"), 401, "UNAUTHORIZED");
        assertError(browser.send("POST", "/api/auth/logout", null, beforeLoginCsrf), 403, "FORBIDDEN");
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(200);

        var logout = browser.send("POST", "/api/auth/logout", null, browser.csrf());
        assertThat(logout.statusCode()).isEqualTo(204);
        assertError(new Browser(authenticatedSession).get("/api/me"), 401, "UNAUTHORIZED");
        assertThat(login(browser, email, PASSWORD).statusCode()).isEqualTo(204);
    }

    @Test
    void signupAndLoginRequireCsrf() throws Exception {
        Browser browser = new Browser();
        String credentials = credentials(email(), PASSWORD);
        assertError(browser.send("POST", "/api/auth/signup", credentials, null), 403, "FORBIDDEN");
        assertError(browser.send("POST", "/api/auth/login", credentials, null), 403, "FORBIDDEN");
    }

    @Test
    void preferencesPatchUsesSessionOwnerAndHandlesOmittedAndNullFields() throws Exception {
        Browser first = signedInBrowser();
        Browser second = signedInBrowser();
        long firstId = body(first.get("/api/me")).path("id").asLong();
        long secondId = body(second.get("/api/me")).path("id").asLong();

        var updated = first.send("PATCH", "/api/me/preferences", """
                {"userId":%d,"timezone":"Europe/Paris","journalReminderTime":"22:30"}
                """.formatted(secondId), first.csrf());
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(body(updated).path("timezone").asText()).isEqualTo("Europe/Paris");
        assertThat(body(updated).path("journalReminderTime").asText()).isEqualTo("22:30");
        assertThat(jdbc.queryForObject("""
                SELECT CAST(journal_reminder_time AS VARCHAR) FROM user_preferences WHERE user_id = ?
                """, String.class, firstId)).isEqualTo("22:30:00");
        assertThat(body(second.get("/api/me")).at("/preferences/timezone").asText()).isEqualTo("Asia/Seoul");
        assertThat(body(second.get("/api/me")).at("/preferences/journalReminderTime").isNull()).isTrue();

        var changedZone = first.send("PATCH", "/api/me/preferences", """
                {"timezone":"Asia/Tokyo"}
                """, first.csrf());
        assertThat(body(changedZone).path("journalReminderTime").asText()).isEqualTo("22:30");
        var clearedReminder = first.send("PATCH", "/api/me/preferences", """
                {"journalReminderTime":null}
                """, first.csrf());
        assertThat(body(clearedReminder).path("timezone").asText()).isEqualTo("Asia/Tokyo");
        assertThat(body(first.get("/api/me")).at("/preferences/journalReminderTime").isNull()).isTrue();
    }

    @Test
    void invalidInputUsesCommonErrorFormat() throws Exception {
        Browser browser = signedInBrowser();
        assertError(browser.send("POST", "/api/auth/signup", """
                {"email":"not-an-email","password":"short","passwordConfirmation":"short","displayName":" "}
                """, browser.csrf()), 400, "BAD_REQUEST");
        for (String patch : new String[]{"{", "{\"timezone\":null}", "{\"timezone\":\"Mars/Base\"}",
                "{\"journalReminderTime\":\"24:00\"}"}) {
            assertError(browser.send("PATCH", "/api/me/preferences", patch, browser.csrf()), 400, "BAD_REQUEST");
        }
        assertThat(body(browser.get("/api/me")).at("/preferences/timezone").asText()).isEqualTo("Asia/Seoul");
    }

    @Test
    void signupConfirmsPasswordAndEnforcesLengthBoundariesBeforeWriting() throws Exception {
        Browser browser = new Browser();
        String email = email();
        var credentials = Map.of("email", email, "password", PASSWORD, "displayName", "Kim");
        assertError(browser.send("POST", "/api/auth/signup", json.writeValueAsString(credentials), browser.csrf()),
                400, "BAD_REQUEST");
        for (var pair : List.of(List.of(PASSWORD, "different-password"), List.of("x".repeat(7), "x".repeat(7)),
                List.of("x".repeat(129), "x".repeat(129)))) {
            String payload = json.writeValueAsString(Map.of("email", email, "displayName", "Kim",
                    "password", pair.get(0), "passwordConfirmation", pair.get(1)));
            assertError(browser.send("POST", "/api/auth/signup", payload, browser.csrf()), 400, "BAD_REQUEST");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email)).isZero();
        for (int length : List.of(8, 128)) {
            String password = "x".repeat(length);
            String payload = json.writeValueAsString(Map.of("email", email(), "displayName", "Kim",
                    "password", password, "passwordConfirmation", password));
            assertThat(browser.send("POST", "/api/auth/signup", payload, browser.csrf()).statusCode()).isEqualTo(201);
        }
    }

    @Test
    void authenticatedRequestToUnknownRouteReturnsNotFound() throws Exception {
        assertError(signedInBrowser().get("/api/does-not-exist"), 404, "NOT_FOUND");
    }

    @Test
    void loginAppliesTheSameEmailLimitAfterNormalization() throws Exception {
        Browser browser = new Browser();
        String unknown = email();
        for (int i = 0; i < 8; i++) {
            assertError(login(browser, i % 2 == 0 ? unknown : unknown.toUpperCase(Locale.ROOT), PASSWORD),
                    401, "UNAUTHORIZED");
        }
        var limited = login(browser, " " + unknown + " ", PASSWORD);
        assertError(limited, 429, "TOO_MANY_REQUESTS");
        assertThat(limited.headers().firstValue("Retry-After")).hasValueSatisfying(value ->
                assertThat(Integer.parseInt(value)).isBetween(1, 60));
        assertError(login(browser, email(), PASSWORD), 401, "UNAUTHORIZED");
    }

    private Browser signedInBrowser() throws Exception {
        Browser browser = new Browser();
        String email = email();
        assertThat(signup(browser, email).statusCode()).isEqualTo(201);
        assertThat(login(browser, email, PASSWORD).statusCode()).isEqualTo(204);
        return browser;
    }

    private HttpResponse<String> signup(Browser browser, String email) throws Exception {
        String payload = json.writeValueAsString(Map.of("email", email, "password", PASSWORD,
                "passwordConfirmation", PASSWORD, "displayName", "Kim"));
        return browser.send("POST", "/api/auth/signup", payload, browser.csrf());
    }

    private HttpResponse<String> login(Browser browser, String email, String password) throws Exception {
        return browser.send("POST", "/api/auth/login", credentials(email, password), browser.csrf());
    }

    private String credentials(String email, String password) throws IOException {
        return json.writeValueAsString(Map.of("email", email, "password", password));
    }

    private String email() {
        return UUID.randomUUID() + "@example.test";
    }

    private JsonNode body(HttpResponse<String> response) throws IOException {
        return json.readTree(response.body());
    }

    private void assertError(HttpResponse<String> response, int status, String code) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        JsonNode body = body(response);
        assertThat(body.size()).isEqualTo(3);
        assertThat(body.path("code").asText()).isEqualTo(code);
        assertThat(body.path("message").asText()).isNotBlank();
        assertThat(body.path("timestamp").asText()).endsWith("Z");
    }

    private class Browser {

        private final URI baseUrl = URI.create("http://localhost:" + port);
        private final CookieManager cookies = new CookieManager();
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        Browser() {
        }

        Browser(String sessionId) {
            HttpCookie cookie = new HttpCookie("JSESSIONID", sessionId);
            cookie.setVersion(0);
            cookie.setPath("/");
            cookies.getCookieStore().add(baseUrl, cookie);
        }

        String sessionId() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(cookie -> cookie.getName().equals("JSESSIONID"))
                    .findFirst().orElseThrow().getValue();
        }

        String csrf() throws Exception {
            var response = get("/api/auth/csrf");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(body(response).path("headerName").asText()).isEqualTo("X-CSRF-TOKEN");
            return body(response).path("token").asText();
        }

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null, null);
        }

        HttpResponse<String> send(String method, String path, String payload, String csrf) throws Exception {
            var builder = HttpRequest.newBuilder(baseUrl.resolve(path));
            if (csrf != null) {
                builder.header("X-CSRF-TOKEN", csrf);
            }
            if (payload != null) {
                builder.header("Content-Type", "application/json");
            }
            var publisher = payload == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(payload);
            return client.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
