package com.turkerozturk.dtt.game;

import com.turkerozturk.dtt.game.MovePicker.Preferences;
import com.turkerozturk.dtt.game.MovePlan.Energy;
import com.turkerozturk.dtt.game.MovePlan.Place;
import com.turkerozturk.dtt.game.MovePlan.Purpose;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MovePickerTest {
    private static final Preferences ANY = new Preferences(null, null, null, null);
    private JdbcTemplate db;
    private TopicMoves moves;

    @BeforeEach
    void init(@TempDir Path tmp) {
        var ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + tmp.resolve("moves.db"));
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        moves = new TopicMoves(db);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Work',0,'#ddeeff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Desk',1),(2,'Other',1)");
        db.update("INSERT INTO topics(id,name,category_id,weight) VALUES (1,'Project',1,0),(2,'Calls',2,9),(3,'Email',2,4)");
    }

    private MovePicker.Options find(Preferences prefs, long profile) {
        return MovePicker.find(new NamedParameterJdbcTemplate(db),
                Map.of("day", "1970-01-01", "profile", profile, "start", 0L, "end", 86400000L), prefs, LocalTime.NOON);
    }

    @Test
    void defaultPrioritiesAndCyclingNeverWriteATurn() {
        assertEquals(MovePlan.empty(), moves.get(1));
        assertEquals(2, find(ANY, -1).total());
        assertEquals(2, find(ANY, -1).suggestion().topicId());
        assertEquals(3, find(new Preferences(0, null, null, 3), -1).suggestion().topicId());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM game_turns", Integer.class));
        db.update("INSERT INTO entries(topic_id,date_millis_ymd,status) VALUES(1,5000,0),(2,1000,1)");
        assertEquals(1, find(ANY, -1).suggestion().topicId());
    }

    @Test
    void onlySuggestActionableTopicsAndRespectDueDate() {
        db.update("UPDATE topics SET move_purpose=CASE id WHEN 1 THEN 'MAINTENANCE' WHEN 2 THEN 'AVOID' ELSE 'EVENT' END");
        moves.setStep(2, 0L, "Never suggest");
        assertNull(find(ANY, -1).suggestion());
        db.update("UPDATE topics SET prediction_date_millis_ymd=86400000 WHERE id=1");
        assertNull(find(ANY, -1).suggestion());
        db.update("UPDATE topics SET prediction_date_millis_ymd=0 WHERE id=1");
        assertEquals(1, find(ANY, -1).suggestion().topicId());
        db.update("UPDATE topics SET move_purpose='MEASUREMENT', prediction_date_millis_ymd=NULL WHERE id=1");
        assertNull(find(ANY, -1).suggestion());
        moves.setStep(1, 0L, "Read the scale");
        assertEquals("Read the scale", find(ANY, -1).suggestion().instruction(false));
    }

    @Test
    void fitIsConstrainedByMinimumEnergyLocationAndOvernightWindow() {
        var p = new MovePlan(Purpose.PROJECT, 5, 30, Energy.NORMAL, Place.DESK, "21:00", "02:00", "Test", 0L);
        p.validate();
        var fits = new Preferences(5, Energy.NORMAL, Place.DESK, 0);
        assertTrue(fits.fits(p, LocalTime.of(21, 0)));
        assertTrue(fits.fits(p, LocalTime.MIDNIGHT));
        assertFalse(fits.fits(p, LocalTime.of(2, 0)));
        assertFalse(fits.fits(p, LocalTime.NOON));
        assertTrue(fits.fits(p, null));
        assertFalse(new Preferences(4, null, null, 0).fits(p, null));
        assertFalse(new Preferences(0, Energy.LOW, null, 0).fits(p, null));
        assertFalse(new Preferences(0, null, Place.PHONE, 0).fits(p, null));
    }

    @Test
    void keepProgressInResumeUntilSkippedOrCompleted() {
        moves.setStep(1, 0L, "Run tests");
        assertEquals(1, find(ANY, -1).suggestion().topicId());
        db.update("INSERT INTO game_days(day) VALUES ('1970-01-01')");
        db.update("INSERT INTO game_turns(day,topic_id,state) VALUES('1970-01-01',1,'PROGRESS')");
        assertEquals(2, find(ANY, -1).suggestion().topicId());
        assertEquals(1, find(ANY, -1).resume().get(0).topicId());
        db.update("UPDATE game_turns SET state='STUCK'");
        assertEquals(1, find(ANY, -1).resume().size());
        db.update("UPDATE game_turns SET state='SKIPPED'");
        assertTrue(find(ANY, -1).resume().isEmpty());
        db.update("DELETE FROM game_turns");
        db.update("INSERT INTO entries(topic_id,date_millis_ymd,status) VALUES(1,0,1)");
        assertTrue(find(ANY, -1).resume().isEmpty());
    }

    @Test
    void profileAndArchiveLimitSuggestionsAndResume() {
        db.update("INSERT INTO category_profiles(id,name) VALUES(1,'Office')");
        db.update("INSERT INTO category_profile_categories(profile_id,category_id) VALUES(1,1)");
        moves.setStep(2, 0L, "Hidden in Office");
        assertTrue(find(ANY, 1).resume().isEmpty());
        db.update("UPDATE topics SET move_purpose='CHECK' WHERE id=1");
        assertEquals(1, find(ANY, 1).suggestion().topicId());
        db.update("UPDATE categories SET is_archived=1 WHERE id=1");
        assertNull(find(ANY, 1).suggestion());
    }

    @Test
    void editingAnOldPlanCannotUndoANewerStep() {
        var plan = new MovePlan(Purpose.PROJECT, 5, 10, Energy.LOW, Place.DESK, "", "", "Review", 0L);
        var saved = moves.save(1, plan);
        assertEquals(saved, moves.save(1, saved));
        moves.setStep(1, saved.moveRevision(), "Run tests");
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> moves.save(1, saved)).getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> moves.setStep(1, saved.moveRevision(), ""));
        assertEquals("Run tests", moves.get(1).nextStep());
        assertEquals(Place.DESK, moves.get(1).place());
    }

    @Test
    void validateHintsAndSpeech() {
        assertThrows(ResponseStatusException.class, () -> moves.setStep(1, 0L, "x".repeat(501)));
        assertThrows(ResponseStatusException.class, () -> moves.save(1,
                new MovePlan(Purpose.HABIT, 10, 5, Energy.ANY, Place.ANY, "", "", "", 0L)));
        assertThrows(ResponseStatusException.class, () -> moves.save(1,
                new MovePlan(Purpose.HABIT, 5, 10, Energy.ANY, Place.ANY, "24:01", "", "", 0L)));
        String prompt = MoveSpeechController.prompt("SweetCherry", "Testi yenile", true, false, true);
        assertTrue(prompt.contains("SweetCherry"));
        assertTrue(prompt.contains("Testi yenile"));
        assertTrue(prompt.contains("iki dakika"));
    }
}
