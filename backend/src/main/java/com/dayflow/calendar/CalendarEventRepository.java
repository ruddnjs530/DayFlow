package com.dayflow.calendar;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface CalendarEventRepository extends JpaRepository<CalendarEvent, Long> {

    Optional<CalendarEvent> findByIdAndUserId(long id, long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from CalendarEvent e where e.id = :id and e.userId = :userId")
    Optional<CalendarEvent> findOwnedForUpdate(long id, long userId);

    @Query("""
            select e from CalendarEvent e
            where e.userId = :userId and e.endAt >= :earliestStart and (
                (e.allDay = true and e.startAt < :localEnd and e.endAt > :localStart)
                or (e.allDay = false and e.startAt < :utcEnd and (
                    e.endAt > :utcStart or (e.startAt = e.endAt and e.startAt >= :utcStart)
                ))
            )
            """)
    List<CalendarEvent> findOverlapping(long userId, LocalDateTime localStart, LocalDateTime localEnd,
                                       LocalDateTime utcStart, LocalDateTime utcEnd, LocalDateTime earliestStart);
}
