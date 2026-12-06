package com.dayflow.calendar;

import java.time.LocalDateTime;
import java.util.List;

import com.dayflow.auth.DayFlowUserDetails;
import com.dayflow.integration.google.GoogleCalendarSync;
import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
class CalendarController {

    private final CalendarService calendar;
    private final GoogleCalendarSync google;

    CalendarController(CalendarService calendar, GoogleCalendarSync google) {
        this.calendar = calendar;
        this.google = google;
    }

    @GetMapping
    List<CalendarService.Event> list(@AuthenticationPrincipal DayFlowUserDetails user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return calendar.list(user.id(), from, to);
    }

    @GetMapping("/{id}")
    CalendarService.Event get(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id) {
        return calendar.get(user.id(), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CalendarService.Event create(@AuthenticationPrincipal DayFlowUserDetails user, @Valid @RequestBody CalendarRequests.CreateEvent request) {
        var event = calendar.create(user.id(), request);
        google.afterLocalChange(user.id());
        return event;
    }

    @PatchMapping("/{id}")
    CalendarService.Event update(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id,
                                 @Valid @RequestBody CalendarRequests.UpdateEvent request) {
        var event = calendar.update(user.id(), id, request);
        google.afterLocalChange(user.id());
        return event;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id) {
        calendar.delete(user.id(), id);
        google.afterLocalChange(user.id());
    }
}
