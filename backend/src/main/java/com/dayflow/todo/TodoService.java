package com.dayflow.todo;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import com.dayflow.user.UserTime;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class TodoService {

    private final TodoRepository todos;
    private final UserTime time;

    public TodoService(TodoRepository todos, UserTime time) {
        this.todos = todos;
        this.time = time;
    }

    public List<Item> list(long userId, LocalDate date, Boolean completed, ZoneId zone) {
        if (date == null) {
            return findFiltered(userId, completed, null, null, zone);
        }
        UserTime.requireStorageDate(date);
        return findFiltered(userId, completed, date, date.plusDays(1), zone);
    }

    public List<Item> list(long userId, LocalDate date, LocalDate from, LocalDate to, Boolean completed) {
        ZoneId zone = time.zone(userId);
        if (from == null && to == null) {
            return list(userId, date, completed, zone);
        }
        if (date != null || from == null || to == null || !from.isBefore(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return findFiltered(userId, completed, from, to, zone);
    }

    private List<Item> findFiltered(long userId, Boolean completed, LocalDate from, LocalDate to, ZoneId zone) {
        LocalDateTime start = from == null ? null : UserTime.dayStartUtc(from, zone);
        LocalDateTime end = to == null ? null : UserTime.dayStartUtc(to, zone);
        return todos.findFiltered(userId, completed, start, end).stream().map(todo -> view(todo, zone)).toList();
    }

    @Transactional
    public Item create(long userId, TodoRequests.CreateTodo request) {
        var todo = new Todo(userId);
        var zone = time.zone(userId);
        todo.title = request.title().strip();
        todo.description = request.description();
        todo.dueAt = dueAt(request.dueAt(), zone);
        if (request.priority() != null) {
            todo.priority = request.priority();
        }
        return view(todos.save(todo), zone);
    }

    @Transactional
    public Item update(long userId, long id, TodoRequests.UpdateTodo request) {
        var todo = owned(userId, id);
        var zone = time.zone(userId);
        if (request.title != null) {
            todo.title = request.title.strip();
        }
        if (request.descriptionProvided) {
            todo.description = request.description;
        }
        if (request.dueAtProvided) {
            todo.dueAt = dueAt(request.dueAt, zone);
        }
        if (request.priority != null) {
            todo.priority = request.priority;
        }
        return view(todo, zone);
    }

    @Transactional
    public Item complete(long userId, long id, boolean completed) {
        var todo = owned(userId, id);
        todo.setCompleted(completed);
        return view(todo, time.zone(userId));
    }

    @Transactional
    public void delete(long userId, long id) {
        todos.delete(owned(userId, id));
    }

    private Todo owned(long userId, long id) {
        return todos.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static LocalDateTime dueAt(LocalDateTime local, ZoneId zone) {
        return local == null ? null : UserTime.toUtc(local, zone);
    }

    private static Item view(Todo todo, ZoneId zone) {
        var dueAt = todo.dueAt == null ? null : UserTime.fromUtc(todo.dueAt, zone);
        return new Item(todo.id, todo.title, todo.description, dueAt, todo.priority.name(), todo.completed,
                todo.completedAt);
    }

    public record Item(long id, String title, String description, LocalDateTime dueAt, String priority,
                       boolean completed, Instant completedAt) {
    }
}
