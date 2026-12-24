package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

public class JournalTest {
    private static final String DATE = "2026-12-21";
    private static final long START = LocalDate.parse(DATE).atStartOfDay(ZoneId.of("Europe/Istanbul"))
            .toInstant().toEpochMilli() + 60000;

    static final class Memory implements Vault {
        Map<String, byte[]> rows = new HashMap<>();
        public byte[] read(String key) { return rows.get(key); }
        public void write(String key, byte[] value) {
            if (value == null) rows.remove(key);
            else rows.put(key, value);
        }
        public List<String> keys(String prefix) {
            return rows.keySet().stream().filter(k -> k.startsWith(prefix)).sorted().toList();
        }
        public void atomic(Runnable changes) {
            var saved = new HashMap<>(rows);
            try { changes.run(); }
            catch (RuntimeException e) { rows = saved; throw e; }
        }
    }

    private final Memory vault = new Memory();
    private final Journal journal = new Journal(vault, "home");

    private void idle(long amount) {
        vault.put("server/home", obj("zone", "Europe/Istanbul"));
        vault.put("clock/home", obj("since", START));
        LinkedHashMap<String, Long> shares = new LinkedHashMap<>();
        shares.put("1", amount);
        shares.put("2", 30L);
        journal.credit(START, START + 100000, shares);
    }

    private static JSONObject reply(boolean ok, String revision, long seconds) {
        return obj("applied", ok, "revision", revision, "current", obj("topicId", 1, "id", 8,
                "revision", revision, "seconds", seconds, "note", "Sunucuda", "status", 1));
    }

    @Test public void queuedDaysSurviveRefreshAndAreIsolatedFromOtherServers() {
        idle(45);
        assertEquals(START + 75000, journal.clock().optLong("since"));
        journal.acceptDay("2026-12-23", new JSONArray());
        assertEquals(2, journal.pending().size());
        assertEquals(0, new Journal(vault, "work").pending().size());
        var first = journal.prepare(DATE, "1");
        assertEquals(DATE, first.optString("date"));
        assertEquals(START + 45000, journal.prepare(DATE, "2").optLong("start"));
        assertEquals(first.optString("operation"), new Journal(vault, "home").prepare(DATE, "1").optString("operation"));
        journal.acknowledge(first, reply(true, "v1", 45));
        assertEquals(1, journal.pending().size());
    }

    @Test public void partialAndInvalidSplitsNeverLoseSeconds() {
        assertEquals(34, Journal.share(100, 3, 0));
        assertEquals(33, Journal.share(100, 3, 2));
        assertThrows(IllegalArgumentException.class, () -> idle(71));
        assertTrue(journal.pending().isEmpty());
        assertEquals(START, journal.clock().optLong("since"));
    }

    @Test public void browserChangesAreRetainedDuringAnAdditiveRetry() {
        idle(40);
        var first = journal.prepare(DATE, "1");
        journal.acknowledge(first, reply(false, "web", 500));
        var second = journal.prepare(DATE, "1");
        assertEquals("web", second.optString("revision"));
        assertEquals(first.optString("operation"), second.optString("operation"));
        JSONObject view = Journal.view(journal.day(DATE).optJSONObject("1"));
        assertEquals(540, view.optLong("seconds"));
        assertEquals("Sunucuda", view.optString("note"));
        assertEquals(1, view.optInt("status"));
    }

    @Test public void conflictingEditsRequireAChoiceAndFilesRemainUntilAcknowledged() {
        journal.edit(DATE, "1", "new", obj("kind", "SET", "note", "Telefon"));
        journal.attach(DATE, "1", "abc.txt", new byte[]{1,2,3});
        var first = journal.prepare(DATE, "1");
        journal.acknowledge(first, reply(false, "web", 300));
        assertEquals(0, journal.prepare(DATE, "1").length());
        assertEquals(1, vault.keys("file/").size());
        journal.resolve(journal.pending().get(0), true);
        var resolved = journal.prepare(DATE, "1");
        assertEquals("web", resolved.optString("revision"));
        assertEquals("Telefon", resolved.optString("note"));
        journal.acknowledge(resolved, reply(true, "written", 300));
        var upload = journal.prepare(DATE, "1");
        assertEquals("FILE", upload.optString("kind"));
        assertEquals(1, vault.keys("file/").size());
        journal.acknowledge(upload, reply(true, "uploaded", 300));
        assertTrue(vault.keys("file/").isEmpty());
        assertTrue(journal.pending().isEmpty());
    }

