package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.ContextTopic;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;

@Service
@RequiredArgsConstructor
public class EntryContexts {
    private final NamedParameterJdbcTemplate db;
    private final CategoryProfileService profiles;
    private final AppTimeZoneProvider zone;
    private static final int PAGE_SIZE = 15;
    private static final String VISIBLE = """
             c.is_archived = 0 AND (:profile IS NULL OR c.id IN
                 (SELECT category_id FROM category_profile_categories WHERE profile_id = :profile))
            """;

    public record Link(long id, String name, String category, String kind, String mapsUrl) {}
    public record Reference(long entryId, long topicId, String name, String kind, LocalDate date) {}
    public record History(List<Reference> items, int page, boolean more) {}

    // A note-only or status-only save has no authority to replace a selection made in another tab.
    public record Changes(List<Long> addPlaces, List<Long> addContacts, List<Long> removeContext) {
        public Changes {
            addPlaces = checked(addPlaces);
            addContacts = checked(addContacts);
            removeContext = checked(removeContext);
            Set<Long> ids = new HashSet<>(addPlaces);
            ids.addAll(addContacts);
            ids.addAll(removeContext);
            if (ids.size() != addPlaces.size() + addContacts.size() + removeContext.size())
                throw new ResponseStatusException(BAD_REQUEST, "Ambiguous context change");
        }

        private static List<Long> checked(List<Long> ids) {
            if (ids == null) return List.of();
            if (ids.size() > 250 || ids.stream().anyMatch(id -> id == null || id <= 0))
                throw new ResponseStatusException(BAD_REQUEST, "Invalid context topics");
            return ids.stream().distinct().toList();
        }

        public boolean empty() { return addPlaces.isEmpty() && addContacts.isEmpty() && removeContext.isEmpty(); }
    }

    private MapSqlParameterSource scope() {
        return new MapSqlParameterSource("profile", profiles.getActiveProfileId().orElse(null));
    }

    public List<Link> choices() {
        return choices(null);
    }

    private List<Link> choices(List<Long> ids) {
        String query = """
                SELECT t.id, t.name, c.name AS category, t.description
                FROM topics t JOIN categories c ON c.id=t.category_id
                WHERE trim(t.name) <> '' AND ltrim(t.description, ' ' || char(9)) LIKE '#%' AND
                """ + VISIBLE;
        var params = scope();
        if (ids != null) {
            query += " AND t.id IN (:ids)";
            params.addValue("ids", ids);
        }
        List<Link> result = new ArrayList<>();
        db.query(query + " ORDER BY t.name COLLATE NOCASE, t.id", params, row -> {
            String kind = ContextTopic.kind(row.getString("description"));
            if (kind != null) result.add(new Link(row.getLong("id"), row.getString("name"),
                    row.getString("category"), kind, null));
        });
        return result;
    }

    public List<Link> forEntry(Long entryId) {
        if (entryId == null) return List.of();
        return db.query("""
                SELECT t.id, t.name, c.name AS category, x.kind, t.description
                FROM entry_context_topics x JOIN topics t ON t.id=x.topic_id
                JOIN categories c ON c.id=t.category_id
                WHERE x.entry_id=:entry ORDER BY x.kind DESC, t.name COLLATE NOCASE, t.id
                """, Map.of("entry", entryId), (r, i) -> new Link(r.getLong("id"), r.getString("name"),
                r.getString("category"), r.getString("kind"),
                "place".equals(r.getString("kind")) ? ContextTopic.mapsUrl(r.getString("description")) : null));
    }

    public List<Link> additions(Changes changes) {
        var ids = new ArrayList<>(changes.addPlaces());
        ids.addAll(changes.addContacts());
        if (ids.isEmpty()) return List.of();
        var found = choices(ids);
        if (found.size() != ids.size() || found.stream().anyMatch(link ->
                "place".equals(link.kind()) != changes.addPlaces().contains(link.id())))
            throw new ResponseStatusException(CONFLICT, "A selected place or contact changed. Check the topic and profile.");
        return found;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(long entryId, Changes changes) {
        if (changes == null || changes.empty()) return;
        var links = additions(changes);
        if (!changes.removeContext().isEmpty()) {
            db.update("DELETE FROM entry_context_topics WHERE entry_id=:entry AND topic_id IN (:ids)",
                    Map.of("entry", entryId, "ids", changes.removeContext()));
        }
        for (var link : links) {
            db.update("""
                    INSERT INTO entry_context_topics(entry_id,topic_id,kind) VALUES (:entry,:topic,:kind)
                    ON CONFLICT(entry_id,topic_id) DO NOTHING
                    """, Map.of("entry", entryId, "topic", link.id(), "kind", link.kind()));
        }
    }

    public History history(long topicId, int page) {
        if (page < 0) throw new ResponseStatusException(BAD_REQUEST);
        var params = scope().addValue("topic", topicId).addValue("limit", PAGE_SIZE + 1)
                .addValue("offset", (long) page * PAGE_SIZE);
        var rows = db.query("""
                SELECT e.id, e.topic_id, t.name, x.kind, e.date_millis_ymd
                FROM entry_context_topics x JOIN entries e ON e.id=x.entry_id
                JOIN topics t ON t.id=e.topic_id JOIN categories c ON c.id=t.category_id
                WHERE x.topic_id=:topic AND
                """ + VISIBLE + " ORDER BY e.date_millis_ymd DESC, e.id DESC LIMIT :limit OFFSET :offset",
                params, (r, i) -> {
                    long time = r.getLong("date_millis_ymd");
                    LocalDate date = r.wasNull() ? null : Instant.ofEpochMilli(time).atZone(zone.getZoneId()).toLocalDate();
                    return new Reference(r.getLong("id"), r.getLong("topic_id"), r.getString("name"), r.getString("kind"), date);
                });
        return new History(rows.stream().limit(PAGE_SIZE).toList(), page, rows.size() > PAGE_SIZE);
    }
}
