package com.dayflow;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.Instant;

import javax.sql.DataSource;

import com.dayflow.calendar.CalendarEventRepository;
import com.dayflow.habit.HabitCheckRepository;
import com.dayflow.habit.HabitRepository;
import com.dayflow.journal.DailyJournalRepository;
import com.dayflow.todo.TodoRepository;
import com.dayflow.user.UserPreferenceRepository;
import com.dayflow.user.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.autoconfigure.exclude="
                + "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.data.jpa.JpaRepositoriesAutoConfiguration"
})
@MockitoBean(types = {DataSource.class, UserRepository.class, UserPreferenceRepository.class,
        CalendarEventRepository.class, TodoRepository.class, HabitRepository.class, HabitCheckRepository.class,
        DailyJournalRepository.class})
class FoundationHttpTest {

    private final TestRestTemplate client;
    private final DataSource dataSource;

    @Autowired
    FoundationHttpTest(TestRestTemplate client, DataSource dataSource) {
        this.client = client;
        this.dataSource = dataSource;
    }

    @Test
    void healthIsUpWhenDatabaseIsReachable() throws SQLException {
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        given(dataSource.getConnection()).willReturn(connection);
        given(connection.getMetaData()).willReturn(metadata);
        given(metadata.getDatabaseProductName()).willReturn("MySQL");
        given(connection.isValid(anyInt())).willReturn(true);

        var response = client.getForEntity("/api/health", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("status").asText()).isEqualTo("UP");
    }

    @Test
    void healthIsDownWithoutExposingDatabaseDetails() throws SQLException {
        given(dataSource.getConnection()).willThrow(new SQLException("Database is unavailable"));

        var response = client.getForEntity("/api/health", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().path("status").asText()).isEqualTo("DOWN");
        assertThat(response.getBody().size()).isEqualTo(1);
    }

    @Test
    void unknownApiRouteRequiresAuthentication() {
        var response = client.getForEntity("/api/does-not-exist", JsonNode.class);
        JsonNode body = response.getBody();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(body.size()).isEqualTo(3);
        assertThat(body.path("code").asText()).isEqualTo("UNAUTHORIZED");
        assertThat(body.path("message").asText()).isEqualTo("Unauthorized");
        assertThatCode(() -> Instant.parse(body.path("timestamp").asText())).doesNotThrowAnyException();
    }
}
