package com.dayflow.calendar;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

final class CalendarRequests {

    private CalendarRequests() {
    }

    record CreateEvent(@NotBlank @Size(max = 150) String title, @Size(max = 2000) String description,
                       @NotNull LocalDateTime startAt, @NotNull LocalDateTime endAt, boolean allDay) {
    }

    static class UpdateEvent {

        @JsonProperty @Size(max = 150) @Pattern(regexp = "(?s).*[^\\p{javaWhitespace}].*") String title;
        @JsonProperty LocalDateTime startAt;
        @JsonProperty LocalDateTime endAt;
        @JsonProperty Boolean allDay;
        @Size(max = 2000) String description;
        boolean descriptionProvided;

        @JsonSetter
        void setDescription(String description) {
            this.description = description;
            this.descriptionProvided = true;
        }
    }
}
