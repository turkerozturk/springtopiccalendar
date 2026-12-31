package com.turkerozturk.dtt.imports;

import jakarta.persistence.EntityManager;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.commands.CommandCaptureService;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import static com.turkerozturk.dtt.imports.WhatsAppReader.*;

@Service
@RequiredArgsConstructor
public class WhatsAppImportService {
    private final JdbcTemplate db;
    private final EntityManager entityManager;
    private final CommandCaptureService commands;
    private final TopicService topics;
    private final AppTimeZoneProvider clock;

    public record Topic(long id,String name,String category,String last,String lastChat) {}
    public record Target(int index,Long topic,String name) {}
    public record Options(LocalDate from,LocalDate to,List<Target> targets) {}
    public record Row(int index,Long topic,String name,int added,int duplicates,int created,int appended,
                      String first,String last,List<LocalDate> full) {}
    public record Report(List<Row> rows) {}
    private record Day(long midnight,Long entry,Long noteId,String note) {}
    private record Work(Row row,List<Day> days) {}

    @Transactional(readOnly=true)
    public List<Topic> choices() {
        var zone = clock.getZoneId();
        return db.query("""
                SELECT t.id,t.name,c.name,max(e.date_millis_ymd),
                    max(CASE WHEN instr(n.content,'WhatsApp · ')>0 THEN e.date_millis_ymd END)
                FROM topics t LEFT JOIN categories c ON c.id=t.category_id
                LEFT JOIN entries e ON e.topic_id=t.id LEFT JOIN notes n ON n.entry_id=e.id
                WHERE t.name IS NOT NULL GROUP BY t.id ORDER BY t.name COLLATE NOCASE,t.id
                """,(rs,i) -> new Topic(rs.getLong(1),rs.getString(2),rs.getString(3),
                day((Number)rs.getObject(4),zone),day((Number)rs.getObject(5),zone)));
    }

    private static String day(Number ms,ZoneId zone) {
        return ms==null ? "" : Instant.ofEpochMilli(ms.longValue()).atZone(zone).toLocalDate().toString();
    }

    // APPEND notes from DTT Mobile use a timestamp and a quoted body. Compare complete
    // messages within one topic/day. Names of chat export files may change between phones.
    private static final Pattern STAMP_LINE = Pattern.compile("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d");
    private record Key(String stamp,String sender,String body) {}
    private static Map<Key,Integer> existing(String note,String label) {
        String prefix = "WhatsApp · "+label+" · ";
        Map<Key,Integer> counts = new HashMap<>();
        String[] lines = note.split("\\R",-1);
        for (int i=0; i+1<lines.length; i++) {
            if (!STAMP_LINE.matcher(lines[i]).matches() || !lines[i+1].startsWith("WhatsApp · ")) continue;
            int sep = lines[i+1].lastIndexOf(" · ");
            if (sep<11) continue;
            String sender = lines[i+1].substring(lines[i+1].startsWith(prefix) ? prefix.length() : sep+3);
            StringJoiner body = new StringJoiner("\n");
            int end=i+2;
            while (end<lines.length && lines[end].startsWith("│ ")) body.add(lines[end++].substring(2));
            counts.merge(new Key(lines[i],sender,body.toString().stripTrailing()),1,Integer::sum);
            i=end-1;
        }
        return counts;
    }

    @Transactional(readOnly=true)
    public Report preview(Batch batch,Options options) {
        return new Report(plan(batch,options).stream().map(Work::row).toList());
    }

    private List<Work> plan(Batch batch,Options options) {
        if (options==null || options.targets()==null || options.targets().isEmpty() ||
                options.targets().size()>batch.chats().size()) throw new Invalid("mapping");
        if (options.from()!=null && options.to()!=null && options.from().isAfter(options.to()))
            throw new Invalid("range");
        Map<Long,String> names = new HashMap<>();
        db.query("SELECT id,name FROM topics WHERE name IS NOT NULL",rs -> {
            names.put(rs.getLong(1),rs.getString(2));
        });
        Set<Integer> seen = new HashSet<>();
        Set<Long> ids = new HashSet<>();
        Set<String> newNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        List<Work> work = new ArrayList<>();
        for (Target t:options.targets()) {
            if (t==null || t.index()<0 || t.index()>=batch.chats().size() || !seen.add(t.index()))
                throw new Invalid("mapping");
            String name = t.name()==null ? "" : t.name().strip();
            if (t.topic()==null) {
                if (name.isEmpty() || name.length()>255 || name.matches("(?s).*[\\p{Cc}\\p{Zl}\\p{Zp}].*") ||
                        !newNames.add(name) || names.values().stream().anyMatch(n->n.strip().equalsIgnoreCase(name)))
                    throw new Invalid("mapping");
            } else if (!ids.add(t.topic()) || !names.containsKey(t.topic())) throw new Invalid("mapping");
            Chat chat = batch.chats().get(t.index());
            String target = t.topic()==null ? name : names.get(t.topic());
            String label = chat.name().isEmpty() ? target.replaceAll("\\R"," ") : chat.name();
            work.add(prepare(chat,t,options,label,target));
        }
        return work;
    }

