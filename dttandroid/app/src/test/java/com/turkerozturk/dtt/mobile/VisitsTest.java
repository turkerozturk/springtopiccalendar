package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.time.Instant;
import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

public class VisitsTest {
    private final Vault vault = new JournalTest.Memory();
    private final Journal j = new Journal(vault, "home");
    private final long now = Instant.parse("2026-12-28T20:59:30Z").toEpochMilli();
    private final JSONObject prefs = obj("on", true, "selected", obj("1",true), "radius", 200);
    private final Catalog catalog = new Catalog(obj("topics", new JSONArray().put(obj("id",1,"name","Taksim")),
            "places", obj("1", obj("latitude","41.0","longitude","29.0","radius",50))));
    private final Visits visits = new Visits(j, catalog, prefs);

    public VisitsTest() {
        vault.put("active",obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul"));
        vault.put("geo/home",prefs);
    }

    private boolean sample(int seconds, int distance) {
        return visits.accept(now + seconds * 1000L, 1000L + seconds * 1000L, 5, (lat, lon) -> distance);
    }

    @Test public void outdoorsRequiresAFreshUnambiguousSampleAndNoStoredVisitIsAssumedCurrent() {
        assertNull(visits.places(1000));
        assertFalse(sample(0,51));
        assertNull(visits.places(1000));
        assertFalse(sample(1,90));
        assertTrue(visits.places(2000).isEmpty());
        assertNull(visits.places(122001));
        assertTrue(sample(124,10));
        assertTrue(visits.places(125000).contains("1"));
        assertNull(new Visits(j,catalog,prefs).places(125000));
        visits.gap();
        assertNull(visits.places(125000));
        assertFalse(sample(125,20));
        visits.refresh(catalog);
        assertNull(visits.places(126000));
    }

    @Test public void offlineOverMidnightWithNoActivityTime() {
        assertFalse(sample(0, 90));
        assertFalse(visits.accept(now,1500,90,(a,b)->0));
        assertTrue(sample(1,10));
        assertFalse(sample(2,53));
        assertTrue(sample(61,70));
        assertFalse(sample(72,90));
        assertEquals(2, j.pending().size());
        assertFalse(j.pendingTime());
        JSONObject arrival = Journal.view(j.day("2026-12-28").optJSONObject("1"));
        assertEquals("2026-28-12 23:59:31 went Taksim",arrival.optString("note"));
        assertEquals(1,arrival.optInt("status"));
        assertEquals("2026-29-12 00:00:31 left Taksim\nduration: 00:01:00",
                j.prepare("2026-12-29","1").optString("note"));
    }

    @Test public void noEstimatedTimeAcrossGapAndRebasePreservesWebEdit() {
        assertTrue(sample(0,10));
        visits.gap();
        assertTrue(sample(5,80));
        String day = "2026-12-28";
        JSONObject request = j.prepare(day,"1");
        assertEquals("VISIT", request.optString("kind"));
        j.acknowledge(request,obj("applied",false,"revision","web","current",
                obj("id",42,"revision","web","note","old","topicId",1,"seconds",60)));
        var retry = j.prepare(day,"1");
        assertEquals("web",retry.optString("revision"));
        assertEquals(request.optString("operation"),retry.optString("operation"));
        var local = Journal.view(j.day(day).optJSONObject("1"));
        assertEquals(60,local.optLong("seconds"));
        assertEquals("2026-28-12 23:59:35 left Taksim\n2026-28-12 23:59:30 went Taksim\nold",local.optString("note"));
    }

    @Test public void otherProfileAndDisabledTrackingCannotWrite() {
        vault.put("active",obj("profile","other"));
        assertFalse(sample(0,10));
        vault.put("active",obj("profile","home"));
        vault.put("geo/home",obj());
        assertFalse(sample(1,10));
        assertTrue(j.pending().isEmpty());
    }
}
