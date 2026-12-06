package com.turkerozturk.dtt.voice;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static com.turkerozturk.dtt.voice.TimerMessages.Kind.*;
import static com.turkerozturk.dtt.voice.TimerMessages.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

class TimerMessagesTest {
    @TempDir
    Path directory;

    @Test
    void preservesExistingTopicsAndRollsBackInvalidAssignments() {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + directory.resolve("messages.db"));
        Flyway.configure().dataSource(dataSource).target("43").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        jdbc.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        jdbc.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Topic',1)");
        Flyway.configure().dataSource(dataSource).target("44").load().migrate();
        jdbc.update("INSERT INTO messages(id,name,kind,content) VALUES (1,'Music','AUDIO_FILE','track.wav')");
        jdbc.update("INSERT INTO topic_timer_messages(topic_id,phase,message_id) VALUES (1,'DURING',1)");
        Flyway.configure().dataSource(dataSource).load().migrate();

        var service = new TimerMessages(jdbc, new VoiceSettings(null, null) {
            @Override public int messageLength() { return 500; }
        });
        assertTrue(service.find(1, DURING).orElseThrow().loop());
        service.delete(1);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        service.save(0, "Finish", TEXT, "İşi tamamladın.");
        long id = service.catalog().get(0).id();
        transaction.executeWithoutResult(status -> service.assign(1, Map.of(END, id, DURING, id), true));
        assertEquals("İşi tamamladın.", service.find(1, END).orElseThrow().message().content());
        assertTrue(service.find(1, START).isEmpty());
        assertFalse(service.find(1, END).orElseThrow().loop());
        assertTrue(service.find(1, DURING).orElseThrow().loop());
        transaction.executeWithoutResult(status -> service.assign(1, Map.of(END, id, DURING, id), false));
        assertFalse(service.find(1, DURING).orElseThrow().loop());
        assertThrows(ResponseStatusException.class, () -> transaction.executeWithoutResult(
                status -> service.assign(1, Map.of(DURING, id + 1), true)));
        assertEquals(Map.of("END", id, "DURING", id), service.assignments(1));

        jdbc.update("DELETE FROM topics WHERE id = 1");
        assertTrue(service.assignments(1).isEmpty());
        assertEquals(1, service.catalog().size());
    }

    @Test
    void readsSupportedFilesAndFoldersWithinTheMusicRoot() throws IOException {
        Path root = Files.createDirectory(directory.resolve("music"));
        Path track = Files.createFile(root.resolve("Alarm.WAV"));
        Path outside = Files.createFile(directory.resolve("outside.wav"));
        var settings = new VoiceSettings(null, null) {
            @Override
            public String musicRoot() {
                return root.toString();
            }
        };
        var service = new TimerMessages(null, settings);
        assertEquals(track.toRealPath(), service.sound(AUDIO_FILE, "Alarm.WAV"));
        assertEquals(track.toRealPath(), service.sound(AUDIO_FOLDER, "."));
        assertEquals("audio/wav", TimerMessages.mediaType(track));
        assertThrows(IOException.class, () -> service.sound(AUDIO_FILE, "../outside.wav"));
        assertThrows(IOException.class, () -> service.sound(AUDIO_FILE, outside.toString()));
    }
}
