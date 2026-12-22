package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.EntrySplitService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/entries/{id}/split")
@RequiredArgsConstructor
public class EntrySplitController {
    private final EntrySplitService splits;

    @GetMapping
    public EntrySplitService.Source source(@PathVariable long id) {
        return splits.source(id);
    }

    @GetMapping("/topics")
    public EntrySplitService.Page topics(@PathVariable long id, @RequestParam(defaultValue = "") String q,
                                         @RequestParam(defaultValue = "0") int page) {
        return splits.search(id, q, page);
    }

    @PostMapping
    public EntrySplitService.Result split(@PathVariable long id, @RequestBody EntrySplitService.Request request) {
        return splits.split(id, request);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> problem(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message",
                error.getReason() == null ? "The selected topic or category is unavailable." : error.getReason()));
    }
}
