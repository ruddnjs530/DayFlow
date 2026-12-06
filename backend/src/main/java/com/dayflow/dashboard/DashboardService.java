package com.dayflow.dashboard;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import com.dayflow.calendar.CalendarService;
import com.dayflow.habit.HabitService;
import com.dayflow.journal.JournalService;
import com.dayflow.todo.TodoService;
import com.dayflow.user.UserTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DashboardService {

    private final UserTime time;
    private final CalendarService calendar;
    private final TodoService todos;
    private final HabitService habits;
    private final JournalService journals;

    DashboardService(UserTime time, CalendarService calendar, TodoService todos, HabitService habits,
                     JournalService journals) {
        this.time = time;
        this.calendar = calendar;
        this.todos = todos;
        this.habits = habits;
        this.journals = journals;
    }

    @Transactional(readOnly = true)
    public Day get(long userId, LocalDate date) {
        ZoneId zone = time.zone(userId);
        LocalDate day = date == null ? LocalDate.now(zone) : date;
        UserTime.requireStorageDate(day);
        var overview = habits.forDay(userId, day);
        return new Day(day, calendar.forDay(userId, day, zone), todos.list(userId, day, null, zone),
                overview.habits(), overview.summary(), journals.find(userId, day).orElse(null));
    }

    record Day(LocalDate date, List<CalendarService.Event> events, List<TodoService.Item> todos,
               List<HabitService.DayHabit> habits, HabitService.Daily habitSummary, JournalService.Entry journal) {
    }
}
