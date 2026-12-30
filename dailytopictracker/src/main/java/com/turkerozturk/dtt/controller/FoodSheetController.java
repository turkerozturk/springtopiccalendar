package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.attachments.AttachmentOwner;
import com.turkerozturk.dtt.attachments.AttachmentStorage;
import com.turkerozturk.dtt.helper.FoodParser;
import com.turkerozturk.dtt.service.TopicTagService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import static org.springframework.http.HttpStatus.*;

@Controller
@RequiredArgsConstructor
@RequestMapping("/food-topics")
public class FoodSheetController {
    private final JdbcTemplate db;
    private final TopicTagService tags;
    private final AttachmentStorage attachments;

    @GetMapping
    public String page() { return "food-topics"; }

    record Topic(long id, String name, long category, String description) {}
    record Category(long id, String groupName, String name) {}
    record Row(Topic topic, List<String> tags, long files) {}
    record Sheet(List<Category> categories, List<Row> rows) {}

    // Topic.activities is eager. This view needs neither daily entries nor attachment bytes.
    @GetMapping("/rows")
    public ResponseEntity<Sheet> rows() {
        var categories = db.query("""
                SELECT c.id, coalesce(g.name, ''), c.name FROM categories c
                LEFT JOIN category_groups g ON g.id=c.category_group_number
                """, (rs,i) -> new Category(rs.getLong(1), rs.getString(2), rs.getString(3)));
        var foods = db.query("""
                SELECT id, coalesce(name,''), category_id, description FROM topics
                WHERE description LIKE '#food%'
                """, (rs,i) -> new Topic(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4)))
                .stream().filter(row -> FoodParser.marked(row.description())).toList();
        var ids = foods.stream().map(Topic::id).toList();
        var assigned = tags.tagsForTopics(ids);
        var counts = attachments.counts(AttachmentOwner.TOPIC, ids);
        var rows = foods.stream().map(t -> new Row(t, assigned.getOrDefault(t.id(), List.of()),
                counts.getOrDefault(t.id(), 0L))).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Sheet(categories, rows));
    }

    public record Edit(String field, String original, String value) {}

    // One compare-and-set per edit. A simultaneous tag or category change cannot overwrite notes.
    @PostMapping("/{id}")
    public ResponseEntity<Void> save(@PathVariable long id, @RequestBody Edit edit) {
        if (edit.field() == null || edit.value() == null || edit.original() == null)
            throw new ResponseStatusException(BAD_REQUEST);
        var descriptions = db.queryForList("SELECT description FROM topics WHERE id=?", String.class, id);
        if (descriptions.isEmpty() || !FoodParser.marked(descriptions.get(0)))
            throw new ResponseStatusException(CONFLICT);
        String description = descriptions.get(0), value = edit.value();
        int updated = switch (edit.field()) {
            case "name" -> {
                if (value.isBlank() || value.length() > 255 || value.chars().anyMatch(Character::isISOControl))
                    throw new ResponseStatusException(BAD_REQUEST);
                yield db.update("UPDATE topics SET name=? WHERE id=? AND coalesce(name,'')=? AND description=?",
                        value, id, edit.original(), description);
            }
            case "category" -> {
                if (!value.matches("[0-9]{1,18}")) throw new ResponseStatusException(BAD_REQUEST);
                yield db.update("""
                        UPDATE topics SET category_id=? WHERE id=? AND category_id=? AND description=?
                        AND EXISTS (SELECT 1 FROM categories WHERE id=?)
                        """, value, id, edit.original(), description, value);
            }
            case "description" -> {
                if (!FoodParser.marked(value) || value.length() > Math.max(65536, description.length()))
                    throw new ResponseStatusException(BAD_REQUEST);
                yield db.update("UPDATE topics SET description=? WHERE id=? AND description=?", value, id, edit.original());
            }
            default -> throw new ResponseStatusException(BAD_REQUEST);
        };
        if (updated != 1) throw new ResponseStatusException(CONFLICT);
        return ResponseEntity.noContent().build();
    }

    record FileItem(long id, String name, boolean image) {}
    record Files(List<FileItem> items, Long older) {}

    @GetMapping("/{id}/files")
    public ResponseEntity<Files> files(@PathVariable long id,
            @RequestParam(defaultValue = "9223372036854775807") long before) {
        var page = attachments.links(AttachmentOwner.TOPIC, id, before);
        var items = page.files().stream().map(f -> new FileItem(f.id(), f.filename(), f.image())).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Files(items, page.older()));
    }

    @PostMapping("/{id}/files/{fileId}/delete")
    public ResponseEntity<Void> remove(@PathVariable long id, @PathVariable long fileId) {
        var file = attachments.find(fileId);
        if (file.owner() != AttachmentOwner.TOPIC || file.ownerId() != id)
            throw new ResponseStatusException(NOT_FOUND);
        attachments.remove(fileId);
        return ResponseEntity.noContent().build();
    }
}
