package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;

@Controller
@RequiredArgsConstructor
public class EntryAuditController {
    private static final int PAGE_SIZE = 30;
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS VV");
    private final JdbcTemplate jdbc;
    private final AppTimeZoneProvider timeZone;

    @GetMapping("/entries/{id}/audit")
    public String entryAudit(@PathVariable long id, @RequestParam(required = false) Long before, Model model) {
        model.addAttribute("title", "Entry #" + id + " audit history");
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM entries WHERE id = ?)", Boolean.class, id))) {
            model.addAttribute("back", "/entries/edit/" + id);
        }
        return history("entry_id = ?", id, before, "/entries/" + id + "/audit", model);
    }

    @GetMapping("/topics/{id}/deleted-entries")
    public String deletedEntries(@PathVariable long id, @RequestParam(required = false) Long before, Model model) {
        var names = jdbc.queryForList("SELECT name FROM topics WHERE id = ?", String.class, id);
        model.addAttribute("title", "Deleted entries · " + (names.isEmpty() ? "Topic #" + id : names.get(0)));
        if (!names.isEmpty()) model.addAttribute("back", "/topics/" + id);
        model.addAttribute("deletedOnly", true);
        return history("before_topic_id = ? AND operation = 'DELETE'", id, before,
                "/topics/" + id + "/deleted-entries", model);
    }

    private String history(String filter, long id, Long before, String path, Model model) {
        var formatter = TIMESTAMP.withZone(timeZone.getZoneId());
        long newestId = before == null ? Long.MAX_VALUE : before <= 1 ? 0 : before - 1;
        var rows = jdbc.query("SELECT * FROM entries_audit WHERE " + filter
                        + " AND id <= ? ORDER BY id DESC LIMIT ?",
                (row, number) -> new Event(row.getLong("id"), row.getLong("entry_id"), row.getString("operation"),
                        row.getString("subject"), row.getString("username"),
                        formatter.format(Instant.ofEpochMilli(row.getLong("occurred_at_ms"))),
                        snapshot(row, "before"), snapshot(row, "after")),
                id, newestId, PAGE_SIZE + 1);
        model.addAttribute("events", rows.stream().limit(PAGE_SIZE).toList());
        if (rows.size() > PAGE_SIZE) {
            model.addAttribute("older", UriComponentsBuilder.fromPath(path)
                    .queryParam("before", rows.get(PAGE_SIZE - 1).id()).build().toUriString());
        }
        if (before != null) model.addAttribute("latest", path);
        return "entries/audit";
    }

    private Snapshot snapshot(ResultSet row, String side) throws SQLException {
        long topic = row.getLong(side + "_topic_id");
        if (row.wasNull()) return null;
        long dateMs = row.getLong(side + "_date_ms");
        String date = row.wasNull() ? null : Instant.ofEpochMilli(dateMs).atZone(timeZone.getZoneId()).toLocalDate().toString();
        int status = row.getInt(side + "_status");
        Integer savedStatus = row.wasNull() ? null : status;
        return new Snapshot(topic, row.getString(side + "_topic_name"), date, savedStatus, row.getString(side + "_note"));
    }

    public record Event(long id, long entryId, String operation, String subject, String username,
                        String occurredAt, Snapshot before, Snapshot after) {}
    public record Snapshot(long topicId, String topicName, String date, Integer status, String note) {
        public String statusLabel() {
            if (status == null) return "—";
            return switch (status) {
                case 0 -> "Not marked";
                case 1 -> "Done";
                case 2 -> "Warning";
                default -> status.toString();
            };
        }
    }
}
