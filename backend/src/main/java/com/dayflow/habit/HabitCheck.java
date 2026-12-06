package com.dayflow.habit;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "habit_checks", uniqueConstraints = @UniqueConstraint(name = "uk_habit_checks_date",
        columnNames = {"habit_id", "check_date"}))
class HabitCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "habit_id", nullable = false, updatable = false)
    private Habit habit;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE)
    @Column(nullable = false, updatable = false)
    private LocalDate checkDate;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant completedAt;

    protected HabitCheck() {
    }

    HabitCheck(Habit habit, LocalDate checkDate) {
        this.habit = habit;
        this.checkDate = checkDate;
    }
}
