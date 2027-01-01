package com.turkerozturk.dtt.mobile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turkerozturk.dtt.attachments.AttachmentOwner;
import com.turkerozturk.dtt.attachments.AttachmentStorage;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.service.EntryService;
import com.turkerozturk.dtt.service.IdleClock;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import static org.springframework.http.HttpStatus.*;

@Service
@RequiredArgsConstructor
public class MobileSync {
    private final JdbcTemplate db;
    private final AppTimeZoneProvider zone;
    private final TopicService topics;
    private final EntryService entries;
    private final EntryRepository repository;
    private final AttachmentStorage files;
    private final ObjectMapper json;
    private final IdleClock idle;

    public enum Kind { ADD, SET, DELETE, FILE, FOOD, VISIT, APPEND }

    @Transactional(readOnly = true)
    public Map<String, com.turkerozturk.dtt.helper.ContextTopic.Place> places() {
        var places = new LinkedHashMap<String, com.turkerozturk.dtt.helper.ContextTopic.Place>();
        db.query("SELECT id,description FROM topics WHERE ltrim(description) LIKE '#place%'", row -> {
            var place = com.turkerozturk.dtt.helper.ContextTopic.place(row.getString(2));
            if (place != null) places.put(row.getString(1), place);
        });
        return places;
    }
    public record Change(String operation, long topicId, LocalDate date, String revision, Kind kind,
                         Integer status, String note, Long seconds, Long start, String filename) {}
    public record Item(long topicId, long id, int status, String note, long seconds, long count,
                       int attachments, String revision,
                       @com.fasterxml.jackson.annotation.JsonRawValue String intervals) {}
    public record Reply(boolean applied, String revision, Item current, boolean overlap) {
        public Reply(boolean applied, String revision, Item current) { this(applied, revision, current, false); }
    }

    @Transactional(readOnly = true)
    public Map<String, MobileFood> foods() {
        var foods = new LinkedHashMap<String, MobileFood>();
        db.query("SELECT id,description FROM topics WHERE description LIKE '#food%'", row -> {
            var description = row.getString(2);
            if (MobileFood.marked(description)) foods.put(row.getString(1), MobileFood.read(description));
        });
        return foods;
    }

    // The bundled Twemoji keys are single Unicode code points. Send text only, no asset paths or SVGs.
    @Transactional(readOnly = true)
    public Map<String, String> topicEmoji() {
        var emoji = new LinkedHashMap<String, String>();
        db.query("SELECT id,icon_key FROM topics WHERE icon_key LIKE 'twemoji:%'", row -> {
            String key = row.getString(2);
            if (key.matches("twemoji:(1f[0-9a-f]{3}|2[367][0-9a-f]{2})")) {
                emoji.put(row.getString(1), Character.toString(Integer.parseInt(key.substring(8), 16)));
            }
        });
        return emoji;
    }

    public String identity() {
        return db.queryForObject("SELECT database_id FROM mobile_identity WHERE id=1", String.class);
    }

    public void checkIdentity(String expected) {
        if (!identity().equals(expected)) throw error(PRECONDITION_FAILED);
    }

    private static ResponseStatusException error(HttpStatus status) {
        return new ResponseStatusException(status);
    }

    private long midnight(LocalDate day) {
        if (day == null || day.getYear() < 1 || day.getYear() > 9999) throw error(BAD_REQUEST);
        return day.atStartOfDay(zone.getZoneId()).toInstant().toEpochMilli();
    }

