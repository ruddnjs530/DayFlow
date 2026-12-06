package com.dayflow.journal;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DailyJournalRepository extends JpaRepository<DailyJournal, Long> {

    Optional<DailyJournal> findByUserIdAndEntryDate(long userId, LocalDate entryDate);

    List<DailyJournal> findByUserIdAndEntryDateBetweenOrderByEntryDateDesc(long userId, LocalDate from, LocalDate to);
}
