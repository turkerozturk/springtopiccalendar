package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.EntityIcons;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CustomTopicListService {
    private static final int PAGE_SIZE = 25;
    private static final RowMapper<TopicList> LIST_ROW = (row, index) -> {
        long parent = row.getLong("parent_id");
        Long parentId = row.wasNull() ? null : parent;
        return new TopicList(row.getLong("id"), row.getString("name"), row.getString("icon_key"), parentId);
    };
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final EntityIcons icons;

    public TopicList require(long id) {
        return jdbc.query("SELECT * FROM custom_topic_lists WHERE id = ?", LIST_ROW, id)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic list not found"));
    }

    public List<TopicList> lists() {
        return jdbc.query("SELECT * FROM custom_topic_lists ORDER BY name COLLATE NOCASE, id", LIST_ROW);
    }

    public static List<Node> tree(List<TopicList> lists) {
        var nodes = new LinkedHashMap<Long, Node>();
        for (var list : lists) nodes.put(list.id(), new Node(list, new ArrayList<>()));
        var roots = new ArrayList<Node>();
        for (var node : nodes.values()) {
            var parent = nodes.get(node.list().parentId());
            if (parent == null) roots.add(node);
            else parent.children().add(node);
        }
        return roots;
    }

    @Transactional
    public long create(String name, String iconKey, Long parentId) {
        if (parentId != null) require(parentId);
        return jdbc.queryForObject("""
                INSERT INTO custom_topic_lists (name, icon_key, parent_id) VALUES (?, ?, ?) RETURNING id
                """, Long.class, checkedName(name), icons.selection(null, iconKey), parentId);
    }

    @Transactional
    public void update(long id, String name, String iconKey, Long parentId) {
        var current = require(id);
        if (parentId != null) {
            require(parentId);
            if (branchIds(id).contains(parentId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Move the list outside its own branch.");
            }
        }
        jdbc.update("UPDATE custom_topic_lists SET name = ?, icon_key = ?, parent_id = ? WHERE id = ?",
                checkedName(name), icons.selection(current.iconKey(), iconKey), parentId, id);
    }

    public Set<Long> branchIds(long id) {
        return Set.copyOf(jdbc.queryForList("""
                WITH RECURSIVE branch(id) AS (
                    SELECT ?
                    UNION
                    SELECT child.id FROM custom_topic_lists child JOIN branch p ON child.parent_id = p.id
                )
                SELECT id FROM branch
                """, Long.class, id));
    }

    @Transactional
    public TopicList delete(long id) {
        var current = require(id);
        jdbc.update("DELETE FROM custom_topic_lists WHERE id = ?", id);
        return current;
    }

    @Transactional(readOnly = true)
    public Page<Member> members(long listId, int page) {
        long count = jdbc.queryForObject("SELECT count(*) FROM custom_topic_list_members WHERE list_id = ?", Long.class, listId);
        int last = (int) Math.max(0, (count - 1) / PAGE_SIZE);
        var pageable = PageRequest.of(Math.max(0, Math.min(page, last)), PAGE_SIZE);
        var rows = jdbc.query("""
                SELECT t.id, t.name, t.icon_key, c.name AS category_name
                FROM custom_topic_list_members m JOIN topics t ON t.id = m.topic_id
                JOIN categories c ON c.id = t.category_id WHERE m.list_id = ?
                ORDER BY t.name COLLATE NOCASE, t.id LIMIT ? OFFSET ?
                """, (row, index) -> new Member(row.getLong("id"), row.getString("name"),
                row.getString("icon_key"), row.getString("category_name")), listId, PAGE_SIZE, pageable.getOffset());
        return new PageImpl<>(rows, pageable, count);
    }

    public Set<Long> existingMembers(long listId, List<Long> topicIds) {
        if (topicIds.isEmpty()) return Set.of();
        return Set.copyOf(namedJdbc.queryForList("""
                SELECT topic_id FROM custom_topic_list_members WHERE list_id = :listId AND topic_id IN (:ids)
                """, Map.of("listId", listId, "ids", topicIds), Long.class));
    }

    @Transactional
    public void add(long listId, List<Long> ids) {
        require(listId);
        namedJdbc.update("""
                INSERT INTO custom_topic_list_members (list_id, topic_id)
                SELECT :listId, id FROM topics WHERE id IN (:ids)
                ON CONFLICT (list_id, topic_id) DO NOTHING
                """, memberParams(listId, ids));
    }

    @Transactional
    public void remove(long listId, List<Long> ids) {
        require(listId);
        namedJdbc.update("DELETE FROM custom_topic_list_members WHERE list_id = :listId AND topic_id IN (:ids)",
                memberParams(listId, ids));
    }

    private static Map<String, Object> memberParams(long id, List<Long> ids) {
        if (ids.isEmpty() || ids.size() > PAGE_SIZE || ids.stream().anyMatch(topic -> topic == null || topic <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose up to 25 topics.");
        }
        return Map.of("listId", id, "ids", ids);
    }

    private static String checkedName(String input) {
        String name = input.strip();
        if (name.isEmpty() || name.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a list name between 1 and 120 characters.");
        }
        return name;
    }

    public record TopicList(long id, String name, String iconKey, Long parentId) {}
    public record Node(TopicList list, List<Node> children) {}
    public record Member(long id, String name, String iconKey, String categoryName) {}
}
