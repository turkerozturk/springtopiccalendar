package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.junit.Test;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import static com.turkerozturk.dtt.mobile.Json.*;
import static com.turkerozturk.dtt.mobile.DayReport.State.*;
import static org.junit.Assert.*;

public class DayReportTest {
    private static final String DATE = "2024-03-31";
    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
    private static final long T = LocalDate.parse(DATE).atStartOfDay(ZONE).toInstant().toEpochMilli();
    private final Journal journal = new Journal(new JournalTest.Memory(),"home");

    private static JSONArray array(Object... values) {
        JSONArray rows = new JSONArray();
        for (Object v : values) rows.put(v);
        return rows;
    }

    private static Catalog catalog(JSONArray goals) {
        return new Catalog(obj("topics",array(obj("id",1,"name","Walk","categoryId",3),
                        obj("id",2,"name","Read","categoryId",3)),
                "categories",array(obj("id",3,"groupId",4)),
                "reports",obj("tags",obj("1",array("b","a"),"2",array("b")),"goals",goals)));
    }

    @Test public void adjacentClaimsRemainIndividuallySelectable() {
        journal.acceptDay(DATE,array(obj("id",9,"topicId",1,"revision","r","seconds",60,
                "intervals",array(array(T,T+60000)))));
        journal.edit(DATE,"1","r",obj("kind","ADD","seconds",20,"start",T+60000));
        var report = new DayReport(DATE,journal.day(DATE),catalog(array()),ZONE,T+80000);
        assertEquals(2, report.timeline.size());
        assertEquals(T+60000, report.timeline.get(1).from);
        assertEquals(80000, report.recordedMs);
    }

    @Test public void overlappingIntervalsQueuedAddsAndUntimedMinutesStayDistinct() {
        journal.acceptDay(DATE,array(obj("id",9,"topicId",1,"revision","r","seconds",65,
                "intervals",array(array(T-5000,T+60000)))));
        journal.edit(DATE,"2","new",obj("kind","ADD","seconds",60,"start",T+30000));
        journal.edit(DATE,"3","new",obj("kind","SET","seconds",300));
        var r = new DayReport(DATE,journal.day(DATE),catalog(array()),ZONE,T+120000);
        assertEquals(23*3600000L,r.end-r.start);
        assertEquals(90000,r.recordedMs);
        assertEquals(3,r.timeline.size());
        assertEquals(T,r.timeline.get(0).from);
        assertNull(r.timeline.get(2).id);
        assertEquals(T+90000,r.timeline.get(2).from);
        assertEquals(T+120000,r.timeline.get(2).to);
        assertEquals(425,r.seconds);
        assertEquals(2,r.pending);
        assertEquals(2,r.missingTimes);
        assertEquals(1,r.unclassified);
        var slices = r.slices(r.options());
        assertEquals("b",slices.get(0).name);
        assertEquals(92,slices.get(0).seconds);
        assertEquals(33,slices.get(1).seconds);
        assertEquals(125,r.slices(Collections.singleton("b")).get(0).seconds);
        journal.edit(DATE,"1","r",obj("kind","DELETE"));
        var after = new DayReport(DATE,journal.day(DATE),catalog(array()),ZONE,T+85000);
        assertEquals(55000,after.recordedMs);
        assertFalse(after.entries.containsKey("1"));
    }

    @Test public void allScopesDateBoundsLimitsAndAnyUseEachTopicOnce() {
        var cat = catalog(array(
                obj("scope","TAGS","tags",array("a","b"),"rule","ANY","done",2,"minutes",2,"starts",DATE),
                obj("scope","GROUP","target",4,"rule","ALL","additions",2,"minutes",1,"ends",DATE),
                obj("scope","CATEGORY","target",3,"rule","LIMIT","minutes",2),
                obj("scope","TOPIC","target",1,"rule","LIMIT","done",0),
                obj("scope","TOPIC","target",2,"rule","LIMIT","minutes",5),
                obj("scope","TOPIC","target",8,"rule","ALL","done",1),
                obj("starts","2024-04-01"),obj("ends","2024-03-30")));
        journal.acceptDay(DATE,array(obj("topicId",1,"revision","base","id",2,"status",1,"seconds",60)));
        journal.edit(DATE,"2","new",obj("kind","ADD","seconds",60,"start",T));
        var goals = new DayReport(DATE,journal.day(DATE),cat,ZONE,T+90000).goals();
        assertEquals(6,goals.size());
        assertEquals(MET,goals.get(0).state);
        assertEquals(120L,(long)goals.get(0).actual.get("minutes"));
        assertEquals(1L,(long)goals.get(0).actual.get("done"));
        assertEquals(OPEN,goals.get(1).state);
        assertEquals(AT_LIMIT,goals.get(2).state);
        assertEquals(OVER,goals.get(3).state);
        assertEquals(WITHIN,goals.get(4).state);
        assertEquals(MISSING,goals.get(5).state);
    }

    @Test public void legacyCatalogAndProfileScopedPendingDaysNeedNoRefresh() {
        var old = new Catalog(obj());
        assertFalse(old.hasTags);
        journal.edit(DATE,"1","new",obj("kind","SET","seconds",3600));
        new Journal(journal.vault,"other").edit("2023-01-01","1","new",obj("kind","SET","seconds",60));
        journal.acceptDay(journal.today(),array());
        assertEquals(Arrays.asList(DATE,journal.today()),journal.reportDays());
        var report = new DayReport(DATE,journal.day(DATE),old,ZONE,T+86400000);
        assertTrue(report.goals().isEmpty());
        assertTrue(report.options().isEmpty());
        assertEquals(0,report.recordedMs);
        assertEquals(1,report.missingTimes);
        assertEquals(1,journal.pendingCount());
    }
}