    @Test public void anUnsentCreationCanBeCancelledAndAChangedDraftNeverOverwrites() {
        journal.edit(DATE, "1", "new", obj("kind", "SET", "status", 1));
        assertThrows(IllegalStateException.class, () -> journal.edit(DATE, "1", "new", obj("kind", "DELETE")));
        journal.attach(DATE, "1", "sample.txt", new byte[]{1});
        journal.edit(DATE, "1", Journal.version(journal.day(DATE).optJSONObject("1")), obj("kind", "DELETE"));
        assertTrue(journal.pending().isEmpty());
        assertTrue(vault.keys("file/").isEmpty());
    }

    @Test public void lanHttpRequiresExplicitConsentAndWebLoginStaysOnTheChosenOrigin() {
        assertEquals("http://192.168.1.50:8081", Endpoint.normalize("http://192.168.1.50:8081/", true));
        var blocked = assertThrows(IllegalArgumentException.class, () -> Endpoint.normalize("http://192.168.1.50", false));
        assertEquals(Issue.HTTP_CONSENT.name(), blocked.getMessage());
        var outsideLan = assertThrows(IllegalArgumentException.class, () -> Endpoint.normalize("http://example.com", true));
        assertEquals(Issue.PRIVATE_IP.name(), outsideLan.getMessage());
        assertEquals("https://example.com", Endpoint.normalize("https://example.com", false));
        for (String site : List.of("http://example.com", "http://172.32.0.1", "https://user@example.com",
                "http://192.168.01.4", "file:///notes", "https://example.com/sub")) {
            assertThrows(IllegalArgumentException.class, () -> Endpoint.normalize(site, true));
        }
        assertTrue(Endpoint.sameOrigin("https://example.com", "https://example.com:443/entries"));
        assertFalse(Endpoint.sameOrigin("https://example.com", "https://example.com:8081/"));
        assertFalse(Endpoint.sameOrigin("https://example.com", "http://example.com/"));
        assertFalse(Endpoint.sameOrigin("https://example.com", "https://example.com.evil/"));
    }

    @Test public void onlyEntryWritesSuggestAMissingTopicOn404() {
        for (String path : List.of("info", "catalog", "day?date=2026-12-21")) {
            var failure = MobileApi.error(404, path);
            assertEquals(404, failure.status);
            assertEquals(Issue.MISSING_API, failure.issue);
            assertFalse(failure.getMessage().contains(path));
        }
        for (String path : List.of("apply", "file")) {
            assertEquals(Issue.MISSING_TOPIC, MobileApi.error(404, path).issue);
        }
        assertEquals(Issue.ACCESS_DENIED, MobileApi.error(401, "info").issue);
    }

    @Test public void missingCatalogPartAllowsRefreshAndOtherProfilesAreUntouched() {
        var cache = new CatalogCache(vault, "home");
        var other = new CatalogCache(vault, "work");
        var catalog = obj("topics", new JSONArray().put(obj("id", 3, "name", "ş".repeat(35000))));
        other.replace(catalog);
        cache.replace(catalog);
        assertEquals(catalog.toString(), cache.read().toString());
        var parts = vault.keys("catalog-parts/home/");
        assertTrue(parts.size() > 1);
        vault.write(parts.get(1), null);
        assertTrue(cache.read().optBoolean("unavailable"));
        cache.replace(obj("topics", new JSONArray()));
        assertTrue(vault.keys("catalog-parts/home/").isEmpty());
        assertFalse(cache.read().optBoolean("unavailable"));
        assertEquals(catalog.toString(), other.read().toString());
    }

    @Test public void searchAndDurationInputsMatchTurkishAndClockFormats() {
        assertEquals("is calisma", Catalog.fold("İş Çalışma"));
        assertEquals(900, Times.duration("15"));
        assertEquals(900, Times.duration("00:15:00"));
        assertThrows(IllegalArgumentException.class, () -> Times.duration("00:99:00"));
    }
}
