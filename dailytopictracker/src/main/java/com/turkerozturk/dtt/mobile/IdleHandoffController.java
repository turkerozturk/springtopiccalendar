package com.turkerozturk.dtt.mobile;

import com.turkerozturk.dtt.service.IdleClock;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;

/** Browser writes use the session CSRF token. Mobile writes use the separate mobile bearer filter. */
@RestController
@RequiredArgsConstructor
public class IdleHandoffController {
    private final IdleHandoff handoff;

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Void> rejected(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).build();
    }

    @GetMapping("/entry-timers/idle/phones")
    public IdleHandoff.Directory phones() { return handoff.directory(); }

    @PostMapping("/entry-timers/idle/phones")
    public IdleHandoff.Status send(@RequestBody IdleHandoff.Send data) { return handoff.send(data); }

    @PostMapping("/entry-timers/idle/phones/resume")
    public IdleClock.Snapshot resume(@RequestBody IdleHandoff.Resume data) { return handoff.resume(data); }

    @GetMapping("/entry-timers/idle/phones/{ticket}")
    public IdleHandoff.Status status(@PathVariable UUID ticket) { return handoff.status(ticket); }

    @PostMapping("/api/mobile/v1/idle/contact")
    public IdleHandoff.Response contact(@RequestHeader("X-DTT-Database") String database,
                                        @RequestBody IdleHandoff.Contact data) {
        return handoff.contact(database, data);
    }

    @PostMapping("/api/mobile/v1/idle/publish")
    public IdleClock.Snapshot publish(@RequestHeader("X-DTT-Database") String database,
                                      @RequestBody IdleHandoff.Publish data) {
        return handoff.publish(database, data);
    }
}
