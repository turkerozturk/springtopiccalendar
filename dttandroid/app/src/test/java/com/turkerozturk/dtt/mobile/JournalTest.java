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

    @Test public void bulkTransferGroupsByDateAndKeepsTheOriginalFileWithItsStop() {
        vault.put("server/home",obj("zone","Europe/Istanbul"));
        var c = new Captures(journal);
        String a = c.create(START), b = c.create(START+30000), later = c.create(START+86400000), skip = c.create(START+3000);
        c.update(a,"text","start");
        c.update(b,"text","finish");
        c.add(b,"photo-123.jpg",new byte[]{1,2});
        c.assign(List.of(later,b,a,b),null,"Gezi");
        assertEquals(1,c.list().size());
        assertEquals(skip,c.list().get(0).optString("id"));
        var topic = Journal.keys(journal.drafts()).get(0);
        assertEquals(2,journal.pending().size());
        journal.resolveDraft(topic,72);
        var first = journal.day(DATE).optJSONObject("72");
        assertEquals("2026-12-21 00:01:00\nstart\n\n2026-12-21 00:01:30\nfinish",Journal.view(first).optString("note"));
        assertEquals("dtt-20261221-000130--photo-123.jpg",first.optJSONArray("queue").optJSONObject(1).optString("filename"));
        assertEquals("2026-12-22 00:01:00",Journal.view(journal.day("2026-12-22").optJSONObject("72")).optString("note"));
        String longName = Captures.tripName("2026-12-21 00:01:30", "a".repeat(251)+".jpg");
        assertEquals(255,longName.length());
        assertTrue(longName.endsWith(".jpg"));
    }

    @Test public void bulkFailureLeavesAllDaysAndFilesIntact() {
        vault.put("server/home",obj("zone","Europe/Istanbul"));
        var c = new Captures(journal);
        String a = c.create(START), b = c.create(START+86400000);
        c.add(a,"a.jpg",new byte[]{1,2});
        journal.edit("2026-12-22","1","new",obj("kind","SET","note","x".repeat(65530)));
        assertThrows(IllegalArgumentException.class, () -> c.assign(List.of(b,a),"1",null));
        assertEquals(2,c.list().size());
        assertFalse(journal.day(DATE).has("1"));
        assertEquals(1,vault.keys("file/").size());
        assertThrows(IllegalStateException.class, () -> c.assign(List.of(a,"missing"),null,"New"));
        assertEquals(0,journal.drafts().length());
    }

    @Test public void privateDraftMovesOnceAndRebasesNoteAndFilesOnAnUncachedDay() {
        vault.put("server/home", obj("zone", "Europe/Istanbul"));
        var captures = new Captures(journal);
        var id = captures.create(START);
        captures.update(id, "text", "first");
        captures.add(id, "voice.m4a", new byte[]{1,2});
        captures.add(id, "photo.jpg", new byte[]{3,4});
        captures.update(id, "text", "changed");
        assertFalse(new Captures(new Journal(vault, "other")).any());
        assertEquals(0, journal.pendingCount());
        journal.acceptDay("2026-12-25", new JSONArray());
        captures.assign(id,"1");
        assertFalse(captures.any());
        assertThrows(IllegalStateException.class, () -> captures.assign(id,"1"));
        var first = journal.prepare(DATE,"1");
        assertEquals("APPEND",first.optString("kind"));
        assertEquals("2026-12-21 00:01:00\nchanged",first.optString("note"));
        journal.acknowledge(first,reply(false,"already",120));
        var retry = journal.prepare(DATE,"1");
        assertEquals("already",retry.optString("revision"));
        var current = Journal.view(journal.day(DATE).optJSONObject("1"));
        assertEquals("Sunucuda\n2026-12-21 00:01:00\nchanged",current.optString("note"));
        assertEquals(120,current.optLong("seconds"));
        assertEquals(2,current.optInt("attachments"));
        journal.acknowledge(retry,reply(true,"appended",120));
        for (int i=0;i<2;i++) {
            var file = journal.prepare(DATE,"1");
            assertEquals("FILE",file.optString("kind"));
            assertFalse(file.has("captureFile"));
            String key = "file/" + file.optString("operation");
            assertNotNull(vault.read(key));
            journal.acknowledge(file,reply(true,"file"+i,120));
            assertNull(vault.read(key));
        }
        assertEquals(0,journal.pendingCount());
    }

    @Test public void cannotLoseCaptureToAnOversizeNote() {
        vault.put("server/home", obj("zone", "Europe/Istanbul"));
        var drafts = new Captures(journal);
        String id = drafts.create(START);
        drafts.add(id,"file",new byte[]{1});
        drafts.update(id,"text","x".repeat(65536));
        assertThrows(IllegalArgumentException.class, () -> drafts.assign(id,"1"));
        assertTrue(drafts.any());
        assertEquals(0,journal.pendingCount());
        drafts.remove(id,null);
        assertTrue(vault.keys("file/").isEmpty());
    }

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
        // Keep several parts even when the repeated text compresses well.
        String randomText = new Random(7).ints(1500).mapToObj(String::valueOf)
                .collect(java.util.stream.Collectors.joining());
        var catalog = obj("topics", new JSONArray().put(obj("id", 3, "name", "ş".repeat(35000) + randomText)));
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

    @Test public void localTopicAndAttachmentResolveAcrossAllDaysOnOneProfileOnly() {
        String local = journal.draft(" Masa sil ");
        assertEquals(local, journal.draft("masa sil"));
        assertTrue(local.startsWith("-"));
        assertEquals("Uncategorized", new Catalog(journal.catalog()).topics.get(local).path);
        assertEquals(0, new Journal(vault, "work").drafts().length());
        journal.edit(DATE, local, "new", obj("kind", "SET", "note", "A"));
        journal.edit("2026-12-22", local, "new", obj("kind", "SET", "note", "B"));
        journal.attach(DATE, local, "ç.png", new byte[]{42});
        String version = Journal.version(journal.day(DATE).optJSONObject(local));
        assertEquals(0, journal.prepare(DATE, local).length());
        JSONObject edit = journal.day(DATE).optJSONObject(local).optJSONArray("queue").optJSONObject(0);
        journal.rejected(obj("operation", edit.optString("operation"), "topicId", local, "date", DATE), obj("http", 409));
        assertTrue(journal.day(DATE).optJSONObject(local).has("rejected"));
        journal.resolveDraft(local, 51);
        assertFalse(journal.day(DATE).has(local));
        assertFalse(journal.day(DATE).optJSONObject("51").has("rejected"));
        assertEquals(version, Journal.version(journal.day(DATE).optJSONObject("51")));
        assertEquals("B", journal.prepare("2026-12-22", "51").optString("note"));
        // The file chooser can outlive the first sync.
        journal.attach(DATE, local, "a.png", new byte[]{43});
        assertEquals(3, Journal.count(journal.day(DATE).optJSONObject("51")));
        assertEquals(2, vault.keys("file/").size());
        assertTrue(journal.drafts().length() == 0);
        assertTrue(journal.pending().stream().allMatch(p -> p.topic.equals("51")));
    }

    @Test public void remapCannotDiscardAnotherQueue() {
        String local = journal.draft("Masa sil");
        journal.edit(DATE, local, "new", obj("kind", "SET", "note", "A"));
        journal.edit(DATE, "51", "new", obj("kind", "SET", "note", "B"));
        assertThrows(IllegalStateException.class, () -> journal.resolveDraft(local, 51));
        assertTrue(journal.drafts().has(local));
        assertEquals(2, journal.pending().size());
    }

    @Test public void healthTotalsRequireMappingAndNeverAddSecondsOrOverwriteOtherNotes() {
        var first = Map.of("steps", "376", "kcal", "13.5");
        assertEquals(0, Measurements.queue(journal, DATE, first));
        assertTrue(journal.pending().isEmpty());
        assertTrue(Measurements.map(journal, "steps", "1"));
        assertFalse(Measurements.map(journal, "kcal", "1"));
        assertTrue(Measurements.mappings(new Journal(vault, "office")).length() == 0);
        assertEquals(0, Measurements.queue(journal, DATE, first));
        var change = journal.prepare(DATE, "1");
        assertEquals("376 steps", change.optString("note"));
        assertEquals(1, change.optInt("status"));
        assertFalse(change.has("seconds"));
        assertFalse(change.has("measurement"));
        var reply = reply(true, "r1", 0);
        set(reply.optJSONObject("current"), "note", "376 steps");
        journal.acknowledge(change, reply);
        Measurements.queue(journal, DATE, first);
        Measurements.queue(journal, DATE, Map.of());
        assertTrue(journal.pending().isEmpty());
        assertEquals(0, Measurements.queue(journal, DATE, Map.of("steps", "422")));
        var next = journal.prepare(DATE, "1");
        assertEquals("422 steps", next.optString("note"));
        assertEquals("r1", next.optString("revision"));
        assertFalse(next.has("status"));
        var latest = reply(true, "r2", 0);
        set(latest.optJSONObject("current"), "note", "422 steps");
        journal.acknowledge(next, latest);
        journal.acceptDay(DATE, new JSONArray().put(reply(true, "r3", 0).optJSONObject("current")));
        assertEquals(1, Measurements.queue(journal, DATE, Map.of("steps", "900")));
        assertTrue(journal.pending().isEmpty());
        assertEquals("Sunucuda", Journal.view(journal.day(DATE).optJSONObject("1")).optString("note"));
        Measurements.map(journal, "steps", null);
        assertTrue(Measurements.mappings(journal).length() == 0);
        assertEquals("3.14", Measurements.decimal(3.14159));
    }

    @Test public void titleCategoryPrefixAndAccentFiltersAreIndependent() {
        Catalog.Topic topic = new Catalog.Topic("1", "Oda süpür", "Ev / İş");
        assertTrue(Catalog.match(topic, new String[]{"is"}, "", false, ""));
        assertFalse(Catalog.match(topic, new String[]{"is"}, "", true, ""));
        assertTrue(Catalog.match(topic, new String[]{"supur"}, "", true, "Ev / İş"));
        assertFalse(Catalog.match(topic, new String[]{"supur"}, "supur", false, "Ev / İş"));
        assertTrue(Catalog.match(topic, new String[]{"oda"}, "oda", false, ""));
        assertFalse(Catalog.match(topic, new String[]{"oda"}, "oda", false, "Spor"));
    }

    @Test public void transferLengthIsEnforcedForSmallAndLargeStreams() throws Exception {
        byte[] data = new byte[171000];
        new Random(7).nextBytes(data);
        var output = new java.io.ByteArrayOutputStream();
        MobileApi.copy(new java.io.ByteArrayInputStream(data), output, data.length);
        assertArrayEquals(data, output.toByteArray());
        for (long wrong : new long[]{0, data.length - 1, data.length + 1, MobileApi.MAX_FILE + 1}) {
            assertThrows(java.io.IOException.class, () ->
                    MobileApi.copy(new java.io.ByteArrayInputStream(data), java.io.OutputStream.nullOutputStream(), wrong));
        }
    }

    @Test public void overlappingAdditionsRequireExplicitApprovalOfOneRevision() {
        idle(45);
        var request = journal.prepare(DATE, "1");
        var conflict = reply(false, "r2", 123);
        set(conflict, "overlap", true);
        journal.acknowledge(request, conflict);
        assertEquals(0, journal.prepare(DATE, "1").length());
        var blocked = journal.pending().stream().filter(item -> item.topic.equals("1")).findFirst().orElseThrow();
        assertTrue(blocked.slot.optBoolean("overlap"));
        journal.resolve(blocked, true);
        assertEquals("r2", journal.prepare(DATE, "1").optString("approvedOverlap"));
        assertFalse(journal.prepare(DATE, "2").has("approvedOverlap"));
    }

    @Test public void healthRefreshReplacesOnlyUnsentSnapshots() {
        Measurements.map(journal, "steps", "1");
        Measurements.queue(journal, DATE, Map.of("steps", "100"));
        Measurements.queue(journal, DATE, Map.of("steps", "150"));
        assertEquals(1, Journal.count(journal.day(DATE).optJSONObject("1")));
        var sent = journal.prepare(DATE, "1");
        assertEquals("150 steps", sent.optString("note"));
        assertEquals(1, sent.optInt("status"));
        Measurements.queue(journal, DATE, Map.of("steps", "250"));
        Measurements.queue(journal, DATE, Map.of("steps", "305"));
        assertEquals(2, Journal.count(journal.day(DATE).optJSONObject("1")));
        assertEquals(sent.optString("operation"), journal.prepare(DATE, "1").optString("operation"));
        var response = reply(true, "saved", 0);
        set(response.optJSONObject("current"), "note", "150 steps");
        journal.acknowledge(sent, response);
        assertEquals("305 steps", journal.prepare(DATE, "1").optString("note"));
    }

    @Test public void creationStampIsCapturedBeforeSyncAndSurvivesReopeningAndRetry() {
        long before = System.currentTimeMillis();
        journal.edit(DATE, "1", "new", obj("kind", "SET", "status", 1));
        long after = System.currentTimeMillis();
        JSONObject request = journal.prepare(DATE, "1");
        long stamp = request.optLong("deviceCreatedAt");
        assertTrue(stamp >= before && stamp <= after);
        request.remove("deviceCreatedAt");
        assertEquals(stamp, new Journal(vault, "home").prepare(DATE, "1").optLong("deviceCreatedAt"));
    }
}