    private Work prepare(Chat chat, Target t, Options options, String label, String target) {
        var zone = clock.getZoneId();
        var grouped = new TreeMap<LocalDate,List<Message>>();
        for (Message m:chat.messages()) {
            LocalDate date = m.at().toLocalDate();
            if ((options.from()==null || !date.isBefore(options.from())) &&
                    (options.to()==null || !date.isAfter(options.to())))
                grouped.computeIfAbsent(date,k->new ArrayList<>()).add(m);
        }
        List<Day> changes = new ArrayList<>();
        List<LocalDate> full = new ArrayList<>();
        int added=0, duplicates=0, created=0;
        String first="", last="";
        for (var group:grouped.entrySet()) {
            LocalDate date = group.getKey();
            long ms = date.atStartOfDay(zone).toInstant().toEpochMilli();
            var old = t.topic()==null ? null : db.query("""
                    SELECT e.id,n.id,coalesce(n.content,'') FROM entries e LEFT JOIN notes n ON n.entry_id=e.id
                    WHERE e.topic_id=? AND e.date_millis_ymd>=? AND e.date_millis_ymd<? ORDER BY e.date_millis_ymd
                    """,rs -> {
                        if (!rs.next()) return null;
                        Long noteId = rs.getObject(2)==null ? null : rs.getLong(2);
                        Day row = new Day(ms,rs.getLong(1),noteId,rs.getString(3));
                        if (rs.next()) throw new Invalid("ambiguous");
                        return row;
                    },t.topic(),ms,date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
            String before = old==null ? "" : old.note();
            var counted = existing(before,label);
            StringBuilder note = new StringBuilder(before);
            int fresh = 0;
            boolean overflow = false;
            for (Message m:group.getValue()) {
                Key key = new Key(m.at().format(STAMP),m.sender(),m.body().stripTrailing());
                int left = counted.getOrDefault(key,0);
                if (left>0) {
                    counted.put(key,left-1);
                    duplicates++;
                    continue;
                }
                fresh++;
                // Keep counting duplicates, but stop expanding a day that cannot be stored.
                if (overflow || m.body().length()>65536-note.length()) {
                    overflow = true;
                    continue;
                }
                if (!note.isEmpty()) note.append("\n\n");
                note.append(m.block(label));
                overflow = note.length()>65536;
            }
            if (fresh==0) continue;
            if (overflow) { full.add(date); continue; }
            changes.add(new Day(ms,old==null?null:old.entry(),old==null?null:old.noteId(),note.toString()));
            if (old==null) created++;
            added+=fresh;
            if (first.isEmpty()) first=date.toString();
            last=date.toString();
        }
        return new Work(new Row(t.index(),t.topic(),target,added,duplicates,created,changes.size()-created,
                first,last,full),changes);
    }

    @Transactional
    public Report apply(String database,Batch batch,Options options,Report expected) {
        // Serialize with the mobile writer before reading the latest notes. Reject a
        // changed preview instead of overwriting or creating a different set of entries.
        if (db.update("UPDATE mobile_identity SET id=id WHERE database_id=?",database)!=1)
            throw new Invalid("expired");
        List<Work> work = plan(batch,options);
        if (!new Report(work.stream().map(Work::row).toList()).equals(expected)) throw new Invalid("changed");
        List<Row> results = new ArrayList<>();
        for (Work w:work) {
            Row r = w.row();
            if (w.days().isEmpty()) { results.add(r); continue; }
            long topic = r.topic()==null ? commands.createUncategorizedTopic(r.name()) : r.topic();
            for (Day day:w.days()) {
                long id = day.entry()!=null ? day.entry() : db.queryForObject("""
                        INSERT INTO entries(topic_id,date_millis_ymd,status) VALUES (?,?,1) RETURNING id
                        """,Long.class,topic,day.midnight());
                // Write through Hibernate so imported messages are immediately searchable.
                if (day.noteId()==null) {
                    Note note = new Note(day.note());
                    note.setEntry(entityManager.getReference(Entry.class,id));
                    entityManager.persist(note);
                } else {
                    entityManager.find(Note.class,day.noteId()).setContent(day.note());
                }
            }
            topics.updateTopicStatus(topic);
            results.add(new Row(r.index(),topic,r.name(),r.added(),r.duplicates(),r.created(),r.appended(),
                    r.first(),r.last(),r.full()));
        }
        return new Report(results);
    }
}
