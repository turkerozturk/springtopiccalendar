package com.turkerozturk.dtt.voice;

import com.turkerozturk.dtt.helper.SettingHelper;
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
import java.util.concurrent.atomic.AtomicBoolean;

import static com.turkerozturk.dtt.voice.TimerMessages.Kind.*;
import static com.turkerozturk.dtt.voice.TimerMessages.Phase.*;
import static com.turkerozturk.dtt.voice.TimerMessages.Playback.*;
import static org.junit.jupiter.api.Assertions.*;

class TimerMessagesTest {
    @TempDir
    Path directory;

    @Test
    void preservesExistingTopicsAndRollsBackInvalidAssignments() throws IOException {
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

        Path music = Files.createDirectories(directory.resolve("music").resolve("nested"));
        Files.createFile(music.resolve("song.wav"));
        var service = new TimerMessages(jdbc, new VoiceSettings(null, null) {
            @Override public int messageLength() { return 500; }
            @Override public String musicRoot() { return music.getParent().toString(); }
        });
        assertEquals(LOOP, service.find(1, DURING).orElseThrow().playback());
        service.delete(1);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        service.save(0, "Finish", TEXT, "İşi tamamladın.", false);
        long id = service.catalog().get(0).id();
        transaction.executeWithoutResult(status -> service.assign(1, Map.of(END, id, DURING, id), LOOP));
        assertEquals("İşi tamamladın.", service.find(1, END).orElseThrow().message().content());
        assertTrue(service.find(1, START).isEmpty());
        assertEquals(ONCE, service.find(1, END).orElseThrow().playback());
        assertEquals(LOOP, service.find(1, DURING).orElseThrow().playback());
        transaction.executeWithoutResult(status -> service.assign(1, Map.of(END, id, DURING, id), ONCE));
        assertEquals(ONCE, service.find(1, DURING).orElseThrow().playback());
        assertThrows(ResponseStatusException.class, () -> transaction.executeWithoutResult(
                status -> service.assign(1, Map.of(DURING, id + 1), LOOP)));
        assertEquals(Map.of("END", id, "DURING", id), service.assignments(1));

        service.save(0, "Playlist", AUDIO_FOLDER, ".", true);
        var folder = service.catalog().stream().filter(message -> message.kind() == AUDIO_FOLDER).findFirst().orElseThrow();
        assertTrue(folder.includeSubfolders());
        transaction.executeWithoutResult(status -> service.assign(1, Map.of(DURING, folder.id()), SHUFFLE));
        assertEquals(SHUFFLE, service.find(1, DURING).orElseThrow().playback());

        jdbc.update("DELETE FROM topics WHERE id = 1");
        assertTrue(service.assignments(1).isEmpty());
        assertEquals(2, service.catalog().size());
    }

    @Test
    void migratedTopicsUseDefaultsAndKeepTheirCustomAssignments() throws IOException {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + directory.resolve("defaults.db"));
        Flyway.configure().dataSource(dataSource).target("49").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        jdbc.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        jdbc.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Topic',1)");
        jdbc.update("INSERT INTO messages(id,name,kind,content) VALUES (1,'Opening','TEXT','Custom opening')");
        jdbc.update("INSERT INTO topic_timer_messages(topic_id,phase,message_id) VALUES (1,'START',1)");
        Flyway.configure().dataSource(dataSource).load().migrate();
        jdbc.update("INSERT INTO topics(id,name,category_id) VALUES (2,'New topic',1)");

        Path defaultFolder = Files.createDirectory(directory.resolve("default playlist"));
        Path nested = Files.createFile(Files.createDirectory(defaultFolder.resolve("album")).resolve("nested.wav"));
        var enabled = new AtomicBoolean(true);
        var helpers = new SettingHelper(null, null) {
            @Override public String get(String key, String defaultValue) { return defaultValue; }
        };
        var settings = new VoiceSettings(helpers, null) {
            @Override public boolean defaultMessagesEnabled() { return enabled.get(); }
            @Override public String defaultMusicFolder() { return defaultFolder.toString(); }
            @Override public String musicRoot() { return directory.resolve("missing custom root").toString(); }
        };
        var service = new TimerMessages(jdbc, settings);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