    private String hash(Object value, byte[] file) {
        try {
            return digest(json.writeValueAsBytes(value), file);
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    static String digest(byte[] value, byte[] file) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(value);
            if (file != null) digest.update(file);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Transactional(readOnly = true)
    public List<Item> day(LocalDate day) { return select(day, null); }

    private List<Item> select(LocalDate day, Long topicId) {
        long from = midnight(day);
        long until = day.plusDays(1).atStartOfDay(zone.getZoneId()).toInstant().toEpochMilli();
        return db.query("""
                SELECT e.topic_id,e.id,coalesce(e.status,0),coalesce(n.content,''),e.duration_seconds,e.duration_count,
                    (SELECT count(*) FROM attachments WHERE owner_kind='entry' AND owner_id=e.id),
                    (SELECT group_concat(storage_key) FROM attachments WHERE owner_kind='entry' AND owner_id=e.id),
                    (SELECT max(id) FROM entries_audit WHERE entry_id=e.id),
                    (SELECT max(id) FROM entry_time_intervals WHERE entry_id=e.id),
                    (SELECT json_group_array(json_array(CAST(started_at AS INTEGER),CAST(ended_at AS INTEGER)))
                     FROM entry_time_intervals WHERE entry_id=e.id)
                FROM entries e LEFT JOIN notes n ON e.id=n.entry_id
                WHERE e.date_millis_ymd >= ? AND e.date_millis_ymd < ?
                AND (? IS NULL OR e.topic_id=?) ORDER BY e.topic_id, e.id
                """, (rs, n) -> {
            String revision = hash(new Object[]{rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4),
                    rs.getObject(5), rs.getLong(6), rs.getString(8), rs.getObject(9), rs.getObject(10)}, null);
            return new Item(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4), rs.getLong(5),
                    rs.getLong(6), rs.getInt(7), revision, rs.getString(11));
        }, from, until, topicId, topicId);
    }

    public record FoodMove(LocalDate date, long source, long target, String revision) {}

    /** Keep the entry ID, note, snapshot, files, intervals and links together. */
    @Transactional
    public Item moveFood(String database, FoodMove move) {
        if (move == null || move.source() <= 0 || move.target() <= 0 || move.source() == move.target()
                || move.date() == null || move.date().isAfter(LocalDate.now(zone.getZoneId())))
            throw error(BAD_REQUEST);
        if (db.update("UPDATE mobile_identity SET id=id WHERE database_id=?", database) != 1)
            throw error(PRECONDITION_FAILED);
        var foods = db.queryForList("SELECT description FROM topics WHERE id IN (?,?)",
                String.class, move.source(), move.target());
        if (foods.size() != 2 || !foods.stream().allMatch(MobileFood::marked)) throw error(CONFLICT);
        var source = select(move.date(), move.source());
        if (source.size() != 1 || !source.get(0).revision().equals(move.revision())
                || !select(move.date(), move.target()).isEmpty()) throw error(CONFLICT);
        long id = source.get(0).id();
        checkTimer(id);
        if (db.update("UPDATE entries SET topic_id=? WHERE id=? AND topic_id=?", move.target(), id, move.source()) != 1)
            throw error(CONFLICT);
        topics.updateTopicStatus(move.source());
        topics.updateTopicStatus(move.target());
        return select(move.date(), move.target()).get(0);
    }

    private Item current(Change change) {
        var values = select(change.date(), change.topicId());
        if (values.size() > 1) throw error(CONFLICT);
        return values.isEmpty() ? new Item(change.topicId(), 0, 0, "", 0, 0, 0, "new", "[]") : values.get(0);
    }

    @Transactional(rollbackFor = IOException.class)
    public Reply apply(String database, Change c, byte[] file) throws IOException {
        return apply(database, c, file, false);
    }

    @Transactional(rollbackFor = IOException.class)
    public Reply apply(String database, Change c, byte[] file, boolean checkOverlap) throws IOException {
        return apply(database, c, file, checkOverlap, null);
    }

    @Transactional(rollbackFor = IOException.class)
    public Reply apply(String database, Change c, byte[] file, boolean checkOverlap, Long end) throws IOException {
        return apply(database, c, file, checkOverlap, end, false);
    }

    @Transactional(rollbackFor = IOException.class)
    public Reply apply(String database, Change c, byte[] file, boolean checkOverlap, Long end,
                       boolean sharedIdle) throws IOException {
        return apply(database, c, file, checkOverlap, end, sharedIdle, null);
    }

