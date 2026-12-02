package com.turkerozturk.dtt.service;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.Function;
import org.sqlite.SQLiteConnection;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class TopicTagManagementService {
    private static final int EXAMPLE_LIMIT = 50;
    private static final int PAGE_SIZE = 30;
    private static final String TOPIC_MATCH = "dtt_tag_topic_match";

    private final NamedParameterJdbcTemplate jdbc;
    private final TopicTagService tags;

    public TopicTagManagementService(NamedParameterJdbcTemplate jdbc, TopicTagService tags) {
        this.jdbc = jdbc;
        this.tags = tags;
    }

    @Transactional(readOnly = true)
    public Browse browse(String query, String tag, int page) {
        var needle = CatalogText.fold(query.strip(), Locale.ROOT);
        if (needle.isEmpty()) return browseTopics(tag, page, false);

        return jdbc.getJdbcOperations().execute((ConnectionCallback<Browse>) connection -> {
            var sqlite = connection.unwrap(SQLiteConnection.class);
            Function.create(sqlite, TOPIC_MATCH, new Function() {
                @Override
                protected void xFunc() throws SQLException {
                    result(CatalogText.fold(value_text(0), Locale.ROOT).contains(needle) ? 1 : 0);
                }
            }, 1, Function.FLAG_DETERMINISTIC);
            try {
                return browseTopics(tag, page, true);
            } finally {
                Function.destroy(sqlite, TOPIC_MATCH, 1);
            }
        });
    }

    private Browse browseTopics(String tag, int page, boolean matchName) {
        var params = new MapSqlParameterSource("tag", tag);
        List<TagCount> counts = jdbc.query("""
                SELECT tag, COUNT(*) AS total FROM topic_tags
                GROUP BY tag ORDER BY tag COLLATE NOCASE, tag
                """, params, (row, i) -> new TagCount(row.getString(1), row.getLong(2)));
        String from = """
                FROM topics t JOIN categories c ON c.id = t.category_id
                WHERE (:tag IS NULL OR EXISTS (SELECT 1 FROM topic_tags tt WHERE tt.topic_id = t.id AND tt.tag = :tag))
                """ + (matchName ? " AND " + TOPIC_MATCH + "(t.name) = 1 " : "");
        long count = jdbc.queryForObject("SELECT COUNT(*) " + from, params, Long.class);
        int last = (int) Math.min(Integer.MAX_VALUE, Math.max(0, (count - 1) / PAGE_SIZE));
        int current = Math.min(Math.max(0, page), last);
        params.addValue("limit", PAGE_SIZE).addValue("offset", (long) current * PAGE_SIZE);
        var topics = jdbc.query("SELECT t.id, t.name, c.name " + from + """
                ORDER BY COALESCE(t.name, '') COLLATE NOCASE, t.id LIMIT :limit OFFSET :offset
                """, params, (row, i) -> new TopicTags(new Topic(row.getLong(1), displayName(row.getString(2), row.getLong(1)),
                row.getString(3)), List.of()));
        if (!topics.isEmpty()) {
            Map<Long, List<String>> byTopic = new HashMap<>();
            jdbc.query("SELECT topic_id, tag FROM topic_tags WHERE topic_id IN (:ids) ORDER BY tag COLLATE NOCASE, tag",
                    Map.of("ids", topics.stream().map(item -> item.topic().id()).toList()), row -> {
                        byTopic.computeIfAbsent(row.getLong(1), ignored -> new ArrayList<>()).add(row.getString(2));
                    });
            topics = topics.stream().map(item -> new TopicTags(item.topic(),
                    byTopic.getOrDefault(item.topic().id(), List.of()))).toList();
        }
        return new Browse(counts, topics, count, current, last);
    }

    public List<Option> categories() {
        return jdbc.query("""
                SELECT c.id, c.name, g.name FROM categories c LEFT JOIN category_groups g ON g.id = c.category_group_number
                ORDER BY g.name COLLATE NOCASE, c.name COLLATE NOCASE, c.id
                """, Map.of(), (row, i) -> new Option(row.getLong(1), row.getString(3) == null
                ? row.getString(2) : row.getString(3) + " / " + row.getString(2)));
    }

    public List<Option> groups() {
        return jdbc.query("SELECT id, name FROM category_groups ORDER BY name COLLATE NOCASE, id", Map.of(),
                (row, i) -> new Option(row.getLong(1), row.getString(2)));
    }

    public TopicTags topic(long id) {
        Topic topic = jdbc.query("""
                SELECT t.id, t.name, c.name FROM topics t JOIN categories c ON c.id = t.category_id WHERE t.id = :id
                """, Map.of("id", id), (row, i) -> new Topic(row.getLong(1),
                displayName(row.getString(2), row.getLong(1)), row.getString(3))).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic not found."));
        return new TopicTags(topic, tags.tagsForTopic(id));
    }

    public Request request(Operation operation, String lines, String destination, Long topicId,
                           List<Long> categories, List<Long> groups) {
        if ((lines != null && lines.length() > 32768) || (destination != null && destination.length() > 32768)) {
            throw badRequest("The tag input is too long.");
        }
        List<String> input = tags.parseTags(lines);
        List<String> replacement = tags.parseTags(destination);
        if (operation == Operation.REPLACE && topicId == null) throw badRequest("Choose one topic to replace its tags.");
        if (operation != Operation.REPLACE && input.isEmpty()) throw badRequest("Enter at least one tag.");
        if (operation == Operation.RENAME && (input.size() != 1 || replacement.size() != 1
                || input.get(0).equals(replacement.get(0)))) {
            throw badRequest("Enter one source tag and one different destination tag.");
        }
        if (topicId != null && (!categories.isEmpty() || !groups.isEmpty())) {
            throw badRequest("Choose one topic or a category scope.");
        }
        return new Request(operation, input, operation == Operation.RENAME ? replacement.get(0) : null,
                topicId, categories.stream().distinct().sorted().toList(), groups.stream().distinct().sorted().toList());
    }

    @Transactional(readOnly = true)
    public Preview preview(Request request) {
        return plan(request, false).preview();
    }

    @Transactional
    public int apply(Request request, String expectedFingerprint) {
        var plan = plan(request, true);
        if (!plan.preview().fingerprint().equals(expectedFingerprint)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The affected topics changed. Preview the operation again.");
        }
        jdbc.batchUpdate("DELETE FROM topic_tags WHERE topic_id = :id AND tag = :tag", parameters(plan.removals()));
        jdbc.batchUpdate("""
                INSERT INTO topic_tags (topic_id, tag) VALUES (:id, :tag)
                ON CONFLICT (topic_id, tag) DO NOTHING
                """, parameters(plan.additions()));
        return plan.preview().affected();
    }

    private Plan plan(Request request, boolean collectMutations) {
        var sql = new StringBuilder("""
                SELECT t.id, t.name, c.name AS category_name, c.id AS category_id,
                       c.category_group_number AS group_id, tt.tag
                FROM topics t JOIN categories c ON c.id = t.category_id
                LEFT JOIN topic_tags tt ON tt.topic_id = t.id
                WHERE 1=1
                """);
        var params = new MapSqlParameterSource();
        if (request.topicId() != null) {
            sql.append(" AND t.id = :topic");
            params.addValue("topic", request.topicId());
        } else if (!request.categoryIds().isEmpty() || !request.groupIds().isEmpty()) {
            var clauses = new ArrayList<String>(2);
            if (!request.categoryIds().isEmpty()) {
                clauses.add("c.id IN (:categories)");
                params.addValue("categories", request.categoryIds());
            }
            if (!request.groupIds().isEmpty()) {
                clauses.add("c.category_group_number IN (:groups)");
                params.addValue("groups", request.groupIds());
            }
            sql.append(" AND (").append(String.join(" OR ", clauses)).append(")");
        }
        if (request.operation() == Operation.RENAME || request.operation() == Operation.REMOVE) {
            sql.append(" AND EXISTS (SELECT 1 FROM topic_tags src WHERE src.topic_id = t.id AND src.tag IN (:source))");
            params.addValue("source", request.tags());
        }
        sql.append(" ORDER BY t.id, tt.tag");

        var changes = new Changes(collectMutations);
        jdbc.query(sql.toString(), params, rows -> {
            Topic current = null;
            var before = new LinkedHashSet<String>();
            long category = 0;
            long group = 0;
            while (rows.next()) {
                long id = rows.getLong("id");
                if (current == null || current.id() != id) {
                    if (current != null) changes.add(current, category, group, before, request);
                    current = new Topic(id, displayName(rows.getString("name"), id), rows.getString("category_name"));
                    category = rows.getLong("category_id");
                    group = rows.getLong("group_id");
                    before.clear();
                }
                String tag = rows.getString("tag");
                if (tag != null) before.add(tag);
            }
            if (current != null) changes.add(current, category, group, before, request);
            return null;
        });
        return changes.plan();
    }

    private static final class Changes {
        private final boolean collectMutations;
        private final List<Mutation> removals = new ArrayList<>();
        private final List<Mutation> additions = new ArrayList<>();
        private final List<Example> examples = new ArrayList<>();
        private final MessageDigest digest = sha256();
        private int affected;

        private Changes(boolean collectMutations) {
            this.collectMutations = collectMutations;
        }

        private void add(Topic topic, long category, long group, LinkedHashSet<String> before, Request request) {
            var after = new LinkedHashSet<>(before);
            switch (request.operation()) {
                case ADD -> after.addAll(request.tags());
                case REMOVE -> after.removeAll(request.tags());
                case RENAME -> {
                    if (after.remove(request.tags().get(0))) after.add(request.destination());
                }
                case REPLACE -> {
                    after.clear();
                    after.addAll(request.tags());
                }
            }
            if (before.equals(after)) return;
            affected++;
            hash(digest, Long.toString(topic.id()));
            hash(digest, Long.toString(category));
            hash(digest, Long.toString(group));
            hash(digest, topic.name());
            hash(digest, topic.category());
            hashTags(before);
            hashTags(after);
            if (collectMutations) {
                before.stream().filter(tag -> !after.contains(tag)).forEach(tag -> removals.add(new Mutation(topic.id(), tag)));
                after.stream().filter(tag -> !before.contains(tag)).forEach(tag -> additions.add(new Mutation(topic.id(), tag)));
            }
            if (examples.size() < EXAMPLE_LIMIT) {
                examples.add(new Example(topic, List.copyOf(before), List.copyOf(after)));
            }
        }

        private void hashTags(LinkedHashSet<String> tags) {
            hash(digest, Integer.toString(tags.size()));
            tags.forEach(tag -> hash(digest, tag));
        }

        private Plan plan() {
            return new Plan(new Preview(affected, List.copyOf(examples), HexFormat.of().formatHex(digest.digest())),
                    removals, additions);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void hash(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
        digest.update(bytes);
    }

    private static MapSqlParameterSource[] parameters(List<Mutation> mutations) {
        return mutations.stream().map(item -> new MapSqlParameterSource("id", item.topicId()).addValue("tag", item.tag()))
                .toArray(MapSqlParameterSource[]::new);
    }

    private static String displayName(String name, long id) {
        return name == null || name.isBlank() ? "Topic #" + id : name;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public enum Operation { ADD, REMOVE, RENAME, REPLACE }
    public record Request(Operation operation, List<String> tags, String destination, Long topicId,
                          List<Long> categoryIds, List<Long> groupIds) {}
    public record Topic(long id, String name, String category) {}
    public record Option(long id, String name) {}
    public record TagCount(String tag, long total) {}
    public record TopicTags(Topic topic, List<String> tags) {}
    public record Browse(List<TagCount> tags, List<TopicTags> topics, long total, int currentPage, int lastPage) {}
    public record Example(Topic topic, List<String> before, List<String> after) {}
    public record Preview(int affected, List<Example> examples, String fingerprint) {}
    private record Mutation(long topicId, String tag) {}
    private record Plan(Preview preview, List<Mutation> removals, List<Mutation> additions) {}
}
