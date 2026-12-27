package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.helper.CountdownSettings;
import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.service.EntryStopwatches;
import com.turkerozturk.dtt.service.IdleClock;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class EntryTimerController {
    private final EntryStopwatches stopwatches;
    private final IdleClock idleClock;
    private final TimerDaySettings days;

    @GetMapping("/entry-timers/idle")
    public ResponseEntity<IdleClock.State> idle() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(idleClock.state());
    }

    @PostMapping("/entry-timers/idle/reset")
    public ResponseEntity<IdleClock.State> resetIdle(@RequestParam long since) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(idleClock.reset(since));
    }

    @GetMapping("/session/write-token")
    public ResponseEntity<Map<String, String>> writeToken(CsrfToken csrf) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of(
                "header", csrf.getHeaderName(), "parameter", csrf.getParameterName(), "token", csrf.getToken()));
    }

    @GetMapping("/entry-timers")
    public ResponseEntity<List<EntryStopwatches.Running>> running() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(stopwatches.running());
    }

    @PostMapping("/entry-timers/stopwatch")
    public EntryStopwatches.Running start(@RequestBody Start request) {
        if (request.runId() == null || request.entryId() < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return stopwatches.start(request.entryId(), request.runId(), days.cutoff(), request.keepIdle(), request.parallel());
    }

    @DeleteMapping("/entry-timers/stopwatch/{runId}")
    public EntryStopwatches.Stopped stop(@PathVariable UUID runId) {
        return stopwatches.stop(runId);
    }

    @PostMapping("/entry-timers/countdown")
    public Map<String, Long> reserve(@RequestBody Countdown request) {
        if (request.runId() == null || request.seconds() < 1 || request.seconds() > CountdownSettings.MAX_SECONDS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return Map.of("deadline", stopwatches.reserveCountdown(request.runId(), request.seconds(), request.entryId(), request.keepIdle()));
    }

    @DeleteMapping("/entry-timers/countdown/{runId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void release(@PathVariable UUID runId) {
        stopwatches.releaseCountdown(runId);
    }

    public record Start(UUID runId, long entryId, boolean keepIdle, boolean parallel) {}
    public record Countdown(UUID runId, int seconds, Long entryId, boolean keepIdle) {}
}
