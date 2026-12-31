package com.turkerozturk.dtt.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TripTimeline {
    private final NamedParameterJdbcTemplate db;
    private static final int DAYS = 14, BATCH = 30;

    public record Topic(long id, String title, String category, String latest) {}
    public record Suggestions(List<Topic> topics, boolean more) {}
    public record Source(long id, long topic, String title, String day, int status, long seconds) {}
    public record Card(Source source, TripJournal.Stop stop, boolean other) {
        String time() {
            if (!stop.stamp().isEmpty()) return stop.stamp().substring(11);
            return stop.point() == null ? "~" : stop.point().time();
        }
    }
    public record Page(List<Card> cards, int points, int files, int entries, boolean more, String first, String last) {}

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static String fold(String text) {
        return MARKS.matcher(Normalizer.normalize(text.toLowerCase(Locale.ROOT),Normalizer.Form.NFD))
                .replaceAll("").replace('ı','i');
    }

    private static LocalDate day(long time, ZoneId zone) {
        return Instant.ofEpochMilli(time).atZone(zone).toLocalDate();
    }

    // Return a bounded list of topics, never the contents of their entries.
    public Suggestions search(String query, int page, ZoneId zone) {
        var words = fold(query.strip()).split("\\s+");
        return db.query("""
                SELECT t.id,t.name,coalesce(c.name,''),max(e.date_millis_ymd) latest
                FROM entries e JOIN topics t ON t.id=e.topic_id
                LEFT JOIN categories c ON c.id=t.category_id
                GROUP BY t.id ORDER BY latest DESC,t.name COLLATE NOCASE,t.id
                """,Map.of(), rs -> {
            var options = new ArrayList<Topic>();
            long skip = (long) page*BATCH;
            while (rs.next()) {
                String date = rs.getObject(4)==null ? "" : day(rs.getLong(4),zone).toString();
                String label = fold(rs.getString(2)+" "+rs.getString(3)+" #"+rs.getLong(1));
                if (!Arrays.stream(words).allMatch(label::contains)) continue;
                if (skip-- > 0) continue;
                if (options.size()==BATCH) return new Suggestions(options,true);
                options.add(new Topic(rs.getLong(1),rs.getString(2),rs.getString(3),date));
            }
            return new Suggestions(options,false);
        });
    }

    public LocalDate latest(ZoneId zone) {
        Long latest = db.queryForObject("""
                SELECT max(e.date_millis_ymd) FROM entries e LEFT JOIN notes n ON n.entry_id=e.id
                WHERE n.content LIKE '%gpscoordinates:%'
                   OR n.content GLOB '*[0-9][0-9][0-9][0-9]-??-?? ??:??:??*'
                   OR EXISTS (SELECT 1 FROM attachments a WHERE a.owner_kind='entry' AND a.owner_id=e.id
                       AND (a.mime_type LIKE 'image/%' OR a.mime_type LIKE 'audio/%'))
                """,Map.of(),Long.class);
        return latest==null ? LocalDate.now(zone) : day(latest,zone);
    }

    public Optional<Source> source(long entry, ZoneId zone) {
        return db.query("""
                SELECT e.id,t.id,t.name,e.date_millis_ymd,e.status,e.duration_seconds
                FROM entries e JOIN topics t ON t.id=e.topic_id WHERE e.id=:entry
                """,Map.of("entry",entry),(rs,i) -> source(rs,zone)).stream().findFirst();
    }

    public Optional<String> title(long topic) {
        return db.query("SELECT name FROM topics WHERE id=:id",Map.of("id",topic),
                (rs,i) -> rs.getString(1)).stream().findFirst();
    }

    private static Source source(java.sql.ResultSet rs, ZoneId zone) throws java.sql.SQLException {
        return new Source(rs.getLong(1),rs.getLong(2),rs.getString(3),
                rs.getObject(4)==null ? "" : day(rs.getLong(4),zone).toString(),rs.getInt(5),rs.getLong(6));
    }

    public Page read(Long entry, Long topic, LocalDate from, LocalDate to, List<String> tags, int page, ZoneId zone) {
        var params = new MapSqlParameterSource();
        String table = " FROM entries e JOIN topics t ON t.id=e.topic_id ";
        var filter = new StringBuilder(" WHERE 1=1 ");
        boolean more = false;
        if (entry != null) {
            filter.append(" AND e.id=:entry");
            params.addValue("entry",entry);
        } else {
            if (topic != null) {
                filter.append(" AND t.id=:topic");
                params.addValue("topic",topic);
            }
            if (from != null) {
                filter.append(" AND e.date_millis_ymd>=:start");
                params.addValue("start",from.atStartOfDay(zone).toInstant().toEpochMilli());
            }
            if (to != null) {
                filter.append(" AND e.date_millis_ymd<:end");
                params.addValue("end",to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
            }
            TopicTagService.appendTopicFilter(filter,params,tags,List.of());
            // DTT stores the same local midnight for every entry on a day. Page whole
            // dates so events from different topics can be interleaved before display.
            var dates = db.queryForList("SELECT DISTINCT e.date_millis_ymd"+table+filter+
                    " AND e.date_millis_ymd IS NOT NULL ORDER BY 1 LIMIT :limit OFFSET :skip",
                    params.addValue("limit",DAYS+1).addValue("skip",(long)page*DAYS),Long.class);
            if (dates.isEmpty()) return new Page(List.of(),0,0,0,false,"","");
            more = dates.size()>DAYS;
            filter.append(" AND e.date_millis_ymd IN (:dates)");
            params.addValue("dates",dates.subList(0,Math.min(DAYS,dates.size())));
        }
        var notes = new LinkedHashMap<Source,String>();
        db.query("SELECT e.id,t.id,t.name,e.date_millis_ymd,e.status,e.duration_seconds,n.content"+
                table+" LEFT JOIN notes n ON n.entry_id=e.id "+filter+" ORDER BY e.date_millis_ymd,e.id",
                params,rs -> { notes.put(source(rs,zone),rs.getString(7)); });
        Map<Long,List<TripJournal.Media>> media = new HashMap<>();
        if (!notes.isEmpty()) {
            String ids = notes.keySet().stream().map(Source::id).toList().toString();
            db.query("""
                    SELECT owner_id,id,filename,mime_type FROM attachments
                    WHERE owner_kind='entry' AND owner_id IN (SELECT value FROM json_each(:ids)) ORDER BY id
                    """,Map.of("ids",ids),rs -> {
                media.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                        .add(new TripJournal.Media(rs.getLong(2),rs.getString(3),rs.getString(4),false));
            });
        }
        List<Card> cards = new ArrayList<>();
        int points=0, files=0;
        for (var row : notes.entrySet()) {
            var owner = row.getKey();
            var attachments = media.getOrDefault(owner.id(),List.of());
            // Match within the original entry before combining days and topics.
            var journal = TripJournal.read(row.getValue(),attachments,zone);
            points += journal.pointCount();
            files += attachments.size();
            for (var stop : journal.stops()) cards.add(new Card(owner,stop,false));
            if (!journal.other().isEmpty() || journal.stops().isEmpty())
                cards.add(new Card(owner,new TripJournal.Stop("","",null,journal.other()),!journal.other().isEmpty()));
        }
        if (entry==null) cards.sort(Comparator.comparing((Card c) -> c.source.day()).thenComparing(Card::time));
        return new Page(cards,points,files,notes.size(),more,cards.isEmpty()?"":cards.get(0).source.day(),
                cards.isEmpty()?"":cards.get(cards.size()-1).source.day());
    }
}
