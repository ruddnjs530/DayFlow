package com.dayflow.journal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.dayflow.auth.DayFlowUserDetails;
import com.dayflow.common.error.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/journals")
class JournalController {

    private final JournalService journals;

    JournalController(JournalService journals) {
        this.journals = journals;
    }

    @GetMapping
    List<JournalService.Entry> list(@AuthenticationPrincipal DayFlowUserDetails user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return journals.list(user.id(), from, to);
    }

    @GetMapping("/{date}")
    JournalService.Entry get(@AuthenticationPrincipal DayFlowUserDetails user,
                             @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return journals.find(user.id(), date).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PutMapping("/{date}")
    JournalService.Entry save(@AuthenticationPrincipal DayFlowUserDetails user,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody SaveEntry request) {
        return journals.save(user.id(), date, request.content(), request.mood());
    }

    @ExceptionHandler(JournalService.JournalWriteDateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ApiError journalWriteDateInvalid() {
        return new ApiError("JOURNAL_WRITE_DATE_INVALID", "Only today's journal can be written or edited.", Instant.now());
    }

    record SaveEntry(@NotBlank @Size(max = 2000) String content, @Size(max = 30) String mood) {
    }
}
