package com.dayflow.habit;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.dayflow.user.UserTime;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class HabitService {

    private final HabitRepository habits;
    private final HabitCheckRepository checks;
    private final UserTime time;

    public HabitService(HabitRepository habits, HabitCheckRepository checks, UserTime time) {
        this.habits = habits;
        this.checks = checks;
        this.time = time;
    }

    public List<Item> list(long userId) {
        return habits.findByUserIdOrderById(userId).stream().map(HabitService::view).toList();
    }

    @Transactional
    public Item create(long userId, String name, String description) {
        var habit = new Habit(userId, name.strip(), description, LocalDate.now(time.zone(userId)));
        return view(habits.save(habit));
    }

    @Transactional
    public Item update(long userId, long id, HabitRequests.UpdateHabit request) {
        var habit = owned(userId, id);
        requireActive(habit);
        if (request.name != null) {
            habit.name = request.name.strip();
        }
        if (request.descriptionProvided) {
            habit.description = request.description;
        }
        return view(habit);
    }

    @Transactional
    public void archive(long userId, long id) {
        var habit = owned(userId, id);
        habit.archive(LocalDate.now(time.zone(userId)));
    }

    @Transactional
    public Check setCheck(long userId, long id, LocalDate date, boolean completed) {
        var habit = owned(userId, id);
        requireActive(habit);
        if (!habit.trackedOn(date) || date.isAfter(LocalDate.now(time.zone(userId)))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var previous = checks.findByHabitIdAndCheckDate(id, date);
        if (completed && previous.isEmpty()) {
            checks.save(new HabitCheck(habit, date));
        }
        if (!completed) {
            previous.ifPresent(checks::delete);
        }
        return new Check(id, date, completed);
    }

    public DayOverview forDay(long userId, LocalDate date) {
        var completed = checks.findCompletedHabitIds(userId, date);
        var items = habits.findByUserIdOrderById(userId).stream().filter(habit -> habit.trackedOn(date))
                .map(habit -> new DayHabit(habit.id, habit.name, habit.description, habit.active,
                        completed.contains(habit.id)))
                .toList();
        int done = (int) items.stream().filter(DayHabit::completed).count();
        return new DayOverview(items, daily(date, done, items.size()));
    }

    public Stats stats(long userId, LocalDate from, LocalDate to) {
        UserTime.requireStorageDate(from);
        UserTime.requireStorageDate(to);
        long days = ChronoUnit.DAYS.between(from, to);
        if (days < 0 || days >= 366) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }

        var allHabits = habits.findByUserIdOrderById(userId);
        Map<Long, Set<LocalDate>> dates = new HashMap<>();
        for (var check : checks.findCheckedDates(userId)) {
            dates.computeIfAbsent(check.getHabitId(), id -> new HashSet<>()).add(check.getCheckedOn());
        }
        var daily = from.datesUntil(to.plusDays(1))
                .map(date -> summary(allHabits, dates, date))
                .toList();
        var today = LocalDate.now(time.zone(userId));
        var summaries = allHabits.stream().map(habit -> {
            var checked = dates.getOrDefault(habit.id, Set.of());
            var inRange = checked.stream().filter(date -> !date.isBefore(from) && !date.isAfter(to)).sorted().toList();
            int streak = habit.active ? streak(checked, today) : 0;
            return new HabitStats(habit.id, streak, checked.size(), inRange);
        }).toList();
        return new Stats(from, to, daily, summaries);
    }

    private static Daily summary(List<Habit> allHabits, Map<Long, Set<LocalDate>> dates, LocalDate date) {
        int total = 0;
        int done = 0;
        for (Habit habit : allHabits) {
            if (habit.trackedOn(date)) {
                total++;
                if (dates.getOrDefault(habit.id, Set.of()).contains(date)) {
                    done++;
                }
            }
        }
        return daily(date, done, total);
    }

    private static Daily daily(LocalDate date, int done, int total) {
        double rate = total == 0 ? 0 : Math.round(done * 1000.0 / total) / 10.0;
        return new Daily(date, done, total, rate);
    }

    private static int streak(Set<LocalDate> checks, LocalDate today) {
        LocalDate date = checks.contains(today) ? today : today.minusDays(1);
        int days = 0;
        while (checks.contains(date)) {
            days++;
            date = date.minusDays(1);
        }
        return days;
    }

    private Habit owned(long userId, long id) {
        return habits.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static void requireActive(Habit habit) {
        if (!habit.active) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }

    private static Item view(Habit habit) {
        return new Item(habit.id, habit.name, habit.description, habit.active, habit.startedOn, habit.archivedOn);
    }

    public record Item(long id, String name, String description, boolean active, LocalDate startedOn,
                       LocalDate archivedOn) {
    }

    public record Check(long habitId, LocalDate date, boolean completed) {
    }

    public record DayHabit(long id, String name, String description, boolean active, boolean completed) {
    }

    public record Daily(LocalDate date, int completed, int total, double rate) {
    }

    public record DayOverview(List<DayHabit> habits, Daily summary) {
    }

    public record HabitStats(long habitId, int currentStreak, int totalCompleted, List<LocalDate> completedDates) {
    }

    public record Stats(LocalDate from, LocalDate to, List<Daily> daily, List<HabitStats> habits) {
    }
}
