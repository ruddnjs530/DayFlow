package com.dayflow.user;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;

import com.dayflow.auth.DayFlowUserDetails;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me")
class UserController {

    private final UserService userService;

    UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    UserService.Profile profile(@AuthenticationPrincipal DayFlowUserDetails user) {
        return userService.getProfile(user.id());
    }

    @PatchMapping("/preferences")
    UserService.Preferences updatePreferences(@AuthenticationPrincipal DayFlowUserDetails user,
                                              @Valid @RequestBody PreferencesRequest body) {
        return userService.updatePreferences(user.id(), body.timezone, body.reminderTimeProvided,
                body.reminderTime());
    }

    static class PreferencesRequest {

        private static final Set<String> TIMEZONES = ZoneId.getAvailableZoneIds();

        @Size(max = 64)
        private String timezone;

        @Pattern(regexp = "(?:[01][0-9]|2[0-3]):[0-5][0-9]")
        private String journalReminderTime;

        private boolean reminderTimeProvided;

        @JsonSetter(nulls = Nulls.FAIL)
        public void setTimezone(String timezone) {
            this.timezone = timezone;
        }

        @JsonSetter
        public void setJournalReminderTime(String journalReminderTime) {
            this.journalReminderTime = journalReminderTime;
            this.reminderTimeProvided = true;
        }

        @AssertTrue
        public boolean isTimezoneValid() {
            return timezone == null || TIMEZONES.contains(timezone);
        }

        LocalTime reminderTime() {
            return journalReminderTime == null ? null : LocalTime.parse(journalReminderTime);
        }
    }
}
