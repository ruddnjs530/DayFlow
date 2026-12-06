package com.dayflow.todo;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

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
@Table(name = "todos")
class Todo extends AuditedEntity {

    enum Priority { LOW, NORMAL, HIGH }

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
    LocalDateTime dueAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    Priority priority = Priority.NORMAL;

    @Column(nullable = false)
    boolean completed;

    Instant completedAt;

    protected Todo() {
    }

    Todo(long userId) {
        this.userId = userId;
    }

    void setCompleted(boolean completed) {
        if (this.completed != completed) {
            this.completed = completed;
            this.completedAt = completed ? Instant.now().truncatedTo(ChronoUnit.MICROS) : null;
        }
    }
}
