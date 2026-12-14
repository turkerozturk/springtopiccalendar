package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.service.EntryTimeCredits;
import com.turkerozturk.dtt.service.IdleClock;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZonedDateTime;

@Controller
@RequestMapping("/idle-history")
@RequiredArgsConstructor
public class IdleHistoryController {
    private static final int PAGE_SIZE = 50;
    private final JdbcTemplate jdbc;
    private final AppTimeZoneProvider clock;
    private final TimerDaySettings days;
    private final EntryTimeCredits credits;
    private final IdleClock idle;

    public record Interval(long id, ZonedDateTime start, ZonedDateTime end, long seconds) {}

    @GetMapping
    public String page(@RequestParam(required = false) Long before, Model model) {
        var zone = clock.getZoneId();
        var rows = jdbc.query("""
                SELECT id, started_at, ended_at FROM idle_time_history
                WHERE assigned_at IS NULL AND id < ? ORDER BY id DESC LIMIT ?
                """, (rs, i) -> {
            long start = rs.getLong(2), end = rs.getLong(3);
            return new Interval(rs.getLong(1), Instant.ofEpochMilli(start).atZone(zone),
                    Instant.ofEpochMilli(end).atZone(zone), (end - start) / 1000);
        }, before == null ? Long.MAX_VALUE : before, PAGE_SIZE + 1);
        model.addAttribute("intervals", rows.stream().limit(PAGE_SIZE).toList());
        model.addAttribute("before", before);
        if (rows.size() > PAGE_SIZE) model.addAttribute("older", rows.get(PAGE_SIZE - 1).id());
        return "entries/idle-history";
    }

    @PostMapping("/{id}/assign")
    @Transactional
    public String assign(@PathVariable long id, @RequestParam long topicId,
                         @RequestParam(required = false) Long before) {
        var claims = jdbc.query("""
                UPDATE idle_time_history SET assigned_topic_id=?, assigned_at=?
                WHERE id=? AND assigned_at IS NULL AND EXISTS (SELECT 1 FROM topics WHERE id=?)
                RETURNING started_at, ended_at
                """, (rs, i) -> new IdleClock.Claim(rs.getLong(1), rs.getLong(2)),
                topicId, System.currentTimeMillis(), id, topicId);
        if (claims.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "This idle interval was already assigned or the topic is unavailable.");
        var period = days.current();
        credits.creditDays(topicId, credits.idleParts(claims.get(0), period), period);
        idle.remember(topicId);
        return "redirect:/idle-history" + (before == null ? "" : "?before=" + before);
    }
}
