package com.dayflow.habit;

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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/habits")
class HabitController {

    private final HabitService habits;

    HabitController(HabitService habits) {
        this.habits = habits;
    }

    @GetMapping
    List<HabitService.Item> list(@AuthenticationPrincipal DayFlowUserDetails user) {
        return habits.list(user.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    HabitService.Item create(@AuthenticationPrincipal DayFlowUserDetails user, @Valid @RequestBody HabitRequests.CreateHabit request) {
        return habits.create(user.id(), request.name(), request.description());
    }

    @PatchMapping("/{id}")
    HabitService.Item update(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id,
                             @Valid @RequestBody HabitRequests.UpdateHabit request) {
        return habits.update(user.id(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id) {
        habits.archive(user.id(), id);
    }

    @PutMapping("/{id}/checks/{date}")
    HabitService.Check check(@AuthenticationPrincipal DayFlowUserDetails user, @PathVariable long id,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody HabitRequests.Completion request) {
        return habits.setCheck(user.id(), id, date, request.completed());
    }

    @GetMapping("/stats")
    HabitService.Stats stats(@AuthenticationPrincipal DayFlowUserDetails user,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return habits.stats(user.id(), from, to);
    }
}
