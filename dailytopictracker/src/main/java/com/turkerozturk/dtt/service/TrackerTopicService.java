package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.repository.TopicRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.sqlite.Collation;
import org.sqlite.SQLiteConnection;

import java.text.Collator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class TrackerTopicService {
    private static final String ORDER = "dtt_tracker_order";

    private final NamedParameterJdbcTemplate jdbc;
    private final TopicRepository topics;
    private final Locale locale;

    public TrackerTopicService(NamedParameterJdbcTemplate jdbc, TopicRepository topics,
                               @Value("${app.locale:en}") String language) {
        this.jdbc = jdbc;
        this.topics = topics;
        this.locale = Locale.forLanguageTag(language);
    }

    public record Criteria(Long categoryId, List<Long> topicIds, List<Integer> statuses, int minimumEntries,
                           long rangeStart, long rangeEnd) {}

    @Transactional(readOnly = true)
    public Page<Topic> browse(Long listId, Long profileId, Long entryFrom, Long predictionFrom, Long predictionThrough,
                              List<Long> scheduleIds, List<String> include, List<String> exclude,
                              Criteria criteria, int pageIndex, int size) {
        var filter = new StringBuilder(" FROM topics t WHERE 1=1");
        var params = new MapSqlParameterSource();
        if (listId != null) {
            filter.append("""
                     AND EXISTS (SELECT 1 FROM custom_topic_list_members m WHERE m.list_id = :listId AND m.topic_id = t.id)
                    """);
            params.addValue("listId", listId);
        }
        if (profileId != null) {
            filter.append("""
                     AND t.category_id IN (SELECT category_id FROM category_profile_categories WHERE profile_id = :profileId)
                    """);
            params.addValue("profileId", profileId);
        }
        String statusFilter = "";
        if (criteria != null) {
            if (criteria.categoryId() != null) {
                filter.append(" AND t.category_id = :categoryId");
                params.addValue("categoryId", criteria.categoryId());
            }
            if (!criteria.topicIds().isEmpty()) {
                filter.append(" AND t.id IN (SELECT value FROM json_each(:topicIds))");
                params.addValue("topicIds", criteria.topicIds().toString());
            }
            if (!criteria.statuses().isEmpty()) {
                statusFilter = " AND e.status IN (:statuses)";
                params.addValue("statuses", criteria.statuses());
            }
            if (criteria.minimumEntries() > 0) {
                filter.append("""
                         AND (SELECT COUNT(*) FROM entries e WHERE e.topic_id = t.id
                              AND e.date_millis_ymd BETWEEN :rangeStart AND :rangeEnd
                        """).append(statusFilter).append(") >= :minimumEntries");
                params.addValue("rangeStart", criteria.rangeStart()).addValue("rangeEnd", criteria.rangeEnd())
                        .addValue("minimumEntries", criteria.minimumEntries());
            }
        }
        if (entryFrom != null) {
            filter.append("""
                     AND (EXISTS (SELECT 1 FROM entries e WHERE e.topic_id = t.id AND e.date_millis_ymd >= :entryFrom
                    """).append(statusFilter).append(")");
            params.addValue("entryFrom", entryFrom);
            if (predictionThrough != null) {
                filter.append(" OR t.prediction_date_millis_ymd BETWEEN :predictionFrom AND :predictionThrough");
                params.addValue("predictionFrom", predictionFrom).addValue("predictionThrough", predictionThrough);
            }
            if (!scheduleIds.isEmpty()) {
                // One parameter keeps the filter below SQLite's bind limit even for very large topic lists.
                filter.append(" OR t.id IN (SELECT value FROM json_each(:scheduleIds))");
                params.addValue("scheduleIds", scheduleIds.toString());
            }
            filter.append(")");
        }
        TopicTagService.appendTopicFilter(filter, params, include, exclude);

        long count = jdbc.queryForObject("SELECT COUNT(*)" + filter, params, Long.class);
        int lastPage = (int) Math.min(Integer.MAX_VALUE, Math.max(0, (count - 1) / size));
        var page = PageRequest.of(Math.min(pageIndex, lastPage), size);
        if (count == 0) return Page.empty(page);

        params.addValue("limit", page.getPageSize()).addValue("offset", page.getOffset());
        var ids = jdbc.getJdbcOperations().execute((ConnectionCallback<List<Long>>) connection -> {
            // The transaction keeps the collation registration and query on the same SQLite connection.
            var sqlite = connection.unwrap(SQLiteConnection.class);
            var collator = Collator.getInstance(locale);
            collator.setStrength(Collator.PRIMARY);
            Collation.create(sqlite, ORDER, new Collation() {
                @Override
                protected int xCompare(String left, String right) {
                    return collator.compare(left, right);
                }
            });
            try {
                return jdbc.queryForList("SELECT t.id" + filter
                        + " ORDER BY t.is_pinned DESC, t.name COLLATE " + ORDER + ", t.id LIMIT :limit OFFSET :offset",
                        params, Long.class);
            } finally {
                Collation.destroy(sqlite, ORDER);
            }
        });
        var rows = topics.findAllById(ids).stream().collect(Collectors.toMap(Topic::getId, Function.identity()));
        return new PageImpl<>(ids.stream().map(rows::get).toList(), page, count);
    }
}
