package com.dayflow.todo;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

final class TodoRequests {

    private TodoRequests() {
    }

    record CreateTodo(@NotBlank @Size(max = 150) String title, @Size(max = 2000) String description,
                      LocalDateTime dueAt, Todo.Priority priority) {
    }

    record Completion(@NotNull Boolean completed) {
    }

    static class UpdateTodo {

        @JsonProperty @Size(max = 150) @Pattern(regexp = "(?s).*[^\\p{javaWhitespace}].*") String title;
        @JsonProperty Todo.Priority priority;
        @Size(max = 2000) String description;
        LocalDateTime dueAt;
        boolean descriptionProvided;
        boolean dueAtProvided;

        @JsonSetter
        void setDescription(String description) {
            this.description = description;
            this.descriptionProvided = true;
        }

        @JsonSetter
        void setDueAt(LocalDateTime dueAt) {
            this.dueAt = dueAt;
            this.dueAtProvided = true;
        }
    }
}