        assertTrue(service.usesDefaults(1));
        assertTrue(service.usesDefaults(2));
        assertEquals("Süren başladı", service.forPlayback(1, START).orElseThrow().message().content());
        assertEquals("Süren doldu. Yapılan iş bitti mi?", service.forPlayback(1, END).orElseThrow().message().content());
        var music = service.forPlayback(1, DURING).orElseThrow();
        assertEquals(SHUFFLE, music.playback());
        assertEquals(nested.toRealPath(), service.sound(music.message(), null, null).file());

        transaction.executeWithoutResult(status -> service.saveTopicSettings(1, true, Map.of(START, 0L), ONCE));
        assertEquals(Map.of("START", 1L), service.assignments(1));
        transaction.executeWithoutResult(status -> service.saveTopicSettings(1, false, Map.of(), ONCE));
        assertEquals("Custom opening", service.forPlayback(1, START).orElseThrow().message().content());
        transaction.executeWithoutResult(status -> service.saveTopicSettings(1, true, Map.of(), ONCE));
        enabled.set(false);
        assertEquals("Custom opening", service.forPlayback(1, START).orElseThrow().message().content());
        assertTrue(service.forPlayback(1, DURING).isEmpty());
        assertTrue(service.usesDefaults(1));
    }

    @Test
    void idleMusicUsesTheDefaultFolderThenFallsBackToTheLibraryAndSkipsTheLastTrack() throws IOException {
        var defaults = Files.createDirectory(directory.resolve("defaults"));
        var library = Files.createDirectory(directory.resolve("library"));
        var service = new TimerMessages(null, new VoiceSettings(null, null) {
            @Override public String defaultMusicFolder() { return defaults.toString(); }
            @Override public String musicRoot() { return library.toString(); }
            @Override public boolean defaultMusicIncludesSubfolders() { return false; }
        });
        Files.createFile(defaults.resolve("readme.txt"));
        Files.createFile(directory.resolve("outside.wav"));
        assertThrows(IOException.class, () -> service.shuffleTrack(null, null));
        var song = Files.createFile(library.resolve("İki.wav"));
        assertEquals(song.toRealPath(), service.shuffleTrack(null, null).file());
        var first = Files.createFile(defaults.resolve("Bir.wav"));
        var track = service.shuffleTrack(null, null);
        assertEquals(first.toRealPath(), track.file());
        var second = Files.createFile(defaults.resolve("Üç.wav"));
        assertEquals(second.toRealPath(), service.shuffleTrack(null, track.key()).file());
        assertEquals(track, service.shuffleTrack(track.key(), null));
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
        Path nested = Files.createFile(Files.createDirectory(root.resolve("nested")).resolve("next.ogg"));
        var direct = new TimerMessages.Message(1, "Folder", AUDIO_FOLDER, ".", false);
        var recursive = new TimerMessages.Message(1, "Folder", AUDIO_FOLDER, ".", true);
        var first = service.sound(direct, null, null);
        assertEquals(track.toRealPath(), first.file());
        assertEquals(first, service.sound(direct, null, first.key()));
        var next = service.sound(recursive, null, first.key());
        assertEquals(nested.toRealPath(), next.file());
        assertEquals(first, service.sound(recursive, null, next.key()));
        assertEquals(next, service.sound(recursive, next.key(), null));
        assertEquals("audio/wav", TimerMessages.mediaType(track));
        for (String escaped : new String[]{"../outside.wav", outside.toString()}) {
            var message = new TimerMessages.Message(2, "Escape", AUDIO_FILE, escaped, false);
            assertThrows(IOException.class, () -> service.sound(message, null, null));
        }
    }
}
