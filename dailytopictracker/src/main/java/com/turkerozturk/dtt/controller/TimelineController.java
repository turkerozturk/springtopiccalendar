package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.mobile.MobileSync;
import com.turkerozturk.dtt.service.IdleClock;
import com.turkerozturk.dtt.service.TimelineEdits;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class TimelineController {
    private final TimelineEdits edits;
    private final MobileSync sync;
    private final IdleClock idle;

    @PostMapping("/reports/time/coverage/change")
    public Map<String,Boolean> browser(@RequestBody TimelineEdits.Change change) {
        edits.apply(change);
        return Map.of("saved",true);
    }

    @Transactional
    @PostMapping("/api/mobile/v1/coverage")
    public Map<String,Object> phone(@RequestHeader("X-DTT-Database") String database,
                                    @RequestBody TimelineEdits.Change change) {
        sync.checkIdentity(database);
        edits.apply(change);
        return Map.of("day",change.date().toString(),"entries",sync.day(change.date()),"idle",idle.snapshot());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> rejected(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message",
                error.getReason()==null ? "Could not apply this change." : error.getReason()));
    }
}
