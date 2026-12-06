package com.dayflow.habit;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

final class HabitRequests {

    private HabitRequests() {
    }

    record CreateHabit(@NotBlank @Size(max = 100) String name, @Size(max = 500) String description) {
    }

    record Completion(@NotNull Boolean completed) {
    }

    static class UpdateHabit {

        @JsonProperty @Size(max = 100) @Pattern(regexp = "(?s).*[^\\p{javaWhitespace}].*") String name;
        @Size(max = 500) String description;
        boolean descriptionProvided;

        @JsonSetter
        void setDescription(String description) {
            this.description = description;
            this.descriptionProvided = true;
        }
    }
}
