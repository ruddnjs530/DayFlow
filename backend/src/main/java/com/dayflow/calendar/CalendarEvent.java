package com.dayflow.calendar;

import java.time.LocalDateTime;

import com.dayflow.common.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "calendar_events")
class CalendarEvent extends AuditedEntity {

    enum Source { LOCAL, GOOGLE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Column(nullable = false, updatable = false)
    private long userId;

    @Column(nullable = false, length = 150)
    String title;

    @Column(columnDefinition = "TEXT")
    String description;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(nullable = false)
    LocalDateTime startAt;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(nullable = false)
    LocalDateTime endAt;

    @Column(nullable = false)
    boolean allDay;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    Source source;

    protected CalendarEvent() {
    }

    CalendarEvent(long userId) {
        this.userId = userId;
        this.source = Source.LOCAL;
    }
}
