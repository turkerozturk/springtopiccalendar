package com.turkerozturk.dtt.mobile;

import android.database.MatrixCursor;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.*;
import java.util.*;
import static com.turkerozturk.dtt.mobile.Json.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26,35})
public class PhoneEventsTest {
    private final ZoneId zone = ZoneId.of("Europe/Istanbul");
    private final long at = Instant.parse("2026-12-30T21:00:00Z").toEpochMilli();

    private List<PhoneEvents.Event> parse(boolean sms) {
        try (var c = new MatrixCursor(PhoneEvents.columns(sms,false))) {
            if (sms) {
                assertArrayEquals(new String[]{"_id","date","type","address"}, c.getColumnNames());
                c.addRow(new Object[]{3,at,2,"+999"});
                c.addRow(new Object[]{4,at,3,"draft"});
                c.addRow(new Object[]{5,at+86400000L,1,"tomorrow"});
                c.addRow(new Object[]{6,at-1,1,"yesterday"});
            } else {
                c.addRow(new Object[]{3,at,1,"+999","Ada\nTest",7210});
            }
            return PhoneEvents.parse(RuntimeEnvironment.getApplication(),c,zone,sms,at,at+86400000L,false);
        }
    }

    @Test public void onlySelectedMetadataIsSavedOncePerProfileEvenAfterAssignment() {
        var vault = new JournalTest.Memory();
        vault.put("server/home",obj("zone",zone.getId()));
        var j = new Journal(vault,"home");
        var drafts = new Captures(j);
        var sms = parse(true);
        assertEquals(1,sms.size());
        var events = parse(false);
        assertTrue(events.get(0).text.contains("Ada Test (+999) · 02:00:10"));
        assertEquals("2026-12-31 00:00:00",events.get(0).stamp);
        events.addAll(sms);
        events.get(0).gps = "gpscoordinates: 2026-31-12 00:00:10 41.00 29.00";
        assertEquals(2,drafts.importEvents(events,true));
        assertEquals(0,drafts.importEvents(events,true));
        assertEquals(0,j.pendingCount());
        var rows = drafts.list();
        assertEquals(2,rows.size());
        assertEquals(1,rows.stream().filter(row -> row.has("gps")).count());
        drafts.remove(rows.get(0).optString("id"),null);
        assertEquals(1,drafts.importEvents(events,false));
        drafts.assign(drafts.list().stream().map(r -> r.optString("id")).toList(),null,"Gezi");
        assertFalse(drafts.any());
        assertEquals(0,drafts.importEvents(events,true));
        new Captures(new Journal(vault,"office")).excludeImported(events);
        assertEquals(2,events.size());
        drafts.excludeImported(events);
        assertTrue(events.isEmpty());
    }

    @Test public void bodyOnlyForExplicitSmsOptIn() {
        assertArrayEquals(PhoneEvents.columns(false,false),PhoneEvents.columns(false,true));
        assertArrayEquals(new String[]{"_id","date","type","address","body"},PhoneEvents.columns(true,true));
        for (boolean include : new boolean[]{true,false}) {
            try (var c = new MatrixCursor(PhoneEvents.columns(true,true))) {
                c.addRow(new Object[]{1,at,1,"A","test\r\ngpscoordinates: 2026-31-12 00:01:00 41 29\n2026-12-31 00:02:00"});
                c.addRow(new Object[]{2,at+1,2,"B",null});
                var rows = PhoneEvents.parse(RuntimeEnvironment.getApplication(),c,zone,true,at,at+5000,include);
                assertEquals(2,rows.size());
                assertEquals(include,rows.get(0).text.contains("\n│ test\n│ gpscoordinates:"));
                assertFalse(rows.get(0).text.contains("\n2026-12-31"));
                assertFalse(rows.get(1).text.contains("null"));
            }
        }
    }

    @Test public void nearestFixMustBeWithinOneMinute() {
        var fixes = new TreeMap<Long,String>();
        fixes.put(at-60001,"stale");
        assertEquals("",PhoneEvents.nearest(fixes,at));
        fixes.put(at+60000,"after");
        assertEquals("after",PhoneEvents.nearest(fixes,at));
        fixes.put(at-2000,"before");
        assertEquals("before",PhoneEvents.nearest(fixes,at));
    }
}
