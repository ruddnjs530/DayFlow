package com.dayflow.journal;

import java.time.LocalDate;

import com.dayflow.common.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "daily_journals", uniqueConstraints = @UniqueConstraint(name = "uk_daily_journals_date",
        columnNames = {"user_id", "entry_date"}))
class DailyJournal extends AuditedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Column(nullable = false, updatable = false)
    private long userId;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE)
    @Column(nullable = false, updatable = false)
    LocalDate entryDate;

    @Column(nullable = false, columnDefinition = "TEXT")
    String content;

    @Column(length = 30)
    String mood;

    protected DailyJournal() {
    }

    DailyJournal(long userId, LocalDate entryDate) {
        this.userId = userId;
        this.entryDate = entryDate;
    }
}
