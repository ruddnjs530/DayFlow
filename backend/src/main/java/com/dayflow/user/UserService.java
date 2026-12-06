package com.dayflow.user;

import java.time.LocalTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class UserService {

    private final UserRepository users;
    private final UserPreferenceRepository preferences;

    UserService(UserRepository users, UserPreferenceRepository preferences) {
        this.users = users;
        this.preferences = preferences;
    }

    @Transactional(readOnly = true)
    public Profile getProfile(long userId) {
        User user = users.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Profile(user.getId(), user.getEmail(), user.getDisplayName(),
                preferenceResponse(findPreferences(userId)));
    }

    @Transactional
    public Preferences updatePreferences(long userId, String timezone, boolean reminderTimeProvided,
                                         LocalTime reminderTime) {
        UserPreference preference = findPreferences(userId);
        if (timezone != null) {
            preference.changeTimezone(timezone);
        }
        if (reminderTimeProvided) {
            preference.changeJournalReminderTime(reminderTime);
        }
        return preferenceResponse(preference);
    }

    private UserPreference findPreferences(long userId) {
        return preferences.findByUserId(userId)
                .orElseThrow(() -> new IllegalStateException("User preferences are missing"));
    }

    private Preferences preferenceResponse(UserPreference preference) {
        return new Preferences(preference.getTimezone(), preference.getJournalReminderTime());
    }

    record Profile(long id, String email, String displayName, Preferences preferences) {
    }

    record Preferences(String timezone, @JsonFormat(pattern = "HH:mm") LocalTime journalReminderTime) {
    }
}
