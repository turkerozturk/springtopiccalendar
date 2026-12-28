package com.turkerozturk.dtt.mobile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turkerozturk.dtt.attachments.*;
import com.turkerozturk.dtt.commands.CommandCaptureService;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.service.*;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.*;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

/** Online edits use optimistic concurrency. Offline creation and uploads have independent receipts. */
@RestController
@RequestMapping("/api/mobile/v1/topic")
@RequiredArgsConstructor
public class MobileTopicEditor {
    private final JdbcTemplate db;
    private final SettingHelper settings;
    private final TopicService topics;
    private final CategoryService categories;
    private final TopicTagService tags;
    private final AttachmentStorage files;
    private final AttachmentSettings limits;
    private final ObjectMapper json;
    private final MobileSync sync;
    private final CommandCaptureService commands;

    public record Fields(String name, Long categoryId, String description, String tags, Long days) {}
    public record Edit(long id, String revision, Fields fields) {}
    public record Draft(UUID operation, Fields fields) {}
    public record FileInfo(UUID operation, long id, String filename) {}
    public record Details(long id, String revision, Fields fields, boolean edit, boolean delete, boolean upload) {}

    // Keep API errors out of the browser login redirect.
    @ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<Void> error(ResponseStatusException failure) {
        return org.springframework.http.ResponseEntity.status(failure.getStatusCode()).build();
    }

    private boolean allowed(String key) { return settings.getBoolean("mobile.topic." + key, false); }

    private void lock(String database, String key) {
        if (db.update("UPDATE mobile_identity SET id=id WHERE database_id=?", database) != 1)
            throw new ResponseStatusException(PRECONDITION_FAILED);
        if (!allowed(key)) throw new ResponseStatusException(FORBIDDEN);
    }

    private Topic get(long id) {
        return topics.getTopicById(id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    private Fields fields(Topic t) {
        return new Fields(t.getName(), t.getCategory().getId(), Objects.toString(t.getDescription(), ""),
                String.join("\n", tags.tagsForTopic(t.getId())), t.getSomeTimeLater());
    }

    private String fingerprint(Object value, byte[] data) {
        try { return MobileSync.digest(json.writeValueAsBytes(value), data); }
        catch (IOException e) { throw new IllegalStateException(e); }
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Details details(@RequestHeader("X-DTT-Database") String database, @PathVariable long id) {
        sync.checkIdentity(database);
        boolean edit = allowed("edit"), delete = allowed("delete"), upload = allowed("upload");
        if (!edit && !delete && !upload) throw new ResponseStatusException(FORBIDDEN);
        Fields f = fields(get(id));
        return new Details(id, fingerprint(f, null), edit ? f : new Fields(f.name(), null, "", "", null), edit, delete, upload);
    }

    private Topic check(Edit edit) {
        Topic topic = get(edit.id());
        if (!fingerprint(fields(topic), null).equals(edit.revision())) throw new ResponseStatusException(CONFLICT);
        return topic;
    }

    private void update(Topic t, Fields f) {
        if (f == null || f.name() == null || f.name().isBlank() || f.name().length() > 255
                || f.name().chars().anyMatch(Character::isISOControl)
                || f.description() == null || f.description().length() > 65536
                || f.tags() == null || f.tags().length() > 16384
                || f.days() != null && (f.days() < 0 || f.days() > 365000))
            throw new ResponseStatusException(BAD_REQUEST);
        if (f.categoryId() != null) t.setCategory(categories.getCategoryById(f.categoryId())
                .orElseThrow(() -> new ResponseStatusException(CONFLICT)));
        t.setName(f.name().strip());
        t.setDescription(f.description());
        t.setSomeTimeLater(f.days());
        topics.updateTopicStatus(t.getId());
        tags.replaceTags(t.getId(), tags.parseTags(f.tags()));
    }

    @PostMapping("/edit")
    @Transactional
    public MobileTopics.Result edit(@RequestHeader("X-DTT-Database") String database, @RequestBody Edit edit) {
        lock(database, "edit");
        update(check(edit), edit.fields());
        return new MobileTopics.Result(edit.id());
    }

    @PostMapping("/delete")
    @Transactional
    public MobileTopics.Result delete(@RequestHeader("X-DTT-Database") String database, @RequestBody Edit edit) {
        lock(database, "delete");
        check(edit);
        long id = edit.id();
        // Avoid cascading removal of history, schedules and memberships from a phone.
        for (String table : List.of("entries", "entry_context_topics", "entry_stopwatches", "topic_timer_messages",
                "loop_habit_links", "custom_topic_list_members", "game_turns", "crontab")) {
            if (Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM " + table + " WHERE topic_id=?)", Boolean.class, id)))
                throw new ResponseStatusException(CONFLICT);
        }
        if (files.count(AttachmentOwner.TOPIC, id) > 0 || Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM topic_followup_rules WHERE source_topic_id=? OR target_topic_id=?)",
                Boolean.class, id, id))) throw new ResponseStatusException(CONFLICT);
        topics.deleteTopic(id);
        return new MobileTopics.Result(id);
    }

