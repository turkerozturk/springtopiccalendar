package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.repository.EntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import org.sqlite.Function;
import org.sqlite.SQLiteConnection;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EntryBrowseSearch {
    private static final String MATCH = "dtt_entry_match";

    private final NamedParameterJdbcTemplate jdbc;
    private final EntryRepository entries;
    private final AppTimeZoneProvider clock;

    public record Criteria(String q,
                           @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                           Integer status, Boolean hasAttachments) {
        public Criteria {
            q = q == null ? "" : q.strip();
            hasAttachments = Boolean.TRUE.equals(hasAttachments);
        }

        public void validate() {
            if (q.length() > 300 || (from != null && (from.getYear() < 1 || from.getYear() > 9999))
                    || (through != null && (through.getYear() < 1 || through.getYear() > 9999))
                    || (from != null && through != null && through.isBefore(from))
                    || (status != null && (status < 0 || status > 2))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid entry filters");
            }
        }

        public boolean active() {
            return !q.isEmpty() || from != null || through != null || status != null || hasAttachments;
        }

        public UriComponentsBuilder appendTo(UriComponentsBuilder url) {
            if (!q.isEmpty()) url.queryParam("q", UriUtils.encode(q, StandardCharsets.UTF_8));
            return url.queryParamIfPresent("from", Optional.ofNullable(from))
                    .queryParamIfPresent("through", Optional.ofNullable(through))
                    .queryParamIfPresent("status", Optional.ofNullable(status))
                    .queryParamIfPresent("hasAttachments", hasAttachments ? Optional.of(true) : Optional.empty());
        }

        public String listPath(Long topicId, Integer page, Integer size) {
            var url = UriComponentsBuilder.fromPath("/entries")
                    .queryParamIfPresent("topicId", Optional.ofNullable(topicId))
                    .queryParamIfPresent("page", Optional.ofNullable(page))
                    .queryParamIfPresent("size", Optional.ofNullable(size));
            return appendTo(url).build(true).toUriString();
        }
    }

    public record Scope(Long topicId, Long categoryId, Long categoryGroupId, Long profileId, List<Long> topicIds) {}

    @Transactional(readOnly = true)
    public Page<Entry> search(Scope scope, Criteria criteria, Pageable page) {
        var words = Arrays.stream(CatalogText.fold(criteria.q(), Locale.ROOT).split("(?U)\\s+"))
                .filter(word -> !word.isEmpty()).distinct().toList();
        if (words.isEmpty()) return load(scope, criteria, page, false);

        return jdbc.getJdbcOperations().execute((ConnectionCallback<Page<Entry>>) connection -> {
            var sqlite = connection.unwrap(SQLiteConnection.class);
            Function.create(sqlite, MATCH, new Function() {
                @Override
                protected void xFunc() throws SQLException {
                    String searchable = CatalogText.fold(value_text(0), Locale.ROOT);
                    result(words.stream().allMatch(searchable::contains) ? 1 : 0);
                }
            }, 1, Function.FLAG_DETERMINISTIC);
            try {
                return load(scope, criteria, page, true);
            } finally {
                Function.destroy(sqlite, MATCH, 1);
            }
        });
    }

    private Page<Entry> load(Scope scope, Criteria criteria, Pageable requested, boolean matchText) {
        var sql = new StringBuilder("""
                FROM entries e LEFT JOIN topics t ON t.id = e.topic_id LEFT JOIN categories c ON c.id = t.category_id
                """);
        if (matchText) sql.append(" LEFT JOIN notes n ON n.entry_id = e.id ");
        sql.append(" WHERE 1 = 1 ");
        var params = new MapSqlParameterSource();
        if (scope.topicId() != null) {
            sql.append(" AND e.topic_id = :topicId");
            params.addValue("topicId", scope.topicId());
        }
        if (scope.categoryId() != null) {
            sql.append(" AND t.category_id = :categoryId");
            params.addValue("categoryId", scope.categoryId());
        }
        if (scope.categoryGroupId() != null) {
            sql.append(" AND c.category_group_number = :groupId");
            params.addValue("groupId", scope.categoryGroupId());
        }
        if (scope.profileId() != null) {
            sql.append(" AND t.category_id IN (SELECT category_id FROM category_profile_categories WHERE profile_id = :profileId)");
            params.addValue("profileId", scope.profileId());
        }
        if (scope.topicIds() != null && !scope.topicIds().isEmpty()) {
            sql.append(" AND e.topic_id IN (SELECT value FROM json_each(:topicIds))");
            params.addValue("topicIds", scope.topicIds().toString());
        }
        var zone = clock.getZoneId();
        if (criteria.from() != null) {
            sql.append(" AND e.date_millis_ymd >= :from");
            params.addValue("from", criteria.from().atStartOfDay(zone).toInstant().toEpochMilli());
        }
        if (criteria.through() != null) {
            sql.append(" AND e.date_millis_ymd < :through");
            params.addValue("through", criteria.through().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
        }
        if (criteria.status() != null) {
            sql.append(" AND COALESCE(e.status, 0) = :status");
            params.addValue("status", criteria.status());
        }
        if (criteria.hasAttachments()) {
            sql.append(" AND EXISTS (SELECT 1 FROM attachments a WHERE a.owner_kind = 'entry' AND a.owner_id = e.id)");
        }
        if (matchText) {
            sql.append(" AND ").append(MATCH)
                    .append("(COALESCE(t.name, '') || ' ' || COALESCE(c.name, '') || ' ' || COALESCE(n.content, '')) = 1");
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) " + sql, params, Long.class);
        int last = (int) Math.min(Integer.MAX_VALUE, Math.max(0, (total - 1) / requested.getPageSize()));
        var page = PageRequest.of(Math.min(requested.getPageNumber(), last), requested.getPageSize());
        if (total == 0) return Page.empty(page);

        params.addValue("limit", page.getPageSize()).addValue("offset", page.getOffset());
        var ids = jdbc.queryForList("SELECT e.id " + sql
                + " ORDER BY e.date_millis_ymd DESC, e.id DESC LIMIT :limit OFFSET :offset", params, Long.class);
        var byId = entries.findAllById(ids).stream().collect(Collectors.toMap(Entry::getId, entry -> entry));
        return new PageImpl<>(ids.stream().map(byId::get).toList(), page, total);
    }
}
