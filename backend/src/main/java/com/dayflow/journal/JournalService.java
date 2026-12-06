package com.dayflow.journal;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

import com.dayflow.user.UserRepository;
import com.dayflow.user.UserTime;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class JournalService {

    private final DailyJournalRepository journals;
    private final UserRepository users;
    private final UserTime time;

    public JournalService(DailyJournalRepository journals, UserRepository users, UserTime time) {
        this.journals = journals;
        this.users = users;
        this.time = time;
    }

    public Optional<Entry> find(long userId, LocalDate date) {
        UserTime.requireStorageDate(date);
        return journals.findByUserIdAndEntryDate(userId, date).map(JournalService::view);
    }

    public List<Entry> list(long userId, LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            YearMonth month = YearMonth.now(time.zone(userId));
            from = month.atDay(1);
            to = month.atEndOfMonth();
        }
        if (from == null || to == null || from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        UserTime.requireStorageDate(from);
        UserTime.requireStorageDate(to);
        return journals.findByUserIdAndEntryDateBetweenOrderByEntryDateDesc(userId, from, to).stream()
                .map(JournalService::view).toList();
    }

    @Transactional
    public Entry save(long userId, LocalDate date, String content, String mood) {
        UserTime.requireStorageDate(date);
        users.findByIdForUpdate(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!date.equals(LocalDate.now(time.zone(userId)))) {
            throw new JournalWriteDateException();
        }
        DailyJournal entry = journals.findByUserIdAndEntryDate(userId, date)
                .orElseGet(() -> new DailyJournal(userId, date));
        entry.content = content;
        entry.mood = mood;
        return view(journals.save(entry));
    }

    private static Entry view(DailyJournal journal) {
        return new Entry(journal.id, journal.entryDate, journal.content, journal.mood);
    }

    public record Entry(long id, LocalDate date, String content, String mood) {
    }

    static class JournalWriteDateException extends RuntimeException {
    }
}
