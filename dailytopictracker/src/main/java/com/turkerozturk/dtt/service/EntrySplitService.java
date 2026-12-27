package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.service.EntryTimeCredits.Interval;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class EntrySplitService {
    private final JdbcTemplate db;
    private final AppTimeZoneProvider clock;
    private final TrackerQuickAddService quickAdd;
    private final EntryTimeCredits credits;
    private final EntryTimeMove timers;
    private final TopicService topics;
    private final TopicTagService tags;
    private final EntryEventService events;

    public record Basis(long topicId, LocalDate date, Long durationSeconds, List<Interval> intervals) {}
    public record Source(Basis basis, String name, long categoryId, List<String> tags, String zone, boolean running) {}
    public record Choice(long id, String name, String category, List<String> common, boolean existing) {}
    public record Page(List<Choice> choices, boolean more) {}
    public record Part(Long topicId, String name, Long categoryId, Long seconds) {}
    public record Request(Basis basis, int window, long skip, List<Part> parts, boolean link, boolean done) {}
    public record Detail(long entryId, long topicId, String name, long seconds, boolean created) {}
    public record Result(long entryId, LocalDate date, Long durationSeconds, long durationCount,
                         List<Detail> details, List<EntryEventService.Event> relations) {}

    private record Header(long topicId, String name, long categoryId, LocalDate date, Long duration) {}

    private Header header(long id) {
        return db.query("""
                SELECT t.id, t.name, t.category_id, e.date_millis_ymd, e.duration_seconds
                FROM entries e JOIN topics t ON t.id=e.topic_id WHERE e.id=?
                """, (rs, i) -> {
            long time = rs.getLong(4);
            if (rs.wasNull()) throw invalid("Set a date on the source entry first.");
            long total = rs.getLong(5);
            Long duration = rs.wasNull() ? null : total;
            return new Header(rs.getLong(1), rs.getString(2), rs.getLong(3),
                    Instant.ofEpochMilli(time).atZone(clock.getZoneId()).toLocalDate(), duration);
        }, id).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Entry not found."));
    }

    private Basis basis(long id, Header entry) {
        var runs = db.query("""
                SELECT started_at, ended_at, parallel FROM entry_time_intervals WHERE entry_id=? ORDER BY started_at,ended_at,id
                """, (rs, i) -> new Interval(rs.getLong(1), rs.getLong(2), rs.getBoolean(3)), id);
        // Combine adjacent checkpoints. Keep breaks and independently credited overlapping spans intact.
        var compact = new ArrayList<Interval>();
        for (Interval run : runs) {
            int last = compact.size() - 1;
            if (last >= 0 && compact.get(last).end() == run.start() && compact.get(last).parallel() == run.parallel()) {
                compact.set(last, new Interval(compact.get(last).start(), run.end(), run.parallel()));
            } else compact.add(run);
        }
        return new Basis(entry.topicId(), entry.date(), entry.duration(), compact);
    }

    @Transactional(readOnly = true)
    public Source source(long id) {
        var entry = header(id);
        return new Source(basis(id, entry), entry.name(), entry.categoryId(), tags.tagsForTopic(entry.topicId()),
                clock.getZoneId().getId(), timers.active(id));
    }

    @Transactional(readOnly = true)
    public Page search(long id, String query, int page) {
        if (query.length() > 255 || page < 0) throw invalid("Check the topic search.");
        var entry = header(id);
        long start = entry.date().atStartOfDay(clock.getZoneId()).toInstant().toEpochMilli();
        long end = entry.date().plusDays(1).atStartOfDay(clock.getZoneId()).toInstant().toEpochMilli();
        String needle = CatalogText.fold(query.strip(), Locale.ROOT);
        record Ranked(Choice choice, int rank, boolean sameCategory, String folded) {}
        var matches = db.query("""
                WITH common AS (
                    SELECT other.topic_id, group_concat(other.tag, char(10)) AS shared_tags
                    FROM topic_tags own JOIN topic_tags other ON other.tag=own.tag
                    WHERE own.topic_id=? GROUP BY other.topic_id
                )
                SELECT t.id, t.name, c.name, common.shared_tags, c.id,
                       EXISTS(SELECT 1 FROM entries e WHERE e.topic_id=t.id AND e.date_millis_ymd>=? AND e.date_millis_ymd<?)
                FROM topics t JOIN categories c ON c.id=t.category_id LEFT JOIN common ON common.topic_id=t.id
                WHERE t.id<>? AND length(trim(t.name))>0
                """, (rs, row) -> {
            String shared = rs.getString(4);
            String folded = CatalogText.fold(rs.getString(2), Locale.ROOT);
            var choice = new Choice(rs.getLong(1), rs.getString(2), rs.getString(3),
                    shared == null ? List.of() : shared.lines().toList(), rs.getBoolean(6));
            return new Ranked(choice, CatalogText.rank(folded, needle), rs.getLong(5) == entry.categoryId(), folded);
        }, entry.topicId(), start, end, entry.topicId());
        int size = 12;
        var rows = matches.stream().filter(m -> m.rank() >= 0)
                .sorted(Comparator.comparingInt((Ranked m) -> m.rank() == 0 ? 0 : 1)
                        .thenComparingInt(m -> -m.choice().common().size())
                        .thenComparingInt(Ranked::rank).thenComparing(m -> !m.sameCategory())
                        .thenComparing(Ranked::folded).thenComparingLong(m -> m.choice().id()))
                .skip((long) page * size).limit(size + 1).map(Ranked::choice).toList();
        return new Page(rows.stream().limit(size).toList(), rows.size() > size);
    }

    @Transactional
    public Result split(long id, Request request) {
        if (request.basis() == null || request.parts() == null || request.parts().isEmpty()
                || request.parts().size() > 20 || request.parts().stream().anyMatch(p -> p == null || p.seconds() == null)) {
            throw invalid("Choose 1 to 20 detail topics and enter zero for an untimed entry.");
        }
        // Acquire SQLite's write lock before checking the preview or creating any topics.
        db.update("UPDATE entries SET duration_seconds=duration_seconds WHERE id=?", id);
        var entry = header(id);
        var current = basis(id, entry);
        if (!current.equals(request.basis())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The source changed. Reopen the split to review the latest time.");
        }
        long saved = entry.duration() == null ? 0 : entry.duration();
        var plan = EntrySplitPlan.create(saved, current.intervals(), request.window(), request.skip(),
                request.parts().stream().map(Part::seconds).toList());
        if (plan.moved() > 0) checkTimer(id, entry.name());
        var used = new HashSet<Long>();
        used.add(entry.topicId());
        var details = new ArrayList<Detail>();
        for (int i = 0; i < request.parts().size(); i++) {
            var part = request.parts().get(i);
            var topic = quickAdd.selectTopic(part.topicId(), part.name(), part.categoryId(), null);
            if (!used.add(topic.getId())) throw invalid("Use each detail topic once and exclude the source.");
            var target = credits.dayEntry(topic.getId(), entry.date(), clock.getZoneId(), request.done());
            if (part.seconds() > 0) {
                checkTimer(target.id(), topic.getName());
                credits.creditShare(target.id(), part.seconds(), plan.shares().get(i));
            }
            if (target.created()) topics.updateTopicStatus(topic.getId());
            details.add(new Detail(target.id(), topic.getId(), topic.getName(), part.seconds(), target.created()));
        }
        if (plan.moved() > 0) {
            db.update("UPDATE entries SET duration_seconds=? WHERE id=?", saved - plan.moved(), id);
            if (plan.shares().stream().anyMatch(share -> !share.isEmpty())) {
                db.update("DELETE FROM entry_time_intervals WHERE entry_id=?", id);
                credits.storeIntervals(id, plan.retained());
            }
        }
        if (request.link()) {
            events.applyManualLinks(id, entry.date(), details.stream().map(Detail::entryId).toList(), List.of());
        }
        var totals = credits.totals(id);
        return new Result(id, entry.date(), totals.durationSeconds(), totals.durationCount(), details, events.relatedToEntry(id));
    }

    private void checkTimer(long id, String name) {
        if (timers.active(id)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Stop the timer for \u201c" + name + "\u201d first.");
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
