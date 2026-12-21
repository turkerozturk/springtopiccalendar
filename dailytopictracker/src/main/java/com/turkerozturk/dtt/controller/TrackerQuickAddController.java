package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.TrackerQuickAddService;
import com.turkerozturk.dtt.service.IdleClock;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/entry-filter/quick-add")
@RequiredArgsConstructor
public class TrackerQuickAddController {
    private final TrackerQuickAddService quickAdd;

    @GetMapping
    public List<TrackerQuickAddService.Match> search(@RequestParam String q) {
        return quickAdd.search(q);
    }

    @GetMapping("/categories")
    public List<TrackerQuickAddService.CategoryChoice> categories() {
        return quickAdd.categories();
    }

    @GetMapping("/lists")
    public List<TrackerQuickAddService.ListChoice> lists() {
        return quickAdd.listChoices();
    }

    @PostMapping
    public TrackerQuickAddService.Result add(@RequestBody Selection selection) {
        return quickAdd.add(selection.topicId(), selection.name(), selection.categoryId(), selection.listId(), selection.idle());
    }

    public record Interval(Long topicId, String name, Long categoryId, LocalDate date, Long start, Long end) {}

    @PostMapping("/interval")
    public ResponseEntity<?> interval(@RequestBody Interval selection) {
        if (selection.start() == null || selection.end() == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "Choose a start and end time."));
        }
        try {
            return ResponseEntity.ok(quickAdd.addInterval(selection.topicId(), selection.name(), selection.categoryId(),
                    selection.date(), selection.start(), selection.end()));
        } catch (ResponseStatusException error) {
            return ResponseEntity.status(error.getStatusCode())
                    .body(Map.of("message", error.getReason() == null ? "Topic unavailable." : error.getReason()));
        }
    }

    @PostMapping("/repeat")
    public TrackerQuickAddService.Result repeat(@RequestBody Repeat selection) {
        return quickAdd.repeat(selection.topicId(), selection.listId(), selection.idle());
    }

    public record Repeat(long topicId, Long listId, IdleClock.Claim idle) {}

    @PostMapping("/split")
    public ResponseEntity<?> split(@RequestBody Split selection) {
        try {
            return ResponseEntity.ok(quickAdd.split(selection.idle(), selection.listId(), selection.allocations()));
        } catch (ResponseStatusException error) {
            return ResponseEntity.status(error.getStatusCode())
                    .body(Map.of("message", error.getReason() == null ? "A selected topic or list is unavailable." : error.getReason()));
        }
    }

    public record Split(IdleClock.Claim idle, Long listId, List<TrackerQuickAddService.Allocation> allocations) {}

    public record Selection(Long topicId, String name, Long categoryId, Long listId, IdleClock.Claim idle) {}
}