    private Long prior(String key, String hash) {
        return db.query("SELECT fingerprint,revision FROM mobile_receipts WHERE operation_id=?", (rs, i) -> {
            if (!hash.equals(rs.getString(1))) throw new ResponseStatusException(CONFLICT);
            return rs.getLong(2);
        }, key).stream().findFirst().orElse(null);
    }

    private MobileTopics.Result record(String key, String hash, long id) {
        db.update("INSERT INTO mobile_receipts(operation_id,fingerprint,revision) VALUES (?,?,?)", key, hash, Long.toString(id));
        return new MobileTopics.Result(id);
    }

    @PostMapping("/draft")
    @Transactional
    public MobileTopics.Result create(@RequestHeader("X-DTT-Database") String database, @RequestBody Draft draft) {
        lock(database, "edit");
        if (draft.operation() == null || draft.fields() == null || draft.fields().name() == null)
            throw new ResponseStatusException(BAD_REQUEST);
        String key = "topic/" + draft.operation(), hash = fingerprint(draft, null);
        Long saved = prior(key, hash);
        if (saved != null) return new MobileTopics.Result(saved);
        String name = draft.fields().name().strip();
        if (name.isBlank() || name.length() > 255) throw new ResponseStatusException(BAD_REQUEST);
        // A new rich draft must never replace an existing same-name topic.
        if (db.queryForList("SELECT name FROM topics WHERE name IS NOT NULL", String.class)
                .stream().anyMatch(s -> name.equalsIgnoreCase(s.strip()))) throw new ResponseStatusException(CONFLICT);
        long id = commands.createUncategorizedTopic(name);
        update(get(id), draft.fields());
        return record(key, hash, id);
    }

    @PostMapping(value="/upload", consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @Transactional(rollbackFor = IOException.class)
    public MobileTopics.Result upload(@RequestHeader("X-DTT-Database") String database,
            @RequestHeader("X-DTT-Change") String metadata, HttpServletRequest request) throws IOException {
        sync.checkIdentity(database);
        if (!allowed("upload")) throw new ResponseStatusException(FORBIDDEN);
        FileInfo file;
        try { file = json.readValue(Base64.getDecoder().decode(metadata), FileInfo.class); }
        catch (IOException | IllegalArgumentException invalid) { throw new ResponseStatusException(BAD_REQUEST); }
        if (file == null || file.operation() == null || file.filename() == null || file.filename().isBlank()
                || file.filename().length() > 255) throw new ResponseStatusException(BAD_REQUEST);
        int max = Math.min(8, limits.limitMiB()) * 1024 * 1024;
        byte[] data = request.getInputStream().readNBytes(max + 1);
        if (data.length > max) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        if (data.length == 0) throw new ResponseStatusException(BAD_REQUEST);
        lock(database, "upload");
        String key = "topic-file/" + file.operation(), hash = fingerprint(file, data);
        Long saved = prior(key, hash);
        if (saved != null) return new MobileTopics.Result(saved);
        get(file.id());
        var stored = files.upload(AttachmentOwner.TOPIC, file.id(), file.filename(), null, data.length, new ByteArrayInputStream(data));
        return record(key, hash, stored.id());
    }
}
