package com.dayflow.todo;

import java.time.LocalDate;
import java.util.List;

import com.dayflow.auth.DayFlowUserDetails;
import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/todos")
class TodoController {

    private final TodoService todos;

    TodoController(TodoService todos) {
        this.todos = todos;
    }

    @GetMapping
    List<TodoService.Item> list(@AuthenticationPrincipal DayFlowUserDetails user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Boolean completed) {
        return todos.list(user.id(), date, from, to, completed);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    TodoService.Item create(@AuthenticationPrincipal DayFlowUserDetails user, @Valid @RequestBody TodoRequests.CreateTodo request) {
        return todos.create(user.id(), request);
    }

    @PatchMapping("/{id}")
    TodoService.Item update(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id,
                            @Valid @RequestBody TodoRequests.UpdateTodo request) {
        return todos.update(user.id(), id, request);
    }

    @PatchMapping("/{id}/complete")
    TodoService.Item complete(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id,
                              @Valid @RequestBody TodoRequests.Completion request) {
        return todos.complete(user.id(), id, request.completed());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id) {
        todos.delete(user.id(), id);
    }
}
