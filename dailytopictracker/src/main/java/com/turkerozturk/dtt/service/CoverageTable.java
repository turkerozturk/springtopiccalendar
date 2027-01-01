package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CoverageTable {
    private final JdbcTemplate db;
    private final TopicTagService tags;

    public record Category(long id, String groupName, String name) {}
    public record Row(Long entryId, Long topicId, String topic, Long categoryId, List<String> tags,
                      String start, String end, long seconds, Long startMs, Long endMs, boolean point, boolean device, String synced) {}
    private record Entry(long id, long topicId, String name, Long categoryId, Long serverTime, Long deviceTime) {
        Long inserted() { return deviceTime != null ? deviceTime : serverTime; }
    }

    public List<Category> categories() {
        return db.query("""
                SELECT c.id, coalesce(g.name,''), c.name FROM categories c
                LEFT JOIN category_groups g ON g.id=c.category_group_number
                ORDER BY g.name COLLATE NOCASE, c.name COLLATE NOCASE, c.id
                """, (rs,i) -> new Category(rs.getLong(1),rs.getString(2),rs.getString(3)));
    }

    // Change just the category. An old tab cannot overwrite a concurrent move or an entry reassignment.
    public boolean move(long entry, long topic, Long original, long category) {
        return db.update("""
                UPDATE topics SET category_id=? WHERE id=? AND category_id IS ?
                AND EXISTS (SELECT 1 FROM categories WHERE id=?)
                AND EXISTS (SELECT 1 FROM entries WHERE id=? AND topic_id=?)
                """, category, topic, original, category, entry, topic) == 1;
    }

    // Enrich only the web table. Point events never participate in gap/overlap calculations.
    public List<Row> rows(LocalDate date, DayBoundary day, TimeCoverage.Day coverage) {
        var ids = coverage.rows().stream().map(TimeCoverage.Row::entryId).filter(Objects::nonNull).distinct().toList();
        long start = day.start(date), end = day.start(date.plusDays(1));
        var entries = db.query("""
                WITH selected(id, point) AS (
                    SELECT value, 0 FROM json_each(?)
                    UNION ALL
                    SELECT e.id, 1 FROM entries e
                    WHERE e.date_millis_ymd >= ? AND e.date_millis_ymd < ?
                      AND coalesce(e.duration_seconds,0)=0
                      AND NOT EXISTS (SELECT 1 FROM entry_time_intervals i WHERE i.entry_id=e.id)
                )
                SELECT e.id, t.id, t.name, t.category_id, CASE WHEN s.point=1 THEN
                    (SELECT a.occurred_at_ms FROM entries_audit a WHERE a.entry_id=e.id
                     AND a.operation='INSERT' AND a.subject='ENTRY' ORDER BY a.id DESC LIMIT 1)
                    END, e.device_created_at_ms
                FROM selected s JOIN entries e ON e.id=s.id JOIN topics t ON t.id=e.topic_id
                ORDER BY e.id
                """, (rs,i) -> new Entry(rs.getLong(1),rs.getLong(2),rs.getString(3),
                rs.getObject(4)==null ? null : rs.getLong(4),rs.getObject(5)==null ? null : rs.getLong(5),
                rs.getObject(6)==null ? null : rs.getLong(6)),
                ids.toString(), date.atStartOfDay(day.zone()).toInstant().toEpochMilli(),
                date.plusDays(1).atStartOfDay(day.zone()).toInstant().toEpochMilli());

        var byId = new LinkedHashMap<Long,Entry>();
        entries.forEach(e -> byId.put(e.id(),e));
        var assigned = tags.tagsForTopics(entries.stream().map(Entry::topicId).distinct().toList());
        var table = new ArrayList<Row>();
        for (var row : coverage.rows()) {
            Entry e = byId.get(row.entryId());
            table.add(new Row(row.entryId(),e==null ? null : e.topicId(),row.topic(),e==null ? null : e.categoryId(),
                    e==null ? List.of() : assigned.getOrDefault(e.topicId(), List.of()),
                    row.start(),row.end(),row.seconds(),row.startMs(),row.endMs(),false,false,null));
        }
        ids.forEach(byId::remove);
        var time = DateTimeFormatter.ofPattern(end-start==86400000L ? "HH:mm:ss" : "HH:mm:ss XXX",Locale.ROOT)
                .withZone(day.zone());
        var full = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",Locale.ROOT).withZone(day.zone());
        // Offline sync and backdated inserts can happen outside the selected timer day.
        // Keep those on the assigned date, with their actual stamp and no invented chart position.
        var points = byId.values().stream()
                .sorted(Comparator.comparing(Entry::inserted,Comparator.nullsLast(Comparator.naturalOrder()))).toList();
        for (Entry e : points) {
            Long ms = e.inserted();
            boolean onBar = ms!=null && ms>=start && ms<end;
            String label = ms==null ? null : (onBar ? time : full).format(Instant.ofEpochMilli(ms));
            table.add(new Row(e.id(),e.topicId(),e.name(),e.categoryId(),assigned.getOrDefault(e.topicId(),List.of()),
                    label,null,0,onBar ? ms : null,null,true,e.deviceTime()!=null,
                    e.deviceTime()!=null && e.serverTime()!=null ? full.format(Instant.ofEpochMilli(e.serverTime())) : null));
        }
        table.sort(Comparator.comparing(Row::startMs,Comparator.nullsLast(Comparator.naturalOrder())));
        return table;
    }
}
