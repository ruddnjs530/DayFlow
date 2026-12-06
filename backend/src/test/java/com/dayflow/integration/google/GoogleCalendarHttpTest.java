package com.dayflow.integration.google;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:dayflow_google;MODE=MySQL",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "dayflow.google.client-id=local-fixture",
        "dayflow.google.client-secret=local-fixture",
        "dayflow.google.redirect-uri=http://localhost/api/integrations/google/callback",
        "dayflow.google.encryption-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
})
@Sql(scripts = {"/db/migration/V3__create_google_calendar_sync.sql", "/db/migration/V4__sync_multiple_google_calendars.sql"},
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class GoogleCalendarHttpTest {

    private static final String GOOGLE = "/api/integrations/google";
    private static final String EVENTS = "/api/events?from=2026-12-01T00:00:00&to=2027-01-01T00:00:00";
    private static final String PRIMARY = "calendar@example.test";
    private static final String ACCESS = "fixture-access";
    private static final String REFRESH = "fixture-refresh";

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired GoogleCredentials credentials;
    @MockitoBean GoogleCalendarClient google;

    @AfterEach
    void removeConnections() {
        jdbc.update("DELETE FROM external_calendars");
        jdbc.update("DELETE FROM external_calendar_connections");
    }

    @Test
    void oauthAndCalendarSynchronizeBothDirectionsAndKeepFailedLocalChanges() throws Exception {
        var owner = signedIn();
        var other = signedIn();
        var anonymous = new Browser();
        anonymous.get(GOOGLE + "/status", 401);
        given(google.authorize(anyString(), anyString())).willAnswer(invocation ->
                URI.create("https://accounts.example.test/authorize?state=" + invocation.getArgument(0)));
        given(google.exchange(eq("one-time-code"), anyString()))
                .willReturn(new GoogleCalendarClient.Tokens(ACCESS, REFRESH));
        given(google.calendars(ACCESS)).willReturn(List.of(calendar(PRIMARY, "일정", true, true)));
        given(google.refresh(REFRESH)).willReturn(ACCESS);
        given(google.events(ACCESS, PRIMARY, null)).willReturn(changes("cursor-1",
                remote("remote", "1", "Initial"), remote("cancel-me", "1", "Cancel me")));

        String callback = authorize(owner);
        other.get(callback, 400);
        owner.get(GOOGLE + "/callback?state=wrong&code=one-time-code", 400);
        assertThat(owner.request("GET", callback, null, null, 303).headers().firstValue("Location"))
                .contains("/?google=connected");
        owner.get(callback, 400);
        verify(google, times(1)).exchange(eq("one-time-code"), anyString());
        var status = owner.get(GOOGLE + "/status", 200);
        assertThat(status.path("connected").asBoolean()).isTrue();
        assertThat(status.path("lastSyncedAt").asText()).isNotBlank();
        assertThat(status.toString()).doesNotContain(ACCESS, REFRESH);
        String ciphertext = jdbc.queryForObject("SELECT encrypted_refresh_token FROM external_calendar_connections",
                String.class);
        assertThat(ciphertext).isNotBlank().doesNotContain(REFRESH);
        assertThat(other.get(GOOGLE + "/status", 200).path("connected").asBoolean()).isFalse();
        other.write("POST", GOOGLE + "/sync", null, 409);
        owner.request("POST", GOOGLE + "/sync", null, null, 403);
        var imported = owner.get(EVENTS, 200);
        assertThat(imported.size()).isEqualTo(2);
        assertThat(imported.get(0).path("startAt").asText()).isEqualTo("2026-12-05T10:00:00");
        assertThat(imported.get(0).path("source").asText()).isEqualTo("GOOGLE");
        long importedId = imported.get(0).path("id").asLong();

        given(google.events(ACCESS, PRIMARY, "cursor-1")).willReturn(changes("cursor-2",
                remote("remote", "2", "Changed"), new GoogleCalendarClient.RemoteEvent("cancel-me", null, null)));
        given(google.events(ACCESS, PRIMARY, "cursor-2")).willReturn(changes("cursor-2"));
        owner.write("POST", GOOGLE + "/sync", null, 200);
        owner.write("POST", GOOGLE + "/sync", null, 200);
        assertThat(owner.get(EVENTS, 200).size()).isEqualTo(1);
        assertThat(owner.get("/api/events/" + importedId, 200).path("title").asText()).isEqualTo("Changed");
        other.get("/api/events/" + importedId, 404);
        verify(google, never()).save(any(), any(), any(), any(), anyBoolean());
        verify(google, never()).delete(any(), any(), any());

        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        given(google.save(eq(ACCESS), eq(PRIMARY), anyString(), any(), eq(false))).willAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM calendar_events WHERE title = 'Local'", Integer.class))
                    .isEqualTo(1);
            if (attempts.getAndIncrement() == 0) {
                throw new GoogleCalendarClient.Failure(503);
            }
            return "created";
        });
        var local = owner.write("POST", "/api/events", Map.of("title", "Local", "allDay", true,
                "startAt", "2026-12-05T00:00:00", "endAt", "2026-12-06T00:00:00"), 201);
        assertThat(owner.get(GOOGLE + "/status", 200).path("failedCount").asInt()).isEqualTo(1);
        assertThat(owner.write("POST", GOOGLE + "/sync", null, 200).path("failedCount").asInt()).isZero();
        var external = ArgumentCaptor.forClass(String.class);
        verify(google, times(2)).save(eq(ACCESS), eq(PRIMARY), external.capture(), any(), eq(false));
        assertThat(external.getAllValues()).containsOnly(external.getValue());
        String outgoingId = external.getValue();

        var localPath = "/api/events/" + local.path("id").asLong();
        given(google.save(eq(ACCESS), eq(PRIMARY), eq(outgoingId), any(), eq(true))).willReturn("updated");
        owner.write("PATCH", localPath, Map.of("title", "Local update"), 200);
        verify(google).save(eq(ACCESS), eq(PRIMARY), eq(outgoingId), argThat(data ->
                data.title().equals("Local update") && data.allDay() &&
                        data.endAt().equals(LocalDateTime.parse("2026-12-06T00:00:00"))), eq(true));
        doThrow(new GoogleCalendarClient.Failure(503)).doNothing().when(google).delete(ACCESS, PRIMARY, outgoingId);
        owner.write("DELETE", localPath, null, 204);
        owner.get(localPath, 404);
        assertThat(owner.get(GOOGLE + "/status", 200).path("failedCount").asInt()).isEqualTo(1);
        assertThat(owner.write("POST", GOOGLE + "/sync", null, 200).path("failedCount").asInt()).isZero();
        verify(google, times(2)).delete(ACCESS, PRIMARY, outgoingId);

        given(google.events(ACCESS, PRIMARY, "cursor-2")).willThrow(new GoogleCalendarClient.Failure(410));
        given(google.events(ACCESS, PRIMARY, null)).willReturn(changes("cursor-3", remote("remote", "2", "Changed")));
        assertThat(owner.write("POST", GOOGLE + "/sync", null, 200).path("lastSyncFailed").asBoolean()).isFalse();
        assertThat(owner.get(EVENTS, 200).size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT sync_token FROM external_calendars", String.class))
                .isEqualTo("cursor-3");
        owner.write("DELETE", GOOGLE, null, 200);
        verify(google).revoke(REFRESH);
        assertThat(owner.get(GOOGLE + "/status", 200).path("connected").asBoolean()).isFalse();
        assertThat(owner.get("/api/events/" + importedId, 200).path("title").asText()).isEqualTo("Changed");
        assertThat(jdbc.queryForObject("SELECT encrypted_refresh_token FROM external_calendar_connections", String.class))
                .isNull();
        owner.request("GET", authorize(owner), null, null, 303);
        assertThat(owner.get(EVENTS, 200).size()).isEqualTo(1);
        owner.get("/api/events/" + importedId, 200);

        given(google.save(eq(ACCESS), eq(PRIMARY), eq("remote"), any(), eq(true)))
                .willThrow(new GoogleCalendarClient.Failure(404));
        owner.write("PATCH", "/api/events/" + importedId, Map.of("title", "Pending local edit"), 200);
        assertThat(owner.get(GOOGLE + "/status", 200).path("failedCount").asInt()).isEqualTo(1);
        given(google.events(ACCESS, PRIMARY, "cursor-3")).willReturn(changes("cursor-4",
                new GoogleCalendarClient.RemoteEvent("remote", null, null)));
        doReturn("replacement").when(google).save(eq(ACCESS), eq(PRIMARY), anyString(),
                argThat(data -> data != null && data.title().equals("Pending local edit")), eq(false));
        assertThat(owner.write("POST", GOOGLE + "/sync", null, 200).path("failedCount").asInt()).isZero();
        verify(google).save(eq(ACCESS), eq(PRIMARY), argThat(id -> id.length() == 32),
                argThat(data -> data.title().equals("Pending local edit")), eq(false));
        assertThat(owner.get("/api/events/" + importedId, 200).path("title").asText()).isEqualTo("Pending local edit");
        assertThat(owner.get(EVENTS, 200).size()).isEqualTo(1);
    }

    @Test
    void separatesCalendarIdentityVisibilityAndWritePermissions() throws Exception {
        var owner = signedIn();
        var other = signedIn();
        String plan = "plan@example.test";
        String holidays = "ko.holidays@example.test";
        String sharedId = "same-event";
        var primary = calendar(PRIMARY, "일정", true, true);
        var planned = calendar(plan, "계획", false, true);
        var holiday = calendar(holidays, "대한민국의 휴일", false, false);
        given(google.authorize(anyString(), anyString())).willAnswer(invocation ->
                URI.create("https://accounts.example.test/authorize?state=" + invocation.getArgument(0)));
        given(google.exchange(eq("one-time-code"), anyString()))
                .willReturn(new GoogleCalendarClient.Tokens(ACCESS, REFRESH));
        given(google.refresh(REFRESH)).willReturn(ACCESS);
        given(google.calendars(ACCESS)).willReturn(List.of(primary, planned, holiday));
        given(google.events(ACCESS, PRIMARY, null)).willReturn(changes("main-1", remote(sharedId, "main", "Primary")));
        given(google.events(ACCESS, plan, null)).willReturn(changes("plan-1", remote(sharedId, "plan", "Plan")));
        given(google.events(ACCESS, holidays, null)).willReturn(changes("holiday-1", remote(sharedId, "holiday", "Holiday")));
        owner.request("GET", authorize(owner), null, null, 303);

        var all = owner.get(EVENTS, 200);
        assertThat(all.size()).isEqualTo(3);
        var byTitle = new java.util.HashMap<String, JsonNode>();
        all.forEach(event -> byTitle.put(event.path("title").asText(), event));
        var planEvent = byTitle.get("Plan");
        var holidayEvent = byTitle.get("Holiday");
        assertThat(planEvent.at("/googleCalendar/color").asText()).isEqualTo("#128a56");
        assertThat(holidayEvent.at("/googleCalendar/writable").asBoolean()).isFalse();
        String planPath = "/api/events/" + planEvent.path("id").asLong();
        String holidayPath = "/api/events/" + holidayEvent.path("id").asLong();
        String preference = GOOGLE + "/calendars/" + planEvent.at("/googleCalendar/id").asLong() + "/visibility";
        other.write("PATCH", preference, Map.of("visible", false), 404);
        owner.write("PATCH", preference, Map.of("visible", false), 200);
        assertThat(owner.get(EVENTS, 200).size()).isEqualTo(2);
        assertThat(owner.get("/api/dashboard?date=2026-12-05", 200).path("events").size()).isEqualTo(2);
        owner.write("PATCH", preference, Map.of("visible", true), 200);
        assertThat(owner.get(EVENTS, 200).size()).isEqualTo(3);
        owner.write("PATCH", holidayPath, Map.of("title", "Forbidden"), 403);
        owner.write("DELETE", holidayPath, null, 403);
        verify(google, never()).delete(any(), eq(holidays), any());

        given(google.save(eq(ACCESS), eq(plan), eq(sharedId), any(), eq(true))).willReturn("plan-updated");
        owner.write("PATCH", planPath, Map.of("title", "Updated plan"), 200);
        verify(google).save(eq(ACCESS), eq(plan), eq(sharedId), argThat(data -> data.title().equals("Updated plan")), eq(true));
        owner.write("DELETE", planPath, null, 204);
        verify(google).delete(ACCESS, plan, sharedId);
        owner.get(holidayPath, 200);
        given(google.save(eq(ACCESS), eq(PRIMARY), anyString(), any(), eq(false))).willReturn("new");
        owner.write("POST", "/api/events", Map.of("title", "New", "startAt", "2026-12-05T10:00:00",
                "endAt", "2026-12-05T11:00:00"), 201);
        verify(google).save(eq(ACCESS), eq(PRIMARY), anyString(), argThat(data -> data.title().equals("New")), eq(false));

        given(google.events(ACCESS, PRIMARY, "main-1")).willReturn(changes("main-2"));
        given(google.events(ACCESS, plan, "plan-1")).willThrow(new GoogleCalendarClient.Failure(503));
        given(google.events(ACCESS, holidays, "holiday-1")).willReturn(changes("holiday-2",
                remote(sharedId, "holiday-new", "Changed holiday")));
        assertThat(owner.write("POST", GOOGLE + "/sync", null, 200).path("lastSyncFailed").asBoolean()).isTrue();
        assertThat(owner.get(holidayPath, 200).path("title").asText()).isEqualTo("Changed holiday");
        owner.get(GOOGLE + "/status", 200);
        assertThat(owner.get(EVENTS, 200).size()).isEqualTo(3);
    }

    private static GoogleCalendarClient.RemoteCalendar calendar(String id, String name, boolean primary, boolean writable) {
        return new GoogleCalendarClient.RemoteCalendar(id, name, "#128a56", primary, writable);
    }

    @Test
    void upgradesTheExistingGrantWithoutDisconnectingOrDuplicatingThePrimaryEvent() throws Exception {
        var browser = signedIn();
        long userId = browser.get("/api/me", 200).path("id").asLong();
        var original = browser.write("POST", "/api/events", Map.of("title", "Legacy event",
                "startAt", "2026-12-05T10:00:00", "endAt", "2026-12-05T11:00:00"), 201);
        long eventId = original.path("id").asLong();
        jdbc.update("""
                INSERT INTO external_calendar_connections (user_id, provider, calendar_id, encrypted_refresh_token)
                VALUES (?, 'GOOGLE', ?, ?)
                """, userId, PRIMARY, credentials.encrypt("legacy-refresh", userId));
        long connectionId = jdbc.queryForObject("SELECT id FROM external_calendar_connections WHERE user_id = ?",
                Long.class, userId);
        jdbc.update("""
                INSERT INTO external_calendars
                (connection_id, remote_id, display_name, color, primary_calendar, writable, sync_token)
                VALUES (?, ?, 'Old name', '#338877', TRUE, TRUE, 'legacy')
                """, connectionId, PRIMARY.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        long calendarId = jdbc.queryForObject("SELECT id FROM external_calendars WHERE connection_id = ?",
                Long.class, connectionId);
        jdbc.update("""
                INSERT INTO external_event_mappings (event_id, calendar_id, external_event_id, external_etag, sync_status)
                VALUES (?, ?, ?, 'original', 'SYNCED')
                """, eventId, calendarId, "legacy-id".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        given(google.refresh("legacy-refresh")).willReturn(ACCESS);
        given(google.events(ACCESS, PRIMARY, "legacy")).willReturn(changes("old-grant-cursor"));
        assertThat(browser.write("POST", GOOGLE + "/sync", null, 200).path("reauthorizationRequired").asBoolean())
                .isTrue();
        verify(google, never()).calendars(anyString());

        given(google.authorize(anyString(), anyString())).willAnswer(invocation ->
                URI.create("https://accounts.example.test/authorize?state=" + invocation.getArgument(0)));
        given(google.exchange(eq("one-time-code"), anyString()))
                .willReturn(new GoogleCalendarClient.Tokens(ACCESS, REFRESH));
        given(google.calendars(ACCESS)).willReturn(List.of(calendar("other@example.test", "Other", true, true)));
        assertThat(browser.request("GET", authorize(browser), null, null, 303).headers().firstValue("Location"))
                .contains("/?google=error");
        assertThat(browser.get(GOOGLE + "/status", 200).path("reauthorizationRequired").asBoolean()).isTrue();
        given(google.calendars(ACCESS)).willReturn(List.of(calendar(PRIMARY, "New name", true, true)));
        given(google.events(ACCESS, PRIMARY, null)).willReturn(changes("new-grant-cursor",
                remote("legacy-id", "updated", "From new grant")));
        assertThat(browser.request("GET", authorize(browser), null, null, 303).headers().firstValue("Location"))
                .contains("/?google=connected");
        var status = browser.get(GOOGLE + "/status", 200);
        assertThat(status.path("reauthorizationRequired").asBoolean()).isFalse();
        assertThat(status.at("/calendars/0/id").asLong()).isEqualTo(calendarId);
        assertThat(browser.get(EVENTS, 200).size()).isEqualTo(1);
        assertThat(browser.get("/api/events/" + eventId, 200).path("title").asText()).isEqualTo("From new grant");
        verify(google, never()).revoke(anyString());
    }

    private static String authorize(Browser browser) throws Exception {
        var response = browser.request("GET", GOOGLE + "/authorize", null, null, 303);
        var state = URI.create(response.headers().firstValue("Location").orElseThrow()).getQuery();
        return GOOGLE + "/callback?" + state + "&code=one-time-code";
    }

    private static GoogleCalendarClient.RemoteEvent remote(String id, String etag, String title) {
        return new GoogleCalendarClient.RemoteEvent(id, etag, new GoogleCalendarClient.EventData(title, null,
                LocalDateTime.parse("2026-12-05T01:00:00"), LocalDateTime.parse("2026-12-05T02:00:00"), false));
    }

    private static GoogleCalendarClient.Changes changes(String cursor, GoogleCalendarClient.RemoteEvent... events) {
        return new GoogleCalendarClient.Changes(List.of(events), cursor);
    }

    private Browser signedIn() throws Exception {
        var browser = new Browser();
        String email = UUID.randomUUID() + "@example.test";
        String password = UUID.randomUUID().toString();
        browser.write("POST", "/api/auth/signup",
                Map.of("email", email, "password", password, "passwordConfirmation", password, "displayName", "Tester"), 201);
        browser.write("POST", "/api/auth/login", Map.of("email", email, "password", password), 204);
        return browser;
    }

    private class Browser {
        private final URI base = URI.create("http://localhost:" + port);
        private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

        JsonNode get(String path, int expected) throws Exception {
            return json.readTree(request("GET", path, null, null, expected).body());
        }

        JsonNode write(String method, String path, Object body, int expected) throws Exception {
            var csrf = get("/api/auth/csrf", 200);
            return json.readTree(request(method, path, body, csrf, expected).body());
        }

        HttpResponse<String> request(String method, String path, Object data, JsonNode csrf, int expected) throws Exception {
            var request = HttpRequest.newBuilder(base.resolve(path));
            if (csrf != null) {
                request.header(csrf.path("headerName").asText(), csrf.path("token").asText());
            }
            var body = HttpRequest.BodyPublishers.noBody();
            if (data != null) {
                request.header("Content-Type", "application/json");
                body = HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data));
            }
            var response = http.send(request.method(method, body).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as("%s %s", method, path.split("\\?")[0]).isEqualTo(expected);
            return response;
        }
    }
}
