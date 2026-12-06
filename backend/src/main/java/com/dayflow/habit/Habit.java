package com.dayflow.habit;

import java.time.LocalDate;

import com.dayflow.common.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "habits")
class Habit extends AuditedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Column(nullable = false, updatable = false)
    private long userId;

    @Column(nullable = false, length = 100)
    String name;

    @Column(length = 500)
    String description;

    @Column(nullable = false)
    boolean active = true;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE)
    @Column(nullable = false, updatable = false)
    LocalDate startedOn;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE)
    LocalDate archivedOn;

    protected Habit() {
    }

    Habit(long userId, String name, String description, LocalDate startedOn) {
        this.userId = userId;
        this.name = name;
        this.description = description;
        this.startedOn = startedOn;
    }

    boolean trackedOn(LocalDate date) {
        return !date.isBefore(startedOn) && (archivedOn == null || !date.isAfter(archivedOn));
    }

    void archive(LocalDate today) {
        if (active) {
            active = false;
            archivedOn = today.isBefore(startedOn) ? startedOn : today;
        }
    }
}
