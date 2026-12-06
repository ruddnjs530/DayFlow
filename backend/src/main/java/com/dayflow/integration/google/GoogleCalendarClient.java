package com.dayflow.integration.google;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
class GoogleCalendarClient {

    private static final String EVENTS_SCOPE = "https://www.googleapis.com/auth/calendar.events";
    private static final String LIST_SCOPE = "https://www.googleapis.com/auth/calendar.calendarlist.readonly";
    private final GoogleCredentials credentials;
    private final ObjectMapper json;
    private final RestClient http;
    private final String authorizeUrl;
    private final String tokenUrl;
    private final String revokeUrl;
    private final String calendarUrl;

    GoogleCalendarClient(GoogleCredentials credentials, ObjectMapper json,
                         @Value("${dayflow.google.authorize-url:https://accounts.google.com/o/oauth2/v2/auth}") String authorizeUrl,
                         @Value("${dayflow.google.token-url:https://oauth2.googleapis.com/token}") String tokenUrl,
                         @Value("${dayflow.google.revoke-url:https://oauth2.googleapis.com/revoke}") String revokeUrl,
                         @Value("${dayflow.google.calendar-url:https://www.googleapis.com/calendar/v3}") String calendarUrl) {
        this.credentials = credentials;
        this.json = json;
        this.authorizeUrl = authorizeUrl;
        this.tokenUrl = tokenUrl;
        this.revokeUrl = revokeUrl;
        this.calendarUrl = calendarUrl;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    URI authorize(String state, String challenge) {
        return UriComponentsBuilder.fromUriString(authorizeUrl)
                .queryParam("client_id", "{client}")
                .queryParam("redirect_uri", "{redirect}")
                .queryParam("scope", "{scope}")
                .queryParam("response_type", "code")
                .queryParam("access_type", "offline")
                .queryParam("prompt", "consent")
                .queryParam("state", "{state}")
                .queryParam("code_challenge_method", "S256")
                .queryParam("code_challenge", "{challenge}")
                .encode().buildAndExpand(credentials.clientId(), credentials.redirectUri(),
                        EVENTS_SCOPE + " " + LIST_SCOPE, state, challenge).toUri();
    }

    Tokens exchange(String code, String verifier) {
        var fields = tokenFields("authorization_code");
        fields.add("code", code);
        fields.add("code_verifier", verifier);
        fields.add("redirect_uri", credentials.redirectUri());
        var payload = form(tokenUrl, fields);
        String scope = nullable(payload, "scope");
        if (scope != null) {
            var granted = List.of(scope.split("\\s+"));
            if (!granted.contains(EVENTS_SCOPE) || !granted.contains(LIST_SCOPE)) {
                throw new Failure(403);
            }
        }
        return new Tokens(required(payload, "access_token"), required(payload, "refresh_token"));
    }

    String refresh(String refreshToken) {
        var fields = tokenFields("refresh_token");
        fields.add("refresh_token", refreshToken);
        return required(form(tokenUrl, fields), "access_token");
    }

    void revoke(String refreshToken) {
        var fields = new LinkedMultiValueMap<String, String>();
        fields.add("token", refreshToken);
        form(revokeUrl, fields);
    }

    private LinkedMultiValueMap<String, String> tokenFields(String grant) {
        var fields = new LinkedMultiValueMap<String, String>();
        fields.add("grant_type", grant);
        fields.add("client_id", credentials.clientId());
        fields.add("client_secret", credentials.clientSecret());
        return fields;
    }

    private JsonNode form(String url, LinkedMultiValueMap<String, String> fields) {
        return call(() -> http.post().uri(url).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(fields).retrieve().body(JsonNode.class));
    }

    List<RemoteCalendar> calendars(String accessToken) {
        var calendars = new LinkedHashMap<String, RemoteCalendar>();
        var seenPages = new HashSet<String>();
        String page = null;
        do {
            var url = uri("users", "me", "calendarList").queryParam("showHidden", true)
                    .queryParam("minAccessRole", "reader").queryParam("maxResults", 250);
            URI request = page == null ? url.encode().build().toUri()
                    : url.queryParam("pageToken", "{page}").encode().buildAndExpand(page).toUri();
            var payload = get(accessToken, request);
            var items = collection(payload);
            for (var item : items) {
                String role = item.path("accessRole").asText();
                if (item.path("deleted").asBoolean() || "freeBusyReader".equals(role)) {
                    continue;
                }
                String id = required(item, "id");
                String name = nullable(item, "summaryOverride");
                if (name == null || name.isBlank()) {
                    name = item.path("summary").asText(id);
                }
                String color = item.path("backgroundColor").asText();
                boolean writable = "owner".equals(role) || "writer".equals(role) || "writerWithoutPrivateAccess".equals(role);
                calendars.put(id, new RemoteCalendar(id, limit(name, 255),
                        color.matches("#[0-9a-fA-F]{6}") ? color : "#3b82f6",
                        item.path("primary").asBoolean(), writable));
            }
            page = nullable(payload, "nextPageToken");
            if (page != null && !seenPages.add(page)) {
                throw new Failure(0);
            }
        } while (page != null);
        return List.copyOf(calendars.values());
    }

    Changes events(String accessToken, String calendarId, String syncToken) {
        var events = new LinkedHashMap<String, RemoteEvent>();
        var seenPages = new HashSet<String>();
        String page = null;
        do {
            var uri = uri("calendars", calendarId, "events").queryParam("showDeleted", true)
                    .queryParam("singleEvents", false).queryParam("eventTypes", "default")
                    .queryParam("maxResults", 2500);
            var query = new HashMap<String, String>();
            if (syncToken != null) {
                uri.queryParam("syncToken", "{sync}");
                query.put("sync", syncToken);
            }
            if (page != null) {
                uri.queryParam("pageToken", "{page}");
                query.put("page", page);
            }
            // Google tokens can contain reserved query characters, including '+'.
            var payload = get(accessToken, uri.encode().buildAndExpand(query).toUri());
            for (JsonNode item : collection(payload)) {
                var mapped = readEvent(item);
                if (mapped != null) {
                    events.put(mapped.id(), mapped);
                }
            }
            page = nullable(payload, "nextPageToken");
            if (page == null) {
                return new Changes(List.copyOf(events.values()), required(payload, "nextSyncToken"));
            }
            if (!seenPages.add(page)) {
                throw new Failure(0);
            }
        } while (true);
    }

    private static JsonNode collection(JsonNode payload) {
        if (payload == null || !payload.isObject() || (payload.has("items") && !payload.path("items").isArray())) {
            throw new Failure(0);
        }
        return payload.path("items");
    }

    private RemoteEvent readEvent(JsonNode item) {
        String id = required(item, "id");
        if (id.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 1024) {
            throw new Failure(0);
        }
        if ("cancelled".equals(item.path("status").asText())) {
            return new RemoteEvent(id, null, null);
        }
        if (item.hasNonNull("recurringEventId") || !item.path("recurrence").isEmpty()) {
            return null;
        }
        var start = item.path("start");
        var end = item.path("end");
        boolean allDay = start.hasNonNull("date");
        try {
            LocalDateTime startTime = eventTime(start, allDay);
            LocalDateTime endTime = eventTime(end, allDay);
            if (startTime.getYear() < 1000 || endTime.getYear() > 9999 ||
                    endTime.isBefore(startTime) || (allDay && endTime.equals(startTime))) {
                throw new Failure(0);
            }
            String title = item.path("summary").asText("").strip();
            return new RemoteEvent(id, required(item, "etag"), new EventData(
                    title.isEmpty() ? "제목 없는 Google 일정" : limit(title, 150),
                    limit(nullable(item, "description"), 2000), startTime, endTime, allDay));
        } catch (java.time.DateTimeException ex) {
            throw new Failure(0);
        }
    }

    private static LocalDateTime eventTime(JsonNode time, boolean allDay) {
        if (allDay) {
            return LocalDate.parse(required(time, "date")).atStartOfDay();
        }
        String value = required(time, "dateTime");
        return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    String save(String token, String calendarId, String id, EventData data, boolean created) {
        var event = json.createObjectNode();
        event.put("summary", data.title());
        event.put("description", data.description() == null ? "" : data.description());
        event.set("start", time(data.startAt(), data.allDay()));
        event.set("end", time(data.endAt(), data.allDay()));
        if (!created) {
            var body = event.deepCopy().put("id", id);
            try {
                return required(call(() -> http.post().uri(uri("calendars", calendarId, "events").build().encode().toUri())
                        .headers(headers -> headers.setBearerAuth(token)).body(body).retrieve().body(JsonNode.class)), "etag");
            } catch (Failure ex) {
                if (ex.status != 409) {
                    throw ex;
                }
            }
        }
        return required(call(() -> http.patch().uri(eventUri(calendarId, id))
                .headers(headers -> headers.setBearerAuth(token)).body(event).retrieve().body(JsonNode.class)), "etag");
    }

    void delete(String token, String calendarId, String id) {
        try {
            call(() -> http.delete().uri(eventUri(calendarId, id)).headers(headers -> headers.setBearerAuth(token))
                    .retrieve().toBodilessEntity());
        } catch (Failure ex) {
            if (ex.status != 404 && ex.status != 410) {
                throw ex;
            }
        }
    }

    WatchChannel watch(String access, String calendarId, URI address, String channel, String token) {
        var body = json.createObjectNode().put("id", channel).put("type", "web_hook")
                .put("address", address.toString()).put("token", token);
        body.putObject("params").put("ttl", "86400");
        var result = call(() -> http.post().uri(uri("calendars", calendarId, "events", "watch").build().encode().toUri())
                .headers(headers -> headers.setBearerAuth(access)).body(body).retrieve().body(JsonNode.class));
        String resource = required(result, "resourceId");
        if (!channel.equals(required(result, "id")) || resource.length() > 255) {
            throw new Failure(0);
        }
        try {
            var expires = Instant.ofEpochMilli(Long.parseLong(required(result, "expiration")));
            if (!expires.isAfter(Instant.now())) {
                throw new Failure(0);
            }
            return new WatchChannel(resource, expires);
        } catch (NumberFormatException ex) {
            throw new Failure(0);
        }
    }

    void stopWatch(String access, String channel, String resource) {
        var body = json.createObjectNode().put("id", channel).put("resourceId", resource);
        call(() -> http.post().uri(uri("channels", "stop").build().encode().toUri())
                .headers(headers -> headers.setBearerAuth(access)).body(body).retrieve().toBodilessEntity());
    }

    private ObjectNode time(LocalDateTime time, boolean allDay) {
        var value = json.createObjectNode();
        if (allDay) {
            value.put("date", time.toLocalDate().toString());
            value.putNull("dateTime");
        } else {
            value.putNull("date");
            value.put("dateTime", time.atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        }
        return value;
    }

    private UriComponentsBuilder uri(String... segments) {
        return UriComponentsBuilder.fromUriString(calendarUrl).pathSegment(segments);
    }

    private URI eventUri(String calendar, String event) {
        return uri("calendars", calendar, "events", event).build().encode().toUri();
    }

    private JsonNode get(String token, URI uri) {
        return call(() -> http.get().uri(uri).headers(headers -> headers.setBearerAuth(token)).retrieve().body(JsonNode.class));
    }

    private static <T> T call(Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException ex) {
            throw new Failure(ex.getStatusCode().value());
        } catch (RestClientException ex) {
            throw new Failure(0);
        }
    }

    private static String limit(String value, int max) {
        return value == null || value.codePointCount(0, value.length()) <= max
                ? value : value.substring(0, value.offsetByCodePoints(0, max));
    }

    private static String nullable(JsonNode payload, String field) {
        return payload == null ? null : payload.path(field).asText(null);
    }

    private static String required(JsonNode payload, String field) {
        String value = nullable(payload, field);
        if (value == null || value.isBlank()) {
            throw new Failure(0);
        }
        return value;
    }

    static final class Failure extends RuntimeException {
        final int status;

        Failure(int status) {
            super("Google Calendar request failed.");
            this.status = status;
        }
    }

    record EventData(String title, String description, LocalDateTime startAt, LocalDateTime endAt, boolean allDay) {}

    record RemoteEvent(String id, String etag, EventData data) {}

    record Changes(List<RemoteEvent> events, String nextSyncToken) {}

    record RemoteCalendar(String id, String name, String color, boolean primary, boolean writable) {}
    record WatchChannel(String resource, Instant expiresAt) {}

    record Tokens(String accessToken, String refreshToken) {
        @Override public String toString() { return "Google tokens"; }
    }
}