    @Transactional(rollbackFor = IOException.class)
    public Reply apply(String database, Change c, byte[] file, boolean checkOverlap, Long end,
                       boolean sharedIdle, Long createdAt) throws IOException {
        if (c == null || c.operation() == null || !c.operation().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                || c.topicId() <= 0 || c.revision() == null || c.kind() == null
                || (file != null) != (c.kind() == Kind.FILE)) throw error(BAD_REQUEST);
        long start = midnight(c.date());
        if (c.date().isAfter(LocalDate.now(zone.getZoneId()))) throw error(BAD_REQUEST);
        if (end != null && c.kind() != Kind.ADD) throw error(BAD_REQUEST);
        // Retain v1 fingerprints for ordinary intervals and for phones retrying an older operation.
        String fingerprint = hash(end == null ? c : new Object[]{c, end}, file);
        long intervalEnd = 0;
        // Acquire SQLite's writer lock before reading either the revision or the receipt.
        if (db.update("UPDATE mobile_identity SET id=id WHERE database_id=?", database) != 1) {
            throw error(PRECONDITION_FAILED);
        }
        var previous = db.query("SELECT fingerprint,revision FROM mobile_receipts WHERE operation_id=?",
                (row, i) -> {
                    if (!fingerprint.equals(row.getString(1))) throw error(CONFLICT);
                    return row.getString(2);
                }, c.operation());
        Item old = current(c);
        if (!previous.isEmpty()) return new Reply(true, previous.get(0), old);
        if (db.queryForObject("SELECT count(*) FROM topics WHERE id=?", Integer.class, c.topicId()) == 0) {
            throw error(NOT_FOUND);
        }
        boolean stale = !old.revision().equals(c.revision());
        // A receipt wins over this check: a retry of the same operation is not a second interval.
        // Explicit approval is valid only for the exact entry revision shown to the user.
        if (c.kind() == Kind.ADD) {
            long until = c.date().plusDays(1).atStartOfDay(zone.getZoneId()).toInstant().toEpochMilli();
            if (c.seconds() == null || c.seconds() < 1 || c.seconds() > (until - start) / 1000
                    || c.start() == null || c.start() < start || c.start() >= until
                    || old.seconds() > Long.MAX_VALUE - c.seconds() || old.count() == Long.MAX_VALUE) {
                throw error(BAD_REQUEST);
            }
            // A transferred clock may straddle midnight at a fractional second. Only slices
            // touching midnight can differ from their whole-second credit, by less than 1 s.
            long calculated = c.start() + c.seconds() * 1000;
            intervalEnd = end == null ? calculated : end;
            if (intervalEnd <= c.start() || intervalEnd > until ||
                    (intervalEnd != calculated && ((c.start() != start && intervalEnd != until)
                            || Math.abs(intervalEnd - calculated) >= 1000))) throw error(BAD_REQUEST);
            if ((stale || checkOverlap) && old.id() > 0 && Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM entry_time_intervals
                        WHERE entry_id=? AND started_at < ? AND ended_at > ?)
                    """, Boolean.class, old.id(), intervalEnd, c.start()))) {
                return new Reply(false, old.revision(), old, true);
            }
        }
        if (stale) return new Reply(false, old.revision(), old);
        if (sharedIdle && c.kind() == Kind.ADD && !idle.creditMobile(c.start(), intervalEnd, checkOverlap)) {
            return new Reply(false, old.revision(), old, true);
        }
        String note = c.note();
        if (c.kind() == Kind.APPEND) {
            if (note == null || note.isBlank() || c.seconds() != null || c.start() != null ||
                    c.filename() != null || c.status() != null) throw error(BAD_REQUEST);
            String before = old.note();
            if (before != null && !before.isEmpty()) note = before + (before.endsWith("\n") ? "" : "\n") + note;
            if (note.length() > 65536) throw error(BAD_REQUEST);
        }
        if (c.kind() == Kind.VISIT) {
            if (note == null || note.isBlank() || note.length() > 2048 || c.seconds() != null ||
                    c.start() != null || c.filename() != null || c.status() != null ||
                    !"place".equals(com.turkerozturk.dtt.helper.ContextTopic.kind(db.queryForObject(
                            "SELECT description FROM topics WHERE id=?", String.class, c.topicId()))))
                throw error(BAD_REQUEST);
            if (old.note() != null && !old.note().isEmpty()) note += "\n" + old.note();
            if (note.length() > 65536) throw error(BAD_REQUEST);
        }
        if (c.kind() == Kind.FOOD) {
            if (c.seconds() != null || c.start() != null || c.filename() != null || c.status() != null ||
                    !MobileFood.marked(db.queryForObject("SELECT description FROM topics WHERE id=?", String.class, c.topicId())))
                throw error(BAD_REQUEST);
            note = MobileFood.append(old.note(), note);
            if (note.length() > 65536) throw error(BAD_REQUEST);
        }
        if (c.kind() == Kind.DELETE) {
            if (old.id() != 0) {
                checkTimer(old.id());
                entries.deleteEntryById(old.id());
                repository.flush();
            }
        } else if (c.kind() == Kind.FILE) {
            if (old.id() == 0 || c.filename() == null || c.filename().isBlank() || c.filename().length() > 255
                    || file.length == 0) throw error(BAD_REQUEST);
            files.upload(AttachmentOwner.ENTRY, old.id(), c.filename(), null, file.length, new ByteArrayInputStream(file));
        } else {
            // Only the first accepted insert establishes the device time. Keep v1 receipts unchanged.
            Long stamp = createdAt != null && createdAt > 0 && createdAt <= System.currentTimeMillis() + 300_000L
                    ? createdAt : null;
            long id = old.id() != 0 ? old.id() : db.queryForObject("""
                    INSERT INTO entries(topic_id,date_millis_ymd,status,device_created_at_ms)
                    VALUES (?,?,0,?) RETURNING id
                    """, Long.class, c.topicId(), start, stamp);
            if (c.kind() == Kind.ADD) {
                db.update("UPDATE entries SET duration_seconds=?,duration_count=? WHERE id=?",
                        old.seconds() + c.seconds(), old.count() + 1, id);
                db.update("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at) VALUES (?,?,?)",
                        id, c.start(), intervalEnd);
            } else {
                if (c.kind() == Kind.VISIT || ((c.kind() == Kind.FOOD || c.kind() == Kind.APPEND) && old.id() == 0)) db.update("UPDATE entries SET status=1 WHERE id=?", id);
                if (c.status() != null) {
                    if (c.status() < 0 || c.status() > 2) throw error(BAD_REQUEST);
                    db.update("UPDATE entries SET status=? WHERE id=?", c.status(), id);
                }
                if (note != null) {
                    if (note.length() > 65536) throw error(BAD_REQUEST);
                    db.update("""
                            INSERT INTO notes(entry_id,content) VALUES (?,?)
                            ON CONFLICT(entry_id) DO UPDATE SET content=excluded.content
                            """, id, note);
                }
                if (c.seconds() != null) {
                    if (c.seconds() < 0 || c.seconds() > Integer.MAX_VALUE) throw error(BAD_REQUEST);
                    checkTimer(id);
                    db.update("UPDATE entries SET duration_seconds=? WHERE id=?", c.seconds(), id);
                }
            }
        }
        if (c.kind() != Kind.FILE) topics.updateTopicStatus(c.topicId());
        Item saved = current(c);
        db.update("INSERT INTO mobile_receipts(operation_id,fingerprint,revision) VALUES (?,?,?)",
                c.operation(), fingerprint, saved.revision());
        return new Reply(true, saved.revision(), saved);
    }

    private void checkTimer(long id) {
        if (db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM entry_stopwatches WHERE entry_id=?)
                    OR EXISTS (SELECT 1 FROM countdown_reservation WHERE entry_id=? AND expires_at>?)
                """, Boolean.class, id, id, System.currentTimeMillis())) throw error(LOCKED);
    }
}
