package com.dayflow.core;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:dayflow_core;MODE=MySQL",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class CoreFeaturesHttpTest {

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void calendarSupportsCrudAndHalfOpenOverlapInTheUsersTimeZone() throws Exception {
        Browser user = signedIn();
        var timed = user.write("POST", "/api/events", Map.of("title", "Late study", "description", "details",
                "startAt", "2026-12-01T23:30:00", "endAt", "2026-12-02T00:30:00"), 201);
        var allDay = user.write("POST", "/api/events", Map.of("title", "Off",
                "startAt", "2026-12-02T00:00:00", "endAt", "2026-12-03T00:00:00", "allDay", true), 201);
        var point = user.write("POST", "/api/events", Map.of("title", "At midnight",
                "startAt", "2026-12-02T00:00:00", "endAt", "2026-12-02T00:00:00"), 201);
        String timedPath = "/api/events/" + timed.path("id").asLong();

        assertThat(timed.path("source").asText()).isEqualTo("LOCAL");
        assertThat(jdbc.queryForObject("SELECT CAST(start_at AS VARCHAR) FROM calendar_events WHERE id = ?",
                String.class, timed.path("id").asLong())).isEqualTo("2026-12-01 14:30:00");
        assertThat(user.get(eventsDay("2026-12-01", "2026-12-02"), 200).size()).isEqualTo(1);
        assertThat(user.get(eventsDay("2026-12-02", "2026-12-03"), 200).size()).isEqualTo(3);
        assertThat(user.get(eventsDay("2026-12-03", "2026-12-04"), 200).size()).isZero();
        assertThat(user.get(timedPath, 200).path("startAt").asText()).isEqualTo("2026-12-01T23:30:00");
        var edited = user.write("PATCH", timedPath, "{\"title\":\"Revised\",\"description\":null}", 200);
        assertThat(edited.path("description").isNull()).isTrue();
        assertThat(edited.path("endAt")).isEqualTo(timed.path("endAt"));
        user.write("PATCH", timedPath, Map.of("endAt", "2026-12-01T23:29:59"), 400);
        user.get(eventsDay("2026-12-03", "2026-12-02"), 400);

        user.write("PATCH", "/api/me/preferences", Map.of("timezone", "America/New_York"), 200);
        assertThat(user.get(timedPath, 200).path("startAt").asText()).isEqualTo("2026-12-01T09:30:00");
        assertThat(user.get("/api/events/" + allDay.path("id").asLong(), 200).path("startAt"))
                .isEqualTo(allDay.path("startAt"));
        user.write("POST", "/api/events", Map.of("title", "Missing hour",
                "startAt", "2026-03-08T02:30:00", "endAt", "2026-03-08T03:30:00"), 400);
        user.write("DELETE", timedPath, null, 204);
        user.get(timedPath, 404);
        assertThat(point.path("id").asLong()).isPositive();
    }

    @Test
    void todosFilterByDateAndCompletionAndKeepCompletionIdempotent() throws Exception {
        Browser user = signedIn();
        var first = user.write("POST", "/api/todos", Map.of("title", "Deadline", "dueAt", "2026-12-05T00:00:00",
                "priority", "HIGH"), 201);
        user.write("POST", "/api/todos", Map.of("title", "No due date"), 201);
        String path = "/api/todos/" + first.path("id").asLong();
        assertThat(user.get("/api/todos?date=2026-12-04", 200).size()).isZero();
        assertThat(user.get("/api/todos?date=2026-12-05&completed=false", 200).size()).isEqualTo(1);

        var done = user.write("PATCH", path + "/complete", Map.of("completed", true), 200);
        var repeated = user.write("PATCH", path + "/complete", Map.of("completed", true), 200);
        assertThat(done.path("completedAt").asText()).isNotBlank();
        assertThat(repeated.path("completedAt")).isEqualTo(done.path("completedAt"));
        assertThat(user.get("/api/todos?completed=true", 200).size()).isEqualTo(1);
        var open = user.write("PATCH", path + "/complete", Map.of("completed", false), 200);
        assertThat(open.path("completedAt").isNull()).isTrue();
        var edited = user.write("PATCH", path, "{\"title\":\"Edited\",\"dueAt\":null}", 200);
        assertThat(edited.path("dueAt").isNull()).isTrue();
        assertThat(edited.path("priority").asText()).isEqualTo("HIGH");
        user.write("DELETE", path, null, 204);
        assertThat(user.get("/api/todos", 200).size()).isEqualTo(1);
    }

    @Test
    void todoRangeIncludesStartAndExcludesEndInTheUsersTimeZone() throws Exception {
        Browser owner = signedIn();
        Browser other = signedIn();
        owner.write("PATCH", "/api/me/preferences", Map.of("timezone", "America/Los_Angeles"), 200);
        owner.write("POST", "/api/todos", Map.of("title", "Before", "dueAt", "2026-03-07T23:59:59"), 201);
        var start = owner.write("POST", "/api/todos", Map.of("title", "At start", "dueAt", "2026-03-08T00:00:00"), 201);
        var inside = owner.write("POST", "/api/todos", Map.of("title", "Before end", "dueAt", "2026-03-08T23:59:59"), 201);
        owner.write("POST", "/api/todos", Map.of("title", "After range", "dueAt", "2026-03-09T00:00:00"), 201);
        owner.write("POST", "/api/todos", Map.of("title", "No due date"), 201);
        owner.write("PATCH", "/api/todos/" + inside.path("id").asLong() + "/complete", Map.of("completed", true), 200);
        String range = "/api/todos?from=2026-03-08&to=2026-03-09";

        var todos = owner.get(range, 200);
        assertThat(todos.size()).isEqualTo(2);
        assertThat(todos.get(0).path("id")).isEqualTo(start.path("id"));
        assertThat(todos.get(1).path("id")).isEqualTo(inside.path("id"));
        assertThat(owner.get("/api/todos?date=2026-03-08", 200)).isEqualTo(todos);
        assertThat(owner.get(range + "&completed=false", 200).size()).isEqualTo(1);
        assertThat(other.get(range, 200).size()).isZero();
        owner.get(range + "&date=2026-03-08", 400);
        owner.get("/api/todos?from=2026-03-08", 400);
        owner.get("/api/todos?to=2026-03-09", 400);
        owner.get("/api/todos?from=2026-03-09&to=2026-03-09", 400);
        owner.get("/api/todos?from=2026-03-10&to=2026-03-09", 400);
    }

    @Test
    void journalsOnlyAcceptWritesForTodayInTheUsersTimeZone() throws Exception {
        Browser user = signedIn();
        user.write("PATCH", "/api/me/preferences", Map.of("timezone", "Pacific/Pago_Pago"), 200);
        LocalDate firstDate = LocalDate.now(ZoneId.of("Pacific/Pago_Pago"));
        String path = "/api/journals/" + firstDate;
        user.write("PUT", path, Map.of("content", "First"), 200);
        user.write("PUT", path, Map.of("content", "Updated today"), 200);

        user.write("PATCH", "/api/me/preferences", Map.of("timezone", "Pacific/Kiritimati"), 200);
        LocalDate today = LocalDate.now(ZoneId.of("Pacific/Kiritimati"));
        assertThat(firstDate).isBefore(today);
        var stale = user.write("PUT", path, Map.of("content", "Blocked update"), 409);
        var backdated = user.write("PUT", "/api/journals/" + firstDate.minusDays(1),
                Map.of("content", "Blocked create"), 409);
        var future = user.write("PUT", "/api/journals/" + today.plusDays(1), Map.of("content", "Future"), 409);
        assertThat(stale.path("code").asText()).isEqualTo("JOURNAL_WRITE_DATE_INVALID");
        assertThat(backdated.path("code")).isEqualTo(stale.path("code"));
        assertThat(future.path("code")).isEqualTo(stale.path("code"));
        assertThat(user.get(path, 200).path("content").asText()).isEqualTo("Updated today");
        user.get("/api/journals/" + firstDate.minusDays(1), 404);
        user.write("PUT", "/api/journals/" + today, Map.of("content", "New local day"), 200);
    }

    @Test
    void checksAreIdempotentAndArchivedHabitsKeepTheirHistory() throws Exception {
        Browser user = signedIn();
        var habit = user.write("POST", "/api/habits", Map.of("name", "Read"), 201);
        long id = habit.path("id").asLong();
        String path = "/api/habits/" + id;
        LocalDate start = LocalDate.parse(habit.path("startedOn").asText());
        String check = path + "/checks/" + start;
        assertThat(user.write("PATCH", path, Map.of("name", "Read daily"), 200).path("name").asText())
                .isEqualTo("Read daily");
        user.write("PUT", path + "/checks/" + start.plusDays(1), Map.of("completed", true), 400);
        parallel(() -> user.write("PUT", check, Map.of("completed", true), 200));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM habit_checks WHERE habit_id = ?", Integer.class, id))
                .isEqualTo(1);
        String statsPath = "/api/habits/stats?from=" + start.minusDays(6) + "&to=" + start;
        var stats = user.get(statsPath, 200);
        assertThat(stats.at("/daily/0/total").asInt()).isZero();
        assertThat(stats.at("/daily/6/rate").asDouble()).isEqualTo(100.0);
        assertThat(stats.at("/habits/0/currentStreak").asInt()).isEqualTo(1);
        assertThat(stats.at("/habits/0/totalCompleted").asInt()).isEqualTo(1);
        user.write("PUT", check, Map.of("completed", false), 200);
        user.write("PUT", check, Map.of("completed", false), 200);
        assertThat(user.get(statsPath, 200).at("/daily/6/completed").asInt()).isZero();
        user.write("PUT", check, Map.of("completed", true), 200);
        user.write("DELETE", path, null, 204);
        assertThat(user.get("/api/habits", 200).get(0).path("active").asBoolean()).isFalse();
        assertThat(user.get(statsPath, 200).at("/daily/6/completed").asInt()).isEqualTo(1);
        user.write("PUT", check, Map.of("completed", false), 409);
    }

    @Test
    void dashboardComposesOwnedDataAndJournalPutReusesTheRow() throws Exception {
        Browser owner = signedIn();
        Browser other = signedIn();
        var habit = owner.write("POST", "/api/habits", Map.of("name", "Walk"), 201);
        String today = habit.path("startedOn").asText();
        var event = owner.write("POST", "/api/events", Map.of("title", "Appointment",
                "startAt", today + "T11:00:00", "endAt", today + "T12:00:00"), 201);
        var todo = owner.write("POST", "/api/todos", Map.of("title", "Task", "dueAt", today + "T18:00:00"), 201);
        String habitPath = "/api/habits/" + habit.path("id").asLong();
        String datePath = "/api/journals/" + today;
        owner.write("PUT", habitPath + "/checks/" + today, Map.of("completed", true), 200);
        var entries = parallel(() -> owner.write("PUT", datePath, Map.of("content", "First"), 200));
        assertThat(entries[0].path("id")).isEqualTo(entries[1].path("id"));
        var revised = owner.write("PUT", datePath, Map.of("content", "Revised", "mood", "GOOD"), 200);
        assertThat(revised.path("id")).isEqualTo(entries[0].path("id"));
        assertThat(owner.get("/api/journals?from=" + today + "&to=" + today, 200).size()).isEqualTo(1);

        var dashboard = owner.get("/api/dashboard?date=" + today, 200);
        assertThat(dashboard.at("/events/0/id")).isEqualTo(event.path("id"));
        assertThat(dashboard.at("/todos/0/id")).isEqualTo(todo.path("id"));
        assertThat(dashboard.at("/habits/0/completed").asBoolean()).isTrue();
        assertThat(dashboard.at("/habitSummary/rate").asDouble()).isEqualTo(100.0);
        assertThat(dashboard.at("/journal/content").asText()).isEqualTo("Revised");

        String eventPath = "/api/events/" + event.path("id").asLong();
        String todoPath = "/api/todos/" + todo.path("id").asLong();
        other.get(eventPath, 404);
        other.write("PATCH", eventPath, Map.of("title", "Other"), 404);
        other.write("DELETE", eventPath, null, 404);
        other.write("PATCH", todoPath, Map.of("title", "Other"), 404);
        other.write("PATCH", todoPath + "/complete", Map.of("completed", true), 404);
        other.write("DELETE", todoPath, null, 404);
        other.write("PATCH", habitPath, Map.of("name", "Other"), 404);
        other.write("DELETE", habitPath, null, 404);
        other.write("PUT", habitPath + "/checks/" + today, Map.of("completed", false), 404);
        other.get(datePath, 404);
        var empty = other.get("/api/dashboard?date=" + today, 200);
        assertThat(empty.path("events").size() + empty.path("todos").size() + empty.path("habits").size()).isZero();
        assertThat(empty.path("journal").isNull()).isTrue();
        other.write("PUT", datePath, Map.of("content", "Other account"), 200);
        assertThat(owner.get(datePath, 200).path("content").asText()).isEqualTo("Revised");
        new Browser().get("/api/dashboard", 401);
    }

    private static String eventsDay(String from, String to) {
        return "/api/events?from=" + from + "T00:00:00&to=" + to + "T00:00:00";
    }

    private JsonNode[] parallel(Callable<JsonNode> call) throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(call);
            var second = workers.submit(call);
            return new JsonNode[]{first.get(), second.get()};
        }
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

        private final URI root = URI.create("http://localhost:" + port);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

        JsonNode get(String path, int status) throws Exception {
            return call("GET", path, null, null, status);
        }

        JsonNode write(String method, String path, Object payload, int status) throws Exception {
            String csrf = get("/api/auth/csrf", 200).path("token").asText();
            return call(method, path, payload, csrf, status);
        }

        private JsonNode call(String method, String path, Object payload, String csrf, int status) throws Exception {
            var request = HttpRequest.newBuilder(root.resolve(path));
            if (csrf != null) request.header("X-CSRF-TOKEN", csrf);
            var data = HttpRequest.BodyPublishers.noBody();
            if (payload != null) {
                request.header("Content-Type", "application/json");
                data = HttpRequest.BodyPublishers.ofString(payload instanceof String raw ? raw : json.writeValueAsString(payload));
            }
            var response = client.send(request.method(method, data).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(status);
            return response.body().isEmpty() ? null : json.readTree(response.body());
        }
    }
}
