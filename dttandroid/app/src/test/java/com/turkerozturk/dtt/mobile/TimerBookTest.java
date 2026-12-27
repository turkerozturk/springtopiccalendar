package com.turkerozturk.dtt.mobile;

import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class TimerBookTest {
    private static final long NOW = 1700000000000L;
    private final Vault vault = new JournalTest.Memory();
    private final Journal journal = new Journal(vault, "a");
    private final TimerBook book = new TimerBook(journal);

    public TimerBookTest() {
        vault.put("server/a", obj("database", "test", "zone", "UTC"));
        vault.put("active", obj("profile", "a"));
        vault.put("clock/a", obj("since", NOW - 60000, "muted", true));
    }

    private static JSONObject state(JSONObject... watches) {
        JSONArray items = new JSONArray();
        for (JSONObject watch : watches) items.put(watch);
        return obj("zone", "UTC", "cutoff", "04:00", "now", NOW, "running", items);
    }

    private static JSONObject remote(JSONObject watch) {
        JSONObject item = parse(watch.toString());
        item.remove("create");
        item.remove("cutoff");
        set(item, "entryId", 100);
        return item;
    }

    @Test public void independentWatchesSurviveTwoDaysWithoutAnyIdleOrEntryWrites() {
        var walk = book.start("1", "Walk", true, true, NOW);
        book.start("2", "Book", true, true, NOW + 500);
        book.start("3", "Laundry", true, true, NOW + 5000);
        assertThrows(IllegalStateException.class, () -> book.start("1", "Walk", true, true, NOW + 10000));
        TimerBook afterRestart = new TimerBook(new Journal(vault, "a"));
        assertEquals(3, afterRestart.waiting());
        assertEquals(0, new TimerBook(new Journal(vault, "b")).runs().length());
        String id = walk.optString("runId");
        long later = NOW + 2 * 86400000 + 12345;
        assertEquals(172812, TimerBook.seconds(afterRestart.runs().optJSONObject(id), later));
        afterRestart.stop(id, later);
        assertEquals(172812, TimerBook.seconds(book.runs().optJSONObject(id), later + 100000));
        assertNull(TimerBook.active(book.runs(), "1"));
        assertNotNull(TimerBook.active(book.runs(), "2"));
        assertEquals(NOW - 60000, journal.clock().optLong("since"));
        assertTrue(journal.clock().optBoolean("muted"));
        assertTrue(journal.pending().isEmpty());
    }

    @Test public void repeatedOfflineRunsUploadOldStopsBeforeRestartRegardlessOfJsonOrder() {
        var latest = obj("topicId", 1, "startedAt", NOW, "create", true);
        var prior = obj("topicId", 1, "startedAt", NOW - 30000, "stoppedAt", NOW - 5000);
        var shortRun = obj("topicId", 1, "startedAt", NOW, "stoppedAt", NOW, "create", true);
        var rows = obj("restart", latest, "stop", prior, "short", shortRun);
        assertEquals(java.util.Arrays.asList("stop", "short", "restart"), TimerBook.chronological(rows));
    }

    @Test public void stopWhileStartIsInFlightSurvivesUntilItsOwnReply() {
        var start = book.start("1", "Walk", true, true, NOW - 60000);
        String id = start.optString("runId");
        var stop = book.stop(id, NOW - 1000);
        book.accept(state(remote(start)), start, NOW);
        assertEquals(NOW - 1000, book.runs().optJSONObject(id).optLong("stoppedAt"));
        book.accept(state(), null, NOW);
        assertEquals(1, book.waiting());
        var next = book.start("1", "Walk", true, true, NOW);
        book.accept(state(), stop, NOW);
        assertEquals(1, book.runs().length());
        assertTrue(book.runs().has(next.optString("runId")));
        assertThrows(IllegalStateException.class, () -> book.stop(id, NOW));
    }

    @Test public void anotherDeviceCanStartAndStopWithoutErasingPendingChanges() {
        String remoteId = UUID.randomUUID().toString();
        var other = obj("topicId", 7, "startedAt", NOW - 10000, "runId", remoteId,
                "topicName", "Reading", "keepIdle", true, "parallel", true);
        book.accept(state(other), null, NOW);
        var local = book.start("2", "Book", true, true, NOW);
        assertEquals("04:00", local.optString("cutoff"));
        assertEquals(2, book.runs().length());
        book.accept(state(), null, NOW);
        assertFalse(book.runs().has(remoteId));
        assertEquals(1, book.waiting());
        assertThrows(IllegalStateException.class, () -> book.accept(state(), null, NOW + 12000));
        assertEquals(1, book.waiting());
        vault.put("active", obj("profile", "b"));
        assertThrows(IllegalStateException.class, () -> book.stop(local.optString("runId"), NOW + 5));
    }

    @Test public void focusControlRequiresLiveReceiptAndAutomaticSyncIsProfileSpecific() {
        assertFalse(book.automatic());
        new PhoneClock(journal).share(true);
        assertTrue(book.automatic());
        book.automatic(false);
        assertFalse(new TimerBook(journal).automatic());
        var focus = book.start("3", "Focus", false, false, NOW);
        assertEquals(0, book.runs().length());
        book.accept(state(remote(focus)), focus, NOW);
        var stop = book.stop(focus.optString("runId"), NOW + 30000);
        assertEquals(0, book.waiting());
        assertNotNull(TimerBook.active(book.runs(), "3"));
        book.accept(state(), stop, NOW);
        assertEquals(0, book.runs().length());
    }
}
