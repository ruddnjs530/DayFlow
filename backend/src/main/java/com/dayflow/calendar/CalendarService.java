package com.dayflow.calendar;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

import com.dayflow.integration.google.GoogleSyncStore;
import com.dayflow.integration.google.GoogleSyncStore.EventCalendar;
import com.dayflow.user.UserTime;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class CalendarService {

    private final CalendarEventRepository events;
    private final UserTime time;
    private final GoogleSyncStore googleSync;

    public CalendarService(CalendarEventRepository events, UserTime time, GoogleSyncStore googleSync) {
        this.events = events;
        this.time = time;
        this.googleSync = googleSync;
    }

    public List<Event> list(long userId, LocalDateTime from, LocalDateTime to) {
        ZoneId zone = time.zone(userId);
        if (from == null && to == null) {
            return forDay(userId, LocalDate.now(zone), zone);
        }
        if (from == null || to == null || !from.isBefore(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return overlapping(userId, zone, from, to, UserTime.toUtc(from, zone), UserTime.toUtc(to, zone));
    }

    public List<Event> forDay(long userId, LocalDate day, ZoneId zone) {
        LocalDate nextDay = day.plusDays(1);
        return overlapping(userId, zone, day.atStartOfDay(), nextDay.atStartOfDay(),
                UserTime.dayStartUtc(day, zone), UserTime.dayStartUtc(nextDay, zone));
    }

    private List<Event> overlapping(long userId, ZoneId zone, LocalDateTime from, LocalDateTime to,
                                    LocalDateTime utcFrom, LocalDateTime utcTo) {
        var earliestStart = from.isBefore(utcFrom) ? from : utcFrom;
        var matching = events.findOverlapping(userId, from, to, utcFrom, utcTo, earliestStart);
        var calendars = googleSync.eventCalendars(userId, matching.stream().map(event -> event.id).toList());
        return matching.stream()
                .map(event -> view(event, zone, calendars.get(event.id)))
                .filter(event -> event.googleCalendar() == null || event.googleCalendar().visible())
                .sorted(Comparator.comparing(Event::startAt).thenComparing(Event::id))
                .toList();
    }

    public Event get(long userId, long id) {
        return view(owned(userId, id), time.zone(userId), calendarOf(userId, id));
    }

    @Transactional
    public Event create(long userId, CalendarRequests.CreateEvent request) {
        googleSync.lockLocalWrite(userId);
        var event = new CalendarEvent(userId);
        var zone = time.zone(userId);
        event.title = request.title().strip();
        event.description = request.description();
        applyTimes(event, request.allDay(), request.startAt(), request.endAt(), zone);
        events.save(event);
        googleSync.queueSave(userId, event.id, true);
        return view(event, zone, calendarOf(userId, event.id));
    }

    @Transactional
    public Event update(long userId, long id, CalendarRequests.UpdateEvent request) {
        googleSync.lockLocalWrite(userId);
        var event = ownedForUpdate(userId, id);
        googleSync.requireWritable(userId, id);
        var zone = time.zone(userId);
        if (request.title != null) {
            event.title = request.title.strip();
        }
        if (request.descriptionProvided) {
            event.description = request.description;
        }
        boolean allDay = request.allDay == null ? event.allDay : request.allDay;
        applyTimes(event, allDay, request.startAt, request.endAt, zone);
        googleSync.queueSave(userId, event.id, event.source == CalendarEvent.Source.LOCAL);
        return view(event, zone, calendarOf(userId, id));
    }

    @Transactional
    public void delete(long userId, long id) {
        googleSync.lockLocalWrite(userId);
        var event = ownedForUpdate(userId, id);
        googleSync.requireWritable(userId, id);
        googleSync.queueDelete(userId, id);
        events.delete(event);
    }

    @Transactional
    public long saveFromGoogle(long userId, Long id, String title, String description,
                               LocalDateTime start, LocalDateTime end, boolean allDay) {
        var event = id == null ? new CalendarEvent(userId) : ownedForUpdate(userId, id);
        if (id == null) {
            event.source = CalendarEvent.Source.GOOGLE;
        }
        event.title = title;
        event.description = description;
        event.startAt = UserTime.storageTime(start);
        event.endAt = UserTime.storageTime(end);
        event.allDay = allDay;
        return events.save(event).id;
    }

    @Transactional
    public void deleteFromGoogle(long userId, long id) {
        events.findOwnedForUpdate(id, userId).ifPresent(events::delete);
    }

    private CalendarEvent owned(long userId, long id) {
        return events.findByIdAndUserId(id, userId)
                .orElseThrow(CalendarService::notFound);
    }

    private CalendarEvent ownedForUpdate(long userId, long id) {
        return events.findOwnedForUpdate(id, userId).orElseThrow(CalendarService::notFound);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private void applyTimes(CalendarEvent event, boolean allDay, LocalDateTime start, LocalDateTime end, ZoneId zone) {
        if (start != null && end != null && end.isBefore(start)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        LocalDateTime startAt = storageTime(event, allDay, start, event.startAt, zone);
        LocalDateTime endAt = storageTime(event, allDay, end, event.endAt, zone);
        if (endAt.isBefore(startAt) || (allDay && endAt.equals(startAt))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        event.allDay = allDay;
        event.startAt = startAt;
        event.endAt = endAt;
    }

    private LocalDateTime storageTime(CalendarEvent event, boolean allDay, LocalDateTime supplied,
                                      LocalDateTime previous, ZoneId zone) {
        if (supplied == null && allDay == event.allDay) {
            return previous;
        }
        LocalDateTime local = supplied == null ? localTime(previous, event.allDay, zone) : supplied;
        if (allDay && !LocalTime.MIDNIGHT.equals(local.toLocalTime())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return allDay ? UserTime.storageTime(local) : UserTime.toUtc(local, zone);
    }

    private static LocalDateTime localTime(LocalDateTime stored, boolean allDay, ZoneId zone) {
        return allDay ? stored : UserTime.fromUtc(stored, zone);
    }

    private EventCalendar calendarOf(long userId, long eventId) {
        return googleSync.eventCalendars(userId, List.of(eventId)).get(eventId);
    }

    private static Event view(CalendarEvent event, ZoneId zone, EventCalendar googleCalendar) {
        return new Event(event.id, event.title, event.description, localTime(event.startAt, event.allDay, zone),
                localTime(event.endAt, event.allDay, zone), event.allDay, event.source.name(), googleCalendar);
    }

    public record Event(long id, String title, String description, LocalDateTime startAt, LocalDateTime endAt,
                        boolean allDay, String source, EventCalendar googleCalendar) {
    }
}
