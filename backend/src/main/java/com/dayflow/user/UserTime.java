package com.dayflow.user;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UserTime {

    private final UserPreferenceRepository preferences;

    public UserTime(UserPreferenceRepository preferences) {
        this.preferences = preferences;
    }

    public ZoneId zone(long userId) {
        return preferences.findByUserId(userId)
                .map(preference -> ZoneId.of(preference.getTimezone()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public static LocalDateTime toUtc(LocalDateTime local, ZoneId zone) {
        var offsets = zone.getRules().getValidOffsets(local);
        if (offsets.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return storageTime(local.atOffset(offsets.getFirst()).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
    }

    public static LocalDateTime fromUtc(LocalDateTime utc, ZoneId zone) {
        return utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime();
    }

    public static LocalDateTime dayStartUtc(LocalDate day, ZoneId zone) {
        return storageTime(day.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
    }

    public static LocalDateTime storageTime(LocalDateTime time) {
        requireStorageDate(time.toLocalDate());
        return time.truncatedTo(ChronoUnit.MICROS);
    }

    public static void requireStorageDate(LocalDate date) {
        if (date.getYear() < 1000 || date.getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }
}
