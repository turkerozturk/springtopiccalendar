package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.service.TimelineEdits.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static com.turkerozturk.dtt.service.TimelineEdits.Action.*;

class TimelineEditsTest {
    private final LocalDate day = LocalDate.of(2025,1,1);
    private final long t = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()+123;
    private TimelineEdits edits;
    private TransactionTemplate tx;
    private JdbcTemplate db;
    private EntryTimeCredits credits;
    private IdleClock idle;

    @BeforeEach void init(@TempDir Path dir) {
        var ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:"+dir.resolve("test.db"));
        Flyway.configure().dataSource(ds).load().migrate();
        db=new JdbcTemplate(ds);
        tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        var days=EntryTimeCreditsTest.settings(ZoneOffset.UTC,"00:00");
        var topics=new TopicService() { @Override public void updateTopicStatus(Long id) {} };
        credits=new EntryTimeCredits(db,days,topics);
        idle=new IdleClock(db,days);
        edits=new TimelineEdits(db,days,new EntryTimeMove(null,null,db),credits,idle,topics);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Home',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES(1,'Bath',1),(2,'Brush',1),(3,'Read',1)");
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status,duration_seconds,duration_count) VALUES(1,1,?,1,720,1),(2,2,?,2,60,1)",t,t);
        db.update("INSERT INTO notes(entry_id,content) VALUES(1,'Keep')");
        db.update("UPDATE idle_clock SET idle_since=?",t+780000);
        run(1,0,400);
        run(1,400,720);
        run(2,720,780);
    }

    private void run(long id,int start,int end) {
        db.update("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at) VALUES(?,?,?)",id,t+1000L*start,t+1000L*end);
    }
    private Part part(long id,int start,int end) {
        return new Part(id==0?null:id,t+1000L*start,t+1000L*end,edits.snapshots(t,t+86400000).get(id));
    }
    private void change(Action action,Part left,Part right,long seconds) {
        change(new Change(day,action,left,right,seconds,null,false));
    }
    private void change(Change change) {
        tx.executeWithoutResult(status->edits.apply(change));
    }
    private List<Long> order() {
        return db.queryForList("SELECT entry_id FROM entry_time_intervals ORDER BY started_at",Long.class);
    }
    @Test void shiftAcrossCheckpointsThenReverseAndSwap() {
        Part a=part(1,0,720),b=part(2,720,780);
        change(SHIFT,a,b,-60);
        assertEquals(new EntryTimeCredits.Totals(660L,1),credits.totals(1));
        assertEquals(new EntryTimeCredits.Totals(120L,1),credits.totals(2));
        assertThrows(ResponseStatusException.class,()->change(SHIFT,a,b,-60));
        change(SHIFT,part(1,0,660),part(2,660,780),10);
        change(SWAP,part(1,0,670),part(2,670,780),0);
        assertEquals(List.of(2L,1L),order());
        assertEquals(670L,credits.totals(1).durationSeconds());
        assertEquals(List.of(List.of(t,t+110000)),part(2,0,110).basis().intervals());
        assertEquals(780,new TimeCoverage(db).recordedSeconds(List.of(1L,2L)).orElseThrow());
    }
    @Test void giveToGapFillItsRemainderAndMoveIntoAnotherGap() {
        change(SHIFT,part(2,720,780),part(0,780,900),-10);
        assertEquals(50L,credits.totals(2).durationSeconds());
        change(SHIFT,part(2,720,770),part(0,770,900),130);
        assertEquals(180L,credits.totals(2).durationSeconds());
        assertEquals(t+900000,idle.state().since());
        change(SWAP,part(2,720,900),part(0,900,960),0);
        assertEquals(List.of(List.of(t+780000,t+960000)),part(2,780,960).basis().intervals());
        assertEquals(t+960000,idle.state().since());
        change(SHIFT,part(0,720,780),part(2,780,960),-60);
        assertEquals(240L,credits.totals(2).durationSeconds());
    }
    @Test void resetClearsTheWholeEntryOnlyAndRefusesUnseenRuns() {
        var old=part(1,0,720);
        run(1,1000,1010);
        assertThrows(ResponseStatusException.class,()->change(RESET,old,null,0));
        change(RESET,part(1,0,720),null,0);
        assertEquals(List.of(2L),order());
        assertEquals(new EntryTimeCredits.Totals(null,0),credits.totals(1));
        assertEquals(1,db.queryForObject("SELECT status FROM entries WHERE id=1",Integer.class));
        assertEquals("Keep",db.queryForObject("SELECT content FROM notes WHERE entry_id=1",String.class));
    }
    @Test void splitFromEndThenAddFromStartOfGap() {
        change(new Change(day,SPLIT,part(1,0,720),null,120,3L,true));
        assertEquals(600L,credits.totals(1).durationSeconds());
        change(new Change(day,FILL,part(0,780,900),null,45,3L,false));
        assertEquals(new EntryTimeCredits.Totals(165L,2),credits.totals(3));
        assertEquals(List.of(List.of(t+600000,t+720000),List.of(t+780000,t+825000)),part(3,600,720).basis().intervals());
        assertEquals(t+825000,idle.state().since());
        assertThrows(ResponseStatusException.class,()->change(new Change(day,FILL,part(0,780,900),null,45,3L,false)));
    }
    @Test void rejectedTargetAndManualDeficitRollBackBothSides() {
        assertThrows(ResponseStatusException.class,()->change(new Change(day,SPLIT,part(1,0,720),null,30,99L,false)));
        assertEquals(720L,credits.totals(1).durationSeconds());
        db.update("UPDATE entries SET duration_seconds=1 WHERE id=2");
        assertThrows(ResponseStatusException.class,()->change(SHIFT,part(1,0,720),part(2,720,780),2));
        assertEquals(720L,credits.totals(1).durationSeconds());
        assertEquals(List.of(1L,1L,2L),order());
        assertThrows(ResponseStatusException.class,()->change(new Change(day,FILL,part(0,780,900),null,45,99L,false)));
        assertEquals(t+780000,idle.state().since());
    }
    @Test void phoneChecksDatabaseAndReturnsBothUpdatedEntriesInOneReply() throws Exception {
        var clock=new com.turkerozturk.dtt.component.AppTimeZoneProvider() {
            @Override public java.time.ZoneId getZoneId() { return ZoneOffset.UTC; }
        };
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        var sync=new com.turkerozturk.dtt.mobile.MobileSync(db,clock,null,null,null,null,mapper,idle);
        var controller=new com.turkerozturk.dtt.controller.TimelineController(edits,sync,idle);
        var command=new Change(day,SHIFT,part(1,0,720),part(2,720,780),-60,null,false);
        assertThrows(ResponseStatusException.class,()->controller.phone("wrong",command));
        assertEquals(720,credits.totals(1).durationSeconds());
        var input=mapper.readValue(mapper.writeValueAsBytes(command),Change.class);
        var result=tx.execute(status->controller.phone(sync.identity(),input));
        var json=mapper.readTree(mapper.writeValueAsString(result));
        assertEquals(day.toString(),json.path("day").asText());
        assertEquals(660,json.at("/entries/0/seconds").asLong());
        assertEquals(120,json.at("/entries/1/seconds").asLong());
        assertEquals(t+660000,json.at("/entries/1/intervals/0/0").asLong());
        assertEquals(t+780000,json.at("/idle/since").asLong());
        assertThrows(ResponseStatusException.class,()->tx.execute(status->controller.phone(sync.identity(),input)));
    }

    @Test void finalFractionFollowsTheLastWholeSecondAndOtherRunsStayPut() {
        db.update("UPDATE entry_time_intervals SET ended_at=ended_at+321 WHERE entry_id=2");
        run(2,950,990);
        db.update("UPDATE entries SET duration_seconds=100 WHERE id=2");
        change(SHIFT,part(1,0,720),new Part(2L,t+720000,t+780321,part(2,720,780).basis()),60);
        assertEquals(780L,credits.totals(1).durationSeconds());
        assertEquals(40L,credits.totals(2).durationSeconds());
        assertEquals(List.of(List.of(t+950000,t+990000)),part(2,950,990).basis().intervals());
        assertEquals(List.of(List.of(t,t+780321)),part(1,0,780).basis().intervals());
    }

    @Test void rejectsRunningOverlappingAndNonAdjacentIntervals() {
        db.update("INSERT INTO entry_stopwatches(run_id,entry_id,topic_id,started_at,credited_at) VALUES('clock',1,1,?,?)",t,t);
        assertThrows(ResponseStatusException.class,()->change(RESET,part(1,0,720),null,0));
        db.update("DELETE FROM entry_stopwatches");
        assertThrows(ResponseStatusException.class,()->change(SWAP,part(1,0,720),part(0,780,900),0));
        run(2,300,310);
        assertThrows(ResponseStatusException.class,()->change(SHIFT,part(1,0,720),part(2,720,780),-5));
        assertEquals(720L,credits.totals(1).durationSeconds());
    }

    @Test void removeOnlyTheSelectedAdditionKeepsOtherRunsAndManualSeconds() {
        db.update("UPDATE entries SET duration_seconds=745,duration_count=2 WHERE id=1");
        assertThrows(ResponseStatusException.class,()->change(REMOVE,part(1,0,720),null,0));
        assertThrows(ResponseStatusException.class,()->change(REMOVE,part(1,401,720),null,0));
        Part selected=part(1,400,720);
        change(REMOVE,selected,null,0);
        assertEquals(new EntryTimeCredits.Totals(425L,1),credits.totals(1));
        assertEquals(List.of(1L,2L),order());
        assertEquals(t+400000,db.queryForObject("SELECT ended_at FROM entry_time_intervals WHERE entry_id=1",Long.class));
        assertEquals("Keep",db.queryForObject("SELECT content FROM notes WHERE entry_id=1",String.class));
        assertThrows(ResponseStatusException.class,()->change(REMOVE,selected,null,0));
    }

    @Test void transferToAnExactUntimedEntryPreservesStateAndRejectsStaleTargets() {
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES(33,3,?,2)",t);
        db.update("INSERT INTO notes(entry_id,content) VALUES(33,'Video')");
        var source=part(1,400,720);
        assertThrows(ResponseStatusException.class,()->change(new Change(day,SPLIT,source,null,100,3L,true,34L)));
        change(new Change(day,SPLIT,source,null,100,3L,true,33L));
        assertEquals(620,credits.totals(1).durationSeconds());
        assertEquals(100,credits.totals(33).durationSeconds());
        assertEquals(t+620000,db.queryForObject("SELECT started_at FROM entry_time_intervals WHERE entry_id=33",Long.class));
        assertEquals(2,db.queryForObject("SELECT status FROM entries WHERE id=33",Integer.class));
        assertEquals("Video",db.queryForObject("SELECT content FROM notes WHERE entry_id=33",String.class));
        assertThrows(ResponseStatusException.class,()->change(new Change(day,SPLIT,part(2,720,780),null,10,3L,false,33L)));
        assertEquals(60,credits.totals(2).durationSeconds());
        change(REMOVE,part(33,620,720),null,0);
        change(new Change(day,FILL,part(0,620,720),null,35,3L,false,33L));
        assertEquals(35,credits.totals(33).durationSeconds());
        assertEquals(3,db.queryForObject("SELECT count(*) FROM entries",Integer.class));
    }
}
