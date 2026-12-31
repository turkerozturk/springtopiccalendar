package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.service.TripJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;

@Controller
@RequiredArgsConstructor
public class TripController {
    private final JdbcTemplate db;
    private final AppTimeZoneProvider clock;

    public record Choice(long id, String title, String day) {}

    @GetMapping("/trips")
    public String trips(@RequestParam(required=false) Long entry, Model model) {
        var zone = clock.getZoneId();
        // Navigation only needs titles and dates. An explicit link also works for a plain note.
        var choices = db.query("""
                SELECT e.id, t.name, e.date_millis_ymd FROM entries e
                JOIN topics t ON t.id=e.topic_id
                LEFT JOIN notes n ON n.entry_id=e.id
                WHERE e.id=? OR n.content LIKE '%gpscoordinates:%'
                    OR n.content GLOB '*[0-9][0-9][0-9][0-9]-??-?? ??:??:??*'
                    OR EXISTS (SELECT 1 FROM attachments a WHERE a.owner_kind='entry' AND a.owner_id=e.id
                               AND (a.mime_type LIKE 'image/%' OR a.mime_type LIKE 'audio/%'))
                ORDER BY e.date_millis_ymd DESC,e.id DESC
                """, (rs,i) -> new Choice(rs.getLong(1),rs.getString(2),rs.getObject(3)==null ? "" :
                Instant.ofEpochMilli(rs.getLong(3)).atZone(zone).toLocalDate().toString()),entry);
        model.addAttribute("choices",choices);
        if (entry == null && choices.isEmpty()) return "entries/trips";
        Choice active = entry == null ? choices.get(0) :
                choices.stream().filter(c -> c.id()==entry).findFirst()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var note = db.queryForObject("""
                SELECT coalesce(n.content,'') FROM entries e LEFT JOIN notes n ON n.entry_id=e.id WHERE e.id=?
                """,String.class,active.id());
        var files = db.query("""
                SELECT id,filename,mime_type FROM attachments
                WHERE owner_kind='entry' AND owner_id=? ORDER BY id
                """, (rs,i) -> new TripJournal.Media(rs.getLong(1),rs.getString(2),rs.getString(3),false),active.id());
        model.addAttribute("active",active);
        model.addAttribute("journal",TripJournal.read(note,files,zone));
        model.addAttribute("fileCount",files.size());
        return "entries/trips";
    }
}
