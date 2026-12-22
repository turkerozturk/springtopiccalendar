package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.schedule.TopicScheduleService;
import com.turkerozturk.dtt.entity.*;
import com.turkerozturk.dtt.repository.CategoryGroupRepository;
import lombok.RequiredArgsConstructor;
import org.flywaydb.core.Flyway;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CategoryGroupExportService {

    private final NamedParameterJdbcTemplate jdbc;
  //  private final Flyway flyway;
    private final CategoryGroupRepository categoryGroupRepository;
    private final TopicTagService topicTags;
    private final TopicScheduleService schedules;

    public Path exportCategoryGroups(List<Long> categoryGroupIds, boolean includeEntries) throws Exception {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        String fileName = "dtt-cg-" + timestamp + ".sqlite";
        Path exportPath = Paths.get(System.getProperty("java.io.tmpdir"), fileName);

        // 1️⃣ Yeni SQLite DB oluştur
        createEmptyDatabase(exportPath);

        // 2️⃣ Flyway migrationlarını bu dosyada çalıştır
        applyFlywayMigrations(exportPath);

        // 3️⃣ Seçilen CategoryGroup verilerini getir
        List<CategoryGroup> groups = categoryGroupRepository.findAllById(categoryGroupIds);

        // 4️⃣ JDBC bağlantısı aç ve verileri yaz
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + exportPath.toAbsolutePath())) {
            conn.setAutoCommit(false);
            try {
                Set<Long> copiedEntries = insertData(conn, groups, includeEntries);
                var groupIds = groups.stream().map(CategoryGroup::getId).toList();
                if (!groupIds.isEmpty()) copyFollowupRules(conn, groupIds);
                if (!copiedEntries.isEmpty()) copyEntryEvents(conn, groupIds, copiedEntries);
                conn.commit();
            } catch (Exception e) {
                conn.rollback();
                throw e;
            }
        }

        return exportPath;
    }

    private void createEmptyDatabase(Path path) throws IOException {
        Files.deleteIfExists(path);
        Files.createFile(path);
    }

    private void applyFlywayMigrations(Path sqliteFile) {
        Flyway flywayForExport = Flyway.configure()
                .dataSource("jdbc:sqlite:" + sqliteFile.toAbsolutePath(), null, null)
                .locations("classpath:db/migration")
                .load();
        flywayForExport.migrate();
    }

    public Path createEmptyExportDatabase() throws IOException {
        // 1️⃣ Dosya ismini oluştur
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        String fileName = "dtt-cg-" + timestamp + ".sqlite";
        Path exportPath = Paths.get(System.getProperty("java.io.tmpdir"), fileName);

        // 2️⃣ Aynı isimli dosya varsa sil
        Files.deleteIfExists(exportPath);

        // 3️⃣ Boş dosya oluştur
        Files.createFile(exportPath);

        // 4️⃣ Flyway migrationlarını çalıştır
        applyFlywayMigrations(exportPath);

        return exportPath;
    }

    // Test amacıyla tablo var mı kontrol etmek istersen:
    public boolean hasAnyTables(Path sqliteFile) throws SQLException {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + sqliteFile.toAbsolutePath())) {
            var rs = conn.getMetaData().getTables(null, null, "%", null);
            return rs.next();
        }
    }

    private Set<Long> insertData(Connection conn, List<CategoryGroup> groups, boolean includeEntries) throws SQLException {
        Set<Long> copiedEntries = new HashSet<>();
        for (CategoryGroup cg : groups) {
            insertCategoryGroup(conn, cg);
            for (Category cat : cg.getCategories()) {
                insertCategory(conn, cat, cg.getId());
                for (Topic topic : cat.getTopics()) {
                    insertTopic(conn, topic, cat.getId());
                    copyTopicTags(conn, topic.getId());
                    copyTopicSchedules(conn, topic.getId());
                    if(includeEntries) {
                        for (Entry entry : topic.getActivities()) {
                            insertEntry(conn, entry, topic.getId());
                            copiedEntries.add(entry.getId());
                            if (entry.getNote() != null) {
                                insertNote(conn, entry.getNote(), entry.getId());
                            }
                        }
                    }
                }
            }
        }
        return copiedEntries;
    }

    private void copyFollowupRules(Connection output, List<Long> groups) throws SQLException {
        try (var insert = output.prepareStatement("""
                INSERT INTO topic_followup_rules (id, source_topic_id, target_topic_id, offset_days, fixed_date)
                VALUES (?, ?, ?, ?, ?)
                """)) {
            jdbc.query("""
                    SELECT r.id, r.source_topic_id, r.target_topic_id, r.offset_days, r.fixed_date
                    FROM topic_followup_rules r
                    JOIN topics s ON s.id = r.source_topic_id JOIN categories sc ON sc.id = s.category_id
                    JOIN topics t ON t.id = r.target_topic_id JOIN categories tc ON tc.id = t.category_id
                    WHERE sc.category_group_number IN (:groups) AND tc.category_group_number IN (:groups)
                    """, Map.of("groups", groups), rows -> {
                while (rows.next()) {
                    for (int column = 1; column <= 5; column++) insert.setObject(column, rows.getObject(column));
                    insert.addBatch();
                }
                return null;
            });
            insert.executeBatch();
        }
    }

    private void copyEntryEvents(Connection output, List<Long> groupIds, Set<Long> copiedEntries) throws SQLException {
        try (var insertEvent = output.prepareStatement("INSERT INTO entry_events (id, event_date, source) VALUES (?, ?, ?)");
             var insertMember = output.prepareStatement("INSERT INTO entry_event_members (event_id, entry_id) VALUES (?, ?)");
             var insertFollowup = output.prepareStatement(
                     "INSERT INTO entry_followups (event_id, source_entry_id, target_entry_id) VALUES (?, ?, ?)")) {
            jdbc.query("""
                    SELECT ev.id, ev.event_date, ev.source, m.entry_id, f.source_entry_id, f.target_entry_id
                    FROM entry_events ev JOIN entry_event_members m ON m.event_id = ev.id
                    LEFT JOIN entry_followups f ON f.event_id = ev.id
                    JOIN entries e ON e.id = m.entry_id
                    JOIN topics t ON t.id = e.topic_id
                    JOIN categories c ON c.id = t.category_id
                    WHERE c.category_group_number IN (:groups)
                    ORDER BY ev.id, m.entry_id
                    """, Map.of("groups", groupIds), rows -> {
                Long current = null;
                while (rows.next()) {
                    long entryId = rows.getLong("entry_id");
                    if (!copiedEntries.contains(entryId)) continue;
                    long id = rows.getLong("id");
                    String type = rows.getString("source");
                    long source = rows.getLong("source_entry_id");
                    long target = rows.getLong("target_entry_id");
                    boolean followup = "follow_up".equals(type);
                    if (followup && (!copiedEntries.contains(source) || !copiedEntries.contains(target))) continue;
                    if (current == null || current != id) {
                        insertEvent.setLong(1, id);
                        insertEvent.setString(2, rows.getString("event_date"));
                        insertEvent.setString(3, type);
                        insertEvent.executeUpdate();
                        if (followup) {
                            insertFollowup.setLong(1, id);
                            insertFollowup.setLong(2, source);
                            insertFollowup.setLong(3, target);
                            insertFollowup.executeUpdate();
                        }
                        current = id;
                    }
                    insertMember.setLong(1, id);
                    insertMember.setLong(2, entryId);
                    insertMember.executeUpdate();
                }
                return null;
            });
        }
    }

    private void insertCategoryGroup(Connection conn, CategoryGroup cg) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO category_groups (id, name, priority, background_color, image_file_name, icon_key) VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, cg.getId());
            ps.setString(2, cg.getName());
            ps.setInt(3, cg.getPriority());
            ps.setString(4, cg.getBackgroundColor());
            ps.setString(5, cg.getImageFileName());
            ps.setString(6, cg.getIconKey());
            ps.executeUpdate();
        }
    }

    private void insertCategory(Connection conn, Category cat, Long categoryGroupId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO categories (id, name, is_archived, category_group_number, icon_key) VALUES (?, ?, ?, ?, ?)")) {
            ps.setLong(1, cat.getId());
            ps.setString(2, cat.getName());
            ps.setInt(3, cat.isArchived() ? 1 : 0);
            ps.setLong(4, categoryGroupId);
            ps.setString(5, cat.getIconKey());
            ps.executeUpdate();
        }
    }

    /**
     * yapay zeka: ps.setObject(..., java.sql.Types.BIGINT) → Long nullable oldugu icin, null degerlerde hata vermemesi adina setObject kullandik.
     * @param conn
     * @param topic
     * @param categoryId
     * @throws SQLException
     */
    private void insertTopic(Connection conn, Topic topic, Long categoryId) throws SQLException {
        String sql = """
        INSERT INTO topics (
            id, name, description, some_time_later, is_pinned, 
            data_class_name, image_file_name, interval_rule,
            prediction_date_millis_ymd, last_past_entry_date_millis_ymd, 
            first_warning_entry_date_millis_ymd, first_future_neutral_entry_date_millis_ymd,
            base_date_millis_ymd, end_date_millis_ymd, weight, category_id, icon_key, first_neutral_entry_date_millis_ymd,
            countdown_seconds, countdown_alarm_sound
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, topic.getId());
            ps.setString(2, topic.getName());
            ps.setString(3, topic.getDescription());
            ps.setObject(4, topic.getSomeTimeLater(), java.sql.Types.BIGINT);
            ps.setInt(5, topic.isPinned() ? 1 : 0);
            ps.setString(6, topic.getDataClassName());
            ps.setString(7, topic.getImageFileName());
            ps.setString(8, topic.getIntervalRule());
            ps.setObject(9, topic.getPredictionDateMillisYmd(), java.sql.Types.BIGINT);
            ps.setObject(10, topic.getLastPastEntryDateMillisYmd(), java.sql.Types.BIGINT);
            ps.setObject(11, topic.getFirstWarningEntryDateMillisYmd(), java.sql.Types.BIGINT);
            ps.setObject(12, topic.getFirstFutureNeutralEntryDateMillisYmd(), java.sql.Types.BIGINT);
            ps.setObject(13, topic.getBaseDateMillisYmd(), java.sql.Types.BIGINT);
            ps.setObject(14, topic.getEndDateMillisYmd(), java.sql.Types.BIGINT);
            ps.setInt(15, topic.getWeight());
            ps.setLong(16, categoryId);
            ps.setString(17, topic.getIconKey());
            ps.setObject(18, topic.getFirstNeutralEntryDateMillisYmd(), java.sql.Types.BIGINT);
            ps.setObject(19, topic.getCountdownSeconds(), java.sql.Types.INTEGER);
            ps.setString(20, topic.getCountdownAlarmSound());

            ps.executeUpdate();
        }
        // Keep the planning hints on an exported topic, including its continuation note.
        var plan = jdbc.queryForMap("""
                SELECT move_purpose,move_minimum,move_usual,move_energy,move_place,
                       move_from,move_until,next_step,move_revision FROM topics WHERE id=:id
                """, Map.of("id", topic.getId()));
        try (var ps = conn.prepareStatement("""
                UPDATE topics SET move_purpose=?,move_minimum=?,move_usual=?,move_energy=?,move_place=?,
                       move_from=?,move_until=?,next_step=?,move_revision=? WHERE id=?
                """)) {
            int column = 1;
            for (var value : plan.values()) ps.setObject(column++, value);
            ps.setLong(column, topic.getId());
            ps.executeUpdate();
        }
    }


    private void copyTopicTags(Connection conn, long topicId) throws SQLException {
        List<String> tags = topicTags.tagsForTopic(topicId);
        try (var delete = conn.prepareStatement("DELETE FROM topic_tags WHERE topic_id = ?");
             var insert = conn.prepareStatement("INSERT INTO topic_tags (topic_id, tag) VALUES (?, ?)")) {
            // Replace the export database's auto-generated category tag with the actual set.
            delete.setLong(1, topicId);
            delete.executeUpdate();
            for (String tag : tags) {
                insert.setLong(1, topicId);
                insert.setString(2, tag);
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private void copyTopicSchedules(Connection conn, long topicId) throws SQLException {
        try (var insert = conn.prepareStatement(
                "INSERT INTO crontab (id, topic_id, name, expression, enabled) VALUES (?, ?, ?, ?, ?)")) {
            for (var rule : schedules.forTopic(topicId)) {
                insert.setLong(1, rule.id());
                insert.setLong(2, topicId);
                insert.setString(3, rule.name());
                insert.setString(4, rule.expression());
                insert.setBoolean(5, rule.enabled());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private void insertEntry(Connection conn, Entry entry, Long topicId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO entries (id, topic_id, date_millis_ymd, status, duration_seconds, duration_count, weight_snapshot) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, entry.getId());
            ps.setLong(2, topicId);
            ps.setLong(3, entry.getDateMillisYmd());
            ps.setInt(4, entry.getStatus());
            ps.setObject(5, entry.getDurationSeconds(), java.sql.Types.BIGINT);
            ps.setLong(6, entry.getDurationCount());
            ps.setObject(7, entry.getWeightSnapshot(), java.sql.Types.INTEGER);
            ps.executeUpdate();
        }
    }

    private void insertNote(Connection conn, Note note, Long entryId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO notes (id, content, entry_id) VALUES (?, ?, ?)")) {
            ps.setLong(1, note.getId());
            ps.setString(2, note.getContent());
            ps.setLong(3, entryId);
            ps.executeUpdate();
        }
    }
}

